// What smelts into what, what burns, and the dictionaries recipes speak of.
#pragma once

#include "game/content.hpp"
#include "game/inventory.hpp"
#include "stonebreak/containers.h"

#include <deque>
#include <functional>
#include <memory>
#include <optional>
#include <string>
#include <string_view>
#include <unordered_map>
#include <unordered_set>
#include <vector>

namespace stonebreak {

namespace dictionaries {

using Member = std::function<void(const std::string& dictionary, int32_t item)>;
void each(const Content& content, const Member& member);

}  // namespace dictionaries

// Recipes are added at the start and only read afterwards.
class Smelter {
public:
    explicit Smelter(const Content& content) : content_(content) {}

    struct Counts {
        int32_t recipes = 0;
        int32_t fuels = 0;
    };
    Counts load();

    bool add(const sbg_smelt& recipe);
    int32_t count() const { return static_cast<int32_t>(recipes_.size()); }
    const sbg_smelt* recipe(int32_t index) const;
    int32_t find(int32_t item) const;                  // its first recipe, or SBG_NONE
    const sbg_smelt* of(const ItemStack& stack) const;  // the same; null for an empty stack

    void burns(int32_t item, int32_t ticks);
    int32_t burn_ticks(int32_t item) const;

private:
    struct Recipe : sbg_smelt {
        std::string id_text;
        std::string dictionary_text;
        std::vector<int32_t> items;
    };

    const Content& content_;
    std::deque<Recipe> recipes_;  // they stay where they are
    std::unordered_set<std::string> ids_;
    std::unordered_map<int32_t, int32_t> first_;  // item -> recipe
    std::unordered_map<int32_t, int32_t> ticks_;
};

}  // namespace stonebreak

struct sbg_smelter {
    std::shared_ptr<stonebreak::Smelter> it;
};
