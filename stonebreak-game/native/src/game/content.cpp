#include "game/content.hpp"

#include "game/error.hpp"
#include "game/java.hpp"

#include <algorithm>
#include <cstring>

namespace stonebreak {

using mason::host::Load;

namespace {

constexpr const char* kFolders[] = {"/sbo/blocks", "/sbo/items"};
constexpr const char* kKinds[] = {"block", "item"};

// "stonebreak:red_sand" is RED_SAND.
std::string name_of(std::string_view object) {
    if (const size_t colon = object.find(':'); colon != std::string_view::npos) object.remove_prefix(colon + 1);
    return java::upper(object);
}

int32_t category_of(const char* said) {
    const std::string c = said == nullptr || java::blank(said) ? "BLOCKS" : java::upper(java::trim(said));
    constexpr std::string_view names[] = {"BLOCKS", "TOOLS", "MATERIALS", "FOOD", "DECORATIVE"};
    const auto it = std::find(std::begin(names), std::end(names), c);
    return it == std::end(names) ? SBG_CATEGORY_TOOLS : static_cast<int32_t>(it - std::begin(names));
}

std::string said(const char* text) { return text == nullptr ? "null" : text; }

bool same_text(const char* a, const char* b) { return a == nullptr || b == nullptr ? a == b : std::strcmp(a, b) == 0; }

bool same(const sbg_properties* a, const sbg_properties* b) {
    if (a == nullptr || b == nullptr) return a == b;
    return a->number == b->number && a->hardness == b->hardness && a->solid == b->solid && a->breakable == b->breakable && a->atlas_x == b->atlas_x
           && a->atlas_y == b->atlas_y && a->flower == b->flower && a->stackable == b->stackable && a->max_stack == b->max_stack
           && a->placeable == b->placeable && a->required_tier == b->required_tier && a->facing == b->facing && same_text(a->category, b->category)
           && same_text(a->material, b->material);
}

const sbg_properties* properties(const Sbo& s) { return s.gameplay == nullptr ? nullptr : s.gameplay->properties; }

// What a running game can take of the files as they are now, given the ones it runs with: the same ids under the same numbers. One that is gone or
// was renumbered stays as it was, a new one waits for the next start.
std::vector<std::shared_ptr<const Sbo>> replaceable(const std::vector<std::shared_ptr<const Sbo>>& before,
                                                    const std::vector<std::shared_ptr<const Sbo>>& now) {
    std::vector<std::shared_ptr<const Sbo>> fresh;
    for (const auto& f : now) {
        const auto same_id = std::find_if(fresh.begin(), fresh.end(), [&](const auto& o) { return same_text(o->id, f->id); });
        if (same_id == fresh.end()) {
            fresh.push_back(f);
        } else {
            *same_id = f;
        }
    }
    std::vector<std::shared_ptr<const Sbo>> out;
    for (const auto& old : before) {
        const auto it = std::find_if(fresh.begin(), fresh.end(), [&](const auto& f) { return same_text(f->id, old->id); });
        const std::shared_ptr<const Sbo> next = it == fresh.end() ? nullptr : *it;
        if (next) fresh.erase(it);
        const sbg_properties* was = properties(*old);
        const sbg_properties* is = next ? properties(*next) : nullptr;
        if (!next || (is == nullptr ? was != nullptr : was == nullptr || is->number != was->number)) {
            log::warn(std::string("Hot reload: ") + old->id + " was " + (next ? "renumbered" : "removed") + "; it changes with the next start");
            out.push_back(old);
            continue;
        }
        if (!same(was, is) || !same_text(old->name, next->name) || old->render_layer != next->render_layer || old->transparent != next->transparent) {
            log::warn(std::string("Hot reload: the game properties of ") + old->id
                      + " changed; name, solidity, hardness, stack size and transparency apply from the next start");
        }
        out.push_back(next);
    }
    for (const auto& f : fresh) log::warn(std::string("Hot reload: ") + f->id + " is new; it appears with the next start");
    return out;
}

template <class Row>
void add(Table<Row>& to, const Row& row) {
    const size_t at = to.rows.size();
    to.rows.push_back(row);
    to.by_name[row.name] = at;
    to.by_number[row.number] = at;
    if (row.object != nullptr) to.by_object[row.object] = at;
}

}  // namespace

const Sbo* FileSet::find(std::string_view id) const {
    const auto it = by_id.find(id);
    return it == by_id.end() ? nullptr : it->second;
}

const Sbo* FileSet::find(int32_t number) const {
    const auto it = by_number.find(number);
    return it == by_number.end() ? nullptr : it->second;
}

Content::Content(mason::host::Assets& assets)
    : assets_(assets),
      sbos_(assets.type<std::shared_ptr<const Sbo>>("sbo", [](Load& load) { return Sbo::read(load.read(load.id()), load.id()); })),
      catalogs_(assets.type<Catalog>("sbo catalog", [sbos = sbos_](Load& load) {
          Catalog all;
          const std::vector<std::string> files = load.list(load.id(), ".sbo");
          for (const std::string& file : files) load.prepare(sbos, file);
          for (const std::string& file : files) {
              try {
                  all.push_back(*load.require(sbos, file));
              } catch (const mason::host::Error& e) {
                  log::error(file + " left out of " + load.id() + ": " + e.what());
              }
          }
          return all;
      })) {
    assets.on_reload(catalogs_, std::function<void(const std::string&, const Catalog*, const Catalog&)>(
                                    [this](const std::string&, const Catalog*, const Catalog&) { changed_ = true; }));
}

void Content::start() {
    const std::lock_guard lock(mutex_);
    start_locked();
}

void Content::start_locked() {
    for (const int32_t kind : {SBG_BLOCKS, SBG_ITEMS}) {
        if (!held_[kind]) held_[kind] = assets_.acquire(catalogs_, kFolders[kind]);
    }
}

std::shared_ptr<const Content::Catalog> Content::catalog(int32_t kind) { return held_[kind].get(); }

void Content::load() {
    const std::lock_guard lock(mutex_);
    if (item_table_.load() != nullptr) return;
    start_locked();
    for (const int32_t kind : {SBG_BLOCKS, SBG_ITEMS}) set_files(kind, *catalog(kind));
    make_blocks();
    make_items();
}

void Content::take() {
    const std::lock_guard lock(mutex_);
    changed_ = false;
    if (item_table_.load() == nullptr) return;
    for (const int32_t kind : {SBG_BLOCKS, SBG_ITEMS}) set_files(kind, replaceable(files(kind).all, *catalog(kind)));
    // The values stay what they were at the start; the rules that come from the file follow it.
    auto table = std::make_unique<Table<sbg_block>>(block_table());
    for (sbg_block& b : table->rows) b.rules = rules_of(b);
    block_table_ = table.get();
    all_blocks_.push_back(std::move(table));
    generation_++;
}

const FileSet& Content::files(int32_t kind) const {
    if (kind != SBG_BLOCKS && kind != SBG_ITEMS) throw Error("no such kind of file: " + std::to_string(kind));
    return *current(files_[kind]);
}

void Content::set_files(int32_t kind, const Catalog& all) {
    auto set = std::make_unique<FileSet>();
    size_t skipped = 0;
    for (const auto& file : all) {
        const std::string id = file->id == nullptr ? "" : file->id;
        if (kind == SBG_ITEMS && !java::equals_ignore_case(said(file->type), "item")) {
            log::warn("Skipping non-item SBO in items folder: " + id + " (type=" + said(file->type) + ")");
            continue;
        }
        if (kind == SBG_ITEMS && file->is_model != 0) {
            log::warn("Skipping item SBO without texture payload: " + id);
            continue;
        }
        const sbg_properties* p = properties(*file);
        if (p == nullptr) {
            log::warn("Skipping an SBO without gameProperties: " + id);
            skipped++;
            continue;
        }
        const auto known = set->by_id.find(id);
        if (known != set->by_id.end()) {
            log::warn("Duplicate " + std::string(kKinds[kind]) + " objectId '" + id + "' — keeping last loaded");
            const auto place = std::find_if(set->all.begin(), set->all.end(), [&](const auto& f) { return f.get() == known->second; });
            set->by_id.erase(known);
            *place = file;
        } else {
            set->all.push_back(file);
        }
        set->by_id.emplace(file->id, file.get());
        if (p->number < 0) {
            if (kind == SBG_BLOCKS) log::warn("SBO " + id + " has no numericId — chunk saves cannot reference it");
            continue;
        }
        const Sbo*& holder = set->by_number[p->number];
        if (holder != nullptr && id != holder->id) {
            log::error("Numeric ID collision: " + std::string(holder->id) + " and " + id + " both claim id=" + std::to_string(p->number)
                       + (kind == SBG_BLOCKS ? ". Save corruption risk." : ""));
        }
        holder = file.get();
    }
    for (const auto& file : set->all) set->plain.push_back(file.get());
    log::info("Stonebreak: " + std::to_string(set->all.size()) + " " + kKinds[kind] + "s" + (skipped > 0 ? ", " + std::to_string(skipped) + " skipped" : ""));
    files_[kind] = set.get();
    all_files_.push_back(std::move(set));
}

sbg_block Content::block_of(std::string_view name, const Sbo& file, uint32_t rules) {
    const sbg_properties& p = *properties(file);
    sbg_block b{};
    b.name = texts_.text(name);
    b.title = texts_.text(said(file.name));
    b.object = texts_.text(file.id);
    b.number = p.number;
    b.solid = p.solid;
    b.breakable = p.breakable;
    b.atlas_x = p.atlas_x;
    b.atlas_y = p.atlas_y;
    b.hardness = p.hardness;
    b.render_layer = file.render_layer;
    b.transparent = file.transparent;
    b.animated = file.animated;
    b.rules = rules;
    return b;
}

// Those that are not in names.hpp: from the name, the values and the file.
uint32_t Content::rules_of(const sbg_block& b) const {
    const std::string_view name = b.name;
    uint32_t r = b.rules & ~static_cast<uint32_t>(SBG_FACES_PLACER | SBG_HAS_CLIPS | SBG_UNIT_CUBE | SBG_HOLDS_TORCH | SBG_SHAPED);
    // A new slab or wall only has to be named like one.
    if (name.ends_with("_SLAB")) r |= SBG_SLAB;
    if (name.ends_with("_WALL")) r |= SBG_WALL;
    if (name.ends_with("_CORNER_WALL")) r |= SBG_CORNER_WALL;
    if (b.number == blocks.WATER || (r & SBG_GROWS_IN_WATER) != 0) r |= SBG_HOLDS_WATER;
    if ((r & (SBG_FLOWER | SBG_GROWS_IN_WATER)) != 0) r |= SBG_PASSES_SHOTS;
    const Sbo* file = b.number == blocks.AIR || b.number == blocks.WATER ? nullptr : block_file(b.number);
    if (file != nullptr && properties(*file)->facing != 0) r |= SBG_FACES_PLACER;
    if (file != nullptr && file->animated != 0) r |= SBG_HAS_CLIPS;
    const bool shaped = (r & (SBG_STAIRS | SBG_SLAB | SBG_WALL)) != 0;
    const auto has_boxes = [&] {
        const sbg_gameplay* g = file == nullptr ? nullptr : file->gameplay;
        for (int32_t i = 0; g != nullptr && i < g->part_count; i++) {
            if (g->parts[i].box_count > 0) return true;
        }
        return false;
    };
    if (shaped || b.number == blocks.SNOW || has_boxes()) r |= SBG_SHAPED;
    // Whole solid blocks: leaves decay, a door's panel swings away, and beside a slab or a wall it would hang in the open half.
    if (b.solid != 0 && (r & (SBG_LEAVES | SBG_SLAB | SBG_WALL)) == 0 && b.number != blocks.OAK_DOOR && b.number != blocks.TILLED_DIRT) r |= SBG_HOLDS_TORCH;
    if (b.number != blocks.AIR && b.number != blocks.WATER && !shaped && b.animated == 0 && !name.ends_with("SAPLING")
        && (r & (SBG_FLOWER | SBG_FACES_PLACER | SBG_HAS_CLIPS | SBG_GROWS_IN_WATER)) == 0 && b.number != blocks.SNOW && b.number != blocks.CACTUS
        && b.number != blocks.LIMESTONE_STALAGMITE && b.number != blocks.TILLED_DIRT && b.number != blocks.WHEAT_CROP) {
        r |= SBG_UNIT_CUBE;
    }
    return r;
}

void Content::make_blocks() {
    auto table = std::make_unique<Table<sbg_block>>();
    // Air has no file, and what water does is in code.
    add(*table, {"AIR", "Air", nullptr, blocks.AIR, 0, 0, -1, -1, 0.0f, SBG_LAYER_OPAQUE, 1, 0, 0, 0.0f});
    add(*table, {"WATER", "Water", "stonebreak:water", blocks.WATER, 0, 0, 9, 0, 0.0f, SBG_LAYER_TRANSLUCENT, 1, 0, 0, 0.0f});
    const FileSet& files = this->files(SBG_BLOCKS);
    const auto named = [&](const char* name, const char* object, uint32_t rules) {
        const Sbo* file = files.find(object);
        if (file == nullptr) {
            throw Error(std::string("BlockType.") + name + " requires SBO '" + object + "' but none is registered. Check sbo/blocks/.");
        }
        add(*table, block_of(name, *file, rules));
        return table->rows.back().number;
    };
#define B(name, object, rules) blocks.name = named(#name, object, rules);
    STONEBREAK_BLOCKS(B)
#undef B
    for (const auto& file : files.all) {
        const std::string name = name_of(file->id);
        if (table->named(name) != nullptr || table->numbered(properties(*file)->number) != nullptr) continue;
        add(*table, block_of(name, *file, 0));
    }
    for (sbg_block& b : table->rows) {
        b.rules = rules_of(b);
        b.height = b.number == blocks.TILLED_DIRT ? 15.0f / 16.0f : b.solid != 0 ? 1.0f : 0.0f;
    }
    block_table_ = table.get();
    all_blocks_.push_back(std::move(table));
}

void Content::make_items() {
    auto table = std::make_unique<Table<sbg_item>>();
#define I(name, object, number, title, x, y, category, stack) add(*table, {#name, title, object, number, x, y, category, stack, 0});
    STONEBREAK_OLD_ITEMS(I)
#undef I
    const FileSet& files = this->files(SBG_ITEMS);
    const auto item_of = [&](std::string_view name, const Sbo& file) {
        const sbg_properties& p = *properties(file);
        return sbg_item{texts_.text(name), texts_.text(said(file.name)), texts_.text(file.id), p.number, p.atlas_x, p.atlas_y,
                        category_of(p.category),  p.max_stack, 0};
    };
    const auto named = [&](const char* name, const char* object) {
        const Sbo* file = files.find(object);
        if (file == nullptr) {
            throw Error(std::string("ItemType.") + name + " requires SBO '" + object + "' but none is registered. Check sbo/items/.");
        }
        add(*table, item_of(name, *file));
        return table->rows.back().number;
    };
#define I(name, object) items.name = named(#name, object);
    STONEBREAK_ITEMS(I)
#undef I
    for (const auto& file : files.all) {
        const std::string name = name_of(file->id);
        if (table->named(name) != nullptr || table->numbered(properties(*file)->number) != nullptr) continue;
        add(*table, item_of(name, *file));
    }
    item_table_ = table.get();
    all_items_ = std::move(table);
}

const Sbo* Content::item_file(int32_t number) const {
    const sbg_item* i = item(number);
    return i == nullptr || i->object == nullptr ? nullptr : files(SBG_ITEMS).find(i->object);
}

const char* Content::default_state(int32_t item) const {
    const Sbo* file = item_file(item);
    return file == nullptr ? nullptr : file->default_state();
}

}  // namespace stonebreak
