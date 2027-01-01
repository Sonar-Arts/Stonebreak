#include "game/containers/smelter.hpp"

#include "game/error.hpp"
#include "game/java.hpp"

#include <algorithm>
#include <map>
#include <ranges>

namespace stonebreak {

namespace {

// Blocks before items, as everywhere.
std::optional<int32_t> by_id(const Content& content, std::string_view id) {
    if (java::blank(id)) return std::nullopt;
    if (const sbg_block* b = content.block_table().object(id)) return b->number;
    if (const sbg_item* i = content.item_table().object(id)) return i->number;
    return std::nullopt;
}

template <class Visit>
void each_file(const Content& content, const Visit& visit) {
    for (const int32_t kind : {SBG_BLOCKS, SBG_ITEMS}) {
        for (const auto& file : content.files(kind).all) {
            if (file->gameplay != nullptr) visit(std::string_view(file->id), *file->gameplay);
        }
    }
}

struct Accepted {
    std::string dictionary;  // empty: one item
    std::vector<int32_t> items;
};

using Members = std::map<std::string, std::vector<int32_t>, std::less<>>;

// "#id" is any member of a dictionary, anything else an object. Nothing for what is not there.
std::optional<Accepted> accepted(const Content& content, const Members& members, std::string_view text) {
    text = java::strip(text);
    if (text.empty()) return std::nullopt;
    if (text.front() == '#') {
        const std::string_view id = java::strip(text.substr(1));
        const auto it = members.find(id);
        if (it == members.end()) return std::nullopt;
        return Accepted{std::string(id), it->second};
    }
    const auto item = by_id(content, text);
    return item ? std::optional(Accepted{{}, {*item}}) : std::nullopt;
}

std::string with(std::string text, char from, std::string_view to) {
    for (size_t at = text.find(from); at != std::string::npos; at = text.find(from, at + to.size())) text.replace(at, 1, to);
    return text;
}

}  // namespace

namespace dictionaries {

void each(const Content& content, const Member& member) {
    std::vector<std::string> names;
    Members seen;
    each_file(content, [&](std::string_view id, const sbg_gameplay& data) {
        if (data.dictionary_count == 0) return;
        const auto item = by_id(content, id);
        if (!item) {
            log::warn("Dictionary membership declared by unknown objectId " + std::string(id) + " \xE2\x80\x94 ignored");
            return;
        }
        for (int32_t i = 0; i < data.dictionary_count; i++) {
            const std::string name(java::strip(data.dictionaries[i]));
            if (name.empty()) continue;
            const auto [known, added] = seen.try_emplace(name);
            if (added) names.push_back(name);
            if (std::ranges::find(known->second, *item) != known->second.end()) continue;
            known->second.push_back(*item);
            member(name, *item);
        }
    });
    std::string all;
    for (const std::string& n : names) all += (all.empty() ? "" : ", ") + n;
    log::info("ItemDictionary: " + std::to_string(names.size()) + " dictionar" + (names.size() == 1 ? "y" : "ies") + " [" + all + "]");
}

}  // namespace dictionaries

Smelter::Counts Smelter::load() {
    Counts n;
    Members members;
    dictionaries::each(content_, [&](const std::string& name, int32_t item) { members[name].push_back(item); });
    each_file(content_, [&](std::string_view id, const sbg_gameplay& data) {
        const auto item = by_id(content_, id);
        if (!item) {
            if (data.smelting_count > 0) log::warn("Cannot register smelting recipes for unknown output objectId: " + std::string(id));
            if (data.burn_ticks > 0) log::warn("Cannot register fuel for unknown objectId: " + std::string(id));
            return;
        }
        for (int32_t i = 0; i < data.smelting_count; i++) {
            const sbg_smelting& s = data.smelting[i];
            const auto input = accepted(content_, members, s.input);
            if (!input) {
                log::warn("Smelting recipe for " + std::string(id) + " #" + std::to_string(i) + " references unknown input '" + s.input + "' \xE2\x80\x94 skipping");
                continue;
            }
            const std::string recipe = with(std::string(id), ':', "_") + "_smelt_" + with(with(s.input, ':', "_"), '#', "tag_") + "_" + std::to_string(i);
            add({recipe.c_str(), input->dictionary.empty() ? nullptr : input->dictionary.c_str(), input->items.data(), static_cast<int32_t>(input->items.size()), *item,
                 s.output_count, 0});
            n.recipes++;
        }
        if (data.burn_ticks > 0) {
            burns(*item, data.burn_ticks);
            n.fuels++;
        }
    });
    // Last: what an object says of itself wins over a table.
    each_file(content_, [&](std::string_view id, const sbg_gameplay& data) {
        for (int32_t i = 0; data.fuel_table != nullptr && i < data.fuel_table->count; i++) {
            const sbg_fuel& f = data.fuel_table->entries[i];
            const auto items = accepted(content_, members, f.ingredient);
            if (!items) {
                log::warn("Fuel table on " + std::string(id) + " references unknown '" + f.ingredient + "' \xE2\x80\x94 skipping entry");
                continue;
            }
            for (const int32_t item : items->items) {
                if (ticks_.contains(item)) continue;
                burns(item, f.burn_ticks);
                n.fuels++;
            }
        }
    });
    log::info("SmeltingRecipeLoader: registered " + std::to_string(n.recipes) + " recipe(s) and " + std::to_string(n.fuels) + " fuel(s) from SBO files");
    return n;
}

bool Smelter::add(const sbg_smelt& r) {
    if (r.id == nullptr || r.inputs == nullptr || r.input_count <= 0) throw Error("a recipe needs an id and an input");
    if (!ids_.emplace(r.id).second) return false;
    Recipe& mine = recipes_.emplace_back();
    mine.id_text = r.id;
    mine.items.assign(r.inputs, r.inputs + r.input_count);
    static_cast<sbg_smelt&>(mine) = r;
    mine.id = mine.id_text.c_str();
    mine.inputs = mine.items.data();
    if (r.dictionary != nullptr) {
        mine.dictionary_text = r.dictionary;
        mine.dictionary = mine.dictionary_text.c_str();
    }
    for (const int32_t item : mine.items) first_.try_emplace(item, count() - 1);
    return true;
}

const sbg_smelt* Smelter::recipe(int32_t index) const { return index < 0 || index >= count() ? nullptr : &recipes_[static_cast<size_t>(index)]; }

int32_t Smelter::find(int32_t item) const {
    const auto it = first_.find(item);
    return it == first_.end() ? SBG_NONE : it->second;
}

const sbg_smelt* Smelter::of(const ItemStack& stack) const { return stack.empty() ? nullptr : recipe(find(stack.item)); }

void Smelter::burns(int32_t item, int32_t ticks) {
    if (ticks < 1) {
        log::warn("Ignoring zero/negative burn time for " + std::string(stacks::title(content_, item)));
        return;
    }
    ticks_[item] = ticks;
}

int32_t Smelter::burn_ticks(int32_t item) const {
    const auto it = ticks_.find(item);
    return it == ticks_.end() ? 0 : it->second;
}

}  // namespace stonebreak
