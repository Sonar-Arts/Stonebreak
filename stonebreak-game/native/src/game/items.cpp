#include "game/items.hpp"

#include "game/error.hpp"
#include "game/inventory.hpp"
#include "game/java.hpp"

#include <algorithm>
#include <atomic>
#include <cmath>
#include <span>

namespace stonebreak {

namespace {

const sbg_gameplay kNothing{};

const sbg_gameplay& data(const Sbo* file) { return file == nullptr || file->gameplay == nullptr ? kNothing : *file->gameplay; }
const sbg_gameplay& data_of(const Content& content, int32_t item) { return data(content.block(item) != nullptr ? content.block_file(item) : content.item_file(item)); }

}  // namespace

namespace items {

std::optional<int32_t> find(const Content& content, std::string_view name) {
    if (name.empty()) return std::nullopt;
    const std::string upper = java::upper(name);
    if (const sbg_block* b = content.block_table().named(upper)) return b->number;
    if (const sbg_item* i = content.item_table().named(upper)) return i->number;
    const auto titled = [&](std::string_view title) -> std::optional<int32_t> {
        for (const sbg_block& b : content.block_table().rows) {
            if (java::equals_ignore_case(b.title, title)) return b.number;
        }
        for (const sbg_item& i : content.item_table().rows) {
            if (java::equals_ignore_case(i.title, title)) return i.number;
        }
        return std::nullopt;
    };
    if (const auto found = titled(name)) return found;
    // wooden_pickaxe for "Wooden Pickaxe"
    std::string words;
    const std::vector<std::string_view> parts = java::split(name, '_');
    for (size_t i = 0; i < parts.size(); i++) {
        if (parts[i].empty()) continue;
        words += parts[i];
        if (i + 1 < parts.size()) words += ' ';
    }
    return titled(words);
}

std::string_view typed_name(std::string_view name) {
    constexpr std::string_view ours = "stonebreak:";
    return java::equals_ignore_case(name.substr(0, ours.size()), ours) ? name.substr(ours.size()) : name;
}

bool has_icon(const Content& content, int32_t item) {
    if (const sbg_block* b = content.block(item)) {
        if (b->atlas_x != -1 && b->atlas_y != -1) return true;
        return item != content.blocks.AIR && content.block_file(item) != nullptr;
    }
    const sbg_item* i = content.item(item);
    return i != nullptr && ((i->atlas_x != -1 && i->atlas_y != -1) || content.item_file(item) != nullptr);
}

// Cooking makes meat heal more and feeds no more goblins. They eat it cooked only; a raw cut still counts as a meal put by.
std::optional<sbg_food> food(const Content& content, int32_t item) {
    if (content.block(item) != nullptr) return std::nullopt;
    const ItemNumbers& i = content.items;
    if (item == i.BANANA || item == i.BLUEBERRY) return sbg_food{4, 0, 0, 0};
    struct Meat {
        int32_t raw, cooked;
        float heals_raw, heals_cooked;
        int32_t goblins;
    };
    const Meat all[] = {{i.RAW_MUTTON, i.COOKED_MUTTON, 2, 6, 2},   {i.RAW_BEEF, i.COOKED_BEEF, 3, 8, 3},       {i.RAW_CHICKEN, i.COOKED_CHICKEN, 2, 5, 1},
                        {i.RAW_GOOSE, i.COOKED_GOOSE, 2, 5, 1},     {i.RAW_VULTURE, i.COOKED_VULTURE, 2, 6, 2}};
    for (const Meat& m : all) {
        if (item == m.raw) return sbg_food{m.heals_raw, m.goblins, 0, m.cooked};
        if (item == m.cooked) return sbg_food{m.heals_cooked, m.goblins, 1, 0};
    }
    return std::nullopt;
}

std::optional<sbg_item_model> model(const Content& content, int32_t item) {
    // About 3.8 blocks from oar to oar, so the icon shows 2 to each side.
    if (item == content.items.DINGHY) return sbg_item_model{"stonebreak:dinghy", 0.35f, 2.0f, 0.13f, 90.0f};
    return std::nullopt;
}

int32_t held_kind(const Content& content, int32_t item) {
    if (content.block(item) != nullptr) return item != content.blocks.AIR && has_icon(content, item) ? SBG_HELD_BLOCK : SBG_HELD_NONE;
    if (model(content, item)) return SBG_HELD_MODEL;
    const sbg_item* i = content.item(item);
    if (i == nullptr || !((i->atlas_x >= 0 && i->atlas_y >= 0) || content.item_file(item) != nullptr)) return SBG_HELD_NONE;
    const sbg_gameplay& g = data_of(content, item);
    if (g.tool != nullptr) return SBG_HELD_TWO_HANDED;
    if (g.held != nullptr && std::string_view(g.held->socket) == "grip_l") return SBG_HELD_BOW;
    return g.weapon != nullptr ? SBG_HELD_TOOL : SBG_HELD_ITEM;
}

std::vector<sbg_rolled> starting(const Content& c) {
    return {{c.blocks.GRASS, 10}, {c.blocks.DIRT, 10}, {c.blocks.STONE, 10}, {c.blocks.WOOD, 10}, {c.blocks.WATER, 5}, {c.items.STICK, 5}, {c.items.WOODEN_PICKAXE, 1}};
}

std::unique_ptr<Grips> read_grips(const Json& root) {
    if (root["format"].as_text() != "stonebreak.heldGrips") throw Error("format must be stonebreak.heldGrips");
    // Version 2: a picture's front faces -Z like every model's. Nothing else is read.
    if (root["version"].as_int() != 2) throw Error("unsupported version " + root["version"].as_text());
    constexpr const char* kinds[SBG_HELD_KINDS] = {nullptr, "block", "tool", "item", "model", "two_handed", "bow"};
    auto out = std::make_unique<Grips>();
    out->of[SBG_HELD_NONE] = nullptr;
    for (size_t k = 1; k < SBG_HELD_KINDS; k++) {
        const Json& entry = root["kinds"][kinds[k]];
        if (entry.missing()) throw Error(std::string("no grip for ") + kinds[k]);
        try {
            out->data.push_back(gameplay::read_held(entry));
        } catch (const Error& e) {
            throw Error(std::string(kinds[k]) + ": " + e.what());
        }
        out->of[k] = out->data.back()->held;
    }
    return out;
}

}  // namespace items

// ---- mining --------------------------------------------------------------------------------------------------------------------------

namespace mining {

namespace {

// A tool never makes a block break at once.
constexpr float kLeast = 0.1f;

}  // namespace

float factor(const sbg_tool* tool, std::string_view material, int32_t required_tier) {
    const std::optional<std::string> m = gameplay::material(material);
    if (tool == nullptr || !m || tool->tier < required_tier) return 1;
    const std::span all(tool->materials, static_cast<size_t>(tool->material_count));
    return std::any_of(all.begin(), all.end(), [&](const char* one) { return *m == one; }) ? tool->speed : 1;
}

float hardness(const sbg_tool* tool, std::string_view material, int32_t required_tier, float of) {
    const float f = factor(tool, material, required_tier);
    return f >= 1 ? of : std::max(kLeast, of * f);
}

namespace {

struct Block {
    std::string_view material;
    int32_t tier = 0;
};
Block block_of(const Content& content, int32_t block) {
    const sbg_properties* p = data(content.block_file(block)).properties;
    return p == nullptr ? Block{} : Block{p->material == nullptr ? "" : p->material, p->required_tier};
}
const sbg_tool* tool_of(const Content& content, int32_t item) { return content.block(item) != nullptr ? nullptr : data(content.item_file(item)).tool; }

}  // namespace

float factor(const Content& content, int32_t item, int32_t block) {
    const Block b = block_of(content, block);
    return factor(tool_of(content, item), b.material, b.tier);
}

float hardness(const Content& content, int32_t item, int32_t block, float of) {
    const Block b = block_of(content, block);
    return hardness(tool_of(content, item), b.material, b.tier, of);
}

float seconds(const Content& content, int32_t item, int32_t block) {
    const sbg_block* b = content.block(block);
    if (b == nullptr) return 0;
    const sbg_item* i = content.block(item) != nullptr ? nullptr : content.item(item);
    return i == nullptr || i->category != SBG_CATEGORY_TOOLS ? b->hardness : hardness(content, item, block, b->hardness);
}

}  // namespace mining

// ---- combat --------------------------------------------------------------------------------------------------------------------------

namespace combat {

namespace {
std::atomic<const sbg_random*> fixed{nullptr};
const sbg_random& dice_of(const sbg_random& own) {
    const sbg_random* f = fixed.load(std::memory_order_acquire);
    return f == nullptr ? own : *f;
}
}  // namespace

void fix(const sbg_random* random) { fixed.store(random, std::memory_order_release); }

sbg_hit attack(const sbg_dice& d, float bonus_crit, const sbg_random& own) {
    const sbg_random& random = dice_of(own);
    const bool crit = random.next_float(random.user) < SBG_CRIT_CHANCE + bonus_crit;
    return {dice::roll(d, crit, random), crit ? 1 : 0};
}

sbg_hit spell(float average, int32_t bonus, const sbg_random& random) { return attack(dice::plus(dice::closest(average), static_cast<float>(bonus)), 0, random); }

sbg_hit tick(float average, int32_t bonus, const sbg_random& random) {
    return {dice::roll(dice::plus(dice::closest(average), static_cast<float>(bonus)), false, dice_of(random)), 0};
}

bool save(int32_t dc, int32_t modifier, const sbg_random& own) {
    const sbg_random& random = dice_of(own);
    return random.next_int(random.user, 20) + 1 + modifier >= dc;
}

float halved(float amount) { return std::max(1.0f, std::floor(amount / 2.0f)); }

namespace {

struct Named {
    std::string_view name;   // in the file
    std::string_view title;  // for people
};
constexpr Named kGroups[] = {{"unarmed", "Unarmed"}, {"one_handed", "One-Handed"}, {"two_handed", "Two-Handed"}, {"ranged", "Ranged"}};
constexpr Named kTypes[] = {{"slashing", "Slashing"}, {"piercing", "Piercing"}, {"blunt", "Blunt"}, {"fire", "Fire"}, {"arcane", "Arcane"}, {"untyped", "Untyped"}};

int32_t number_of(std::span<const Named> all, std::string_view name) {
    const auto it = std::find_if(all.begin(), all.end(), [&](const Named& n) { return n.name == name; });
    return it == all.end() ? -1 : static_cast<int32_t>(it - all.begin());
}

}  // namespace

std::optional<sbg_weapon_stats> weapon(const Content& content, int32_t item) {
    if (content.block(item) != nullptr) return std::nullopt;
    const Sbo* file = content.item_file(item);
    const sbg_weapon* w = data(file).weapon;
    if (w == nullptr) return std::nullopt;
    const int32_t group = number_of(kGroups, w->group);
    const int32_t type = number_of(kTypes, w->damage_type);
    if (group < 0 || type < 0) {
        log::warn(std::string("Ignoring weapon data for ") + file->id + " (group '" + w->group + "', damage type '" + w->damage_type + "'): the game knows no such one");
        return std::nullopt;
    }
    return sbg_weapon_stats{group, type, w->dice, w->swing_seconds};
}

std::string tooltip(const Content& content, int32_t item) {
    const std::string name(stacks::title(content, item));
    const auto w = weapon(content, item);
    if (!w) return name;
    return name + " (" + std::string(kGroups[w->group].title) + ", " + std::string(kTypes[w->damage_type].title) + ", " + dice::to_string(w->dice) + ")";
}

}  // namespace combat

}  // namespace stonebreak
