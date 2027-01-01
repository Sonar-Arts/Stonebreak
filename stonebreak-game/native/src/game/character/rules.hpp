// What characters are held to: a copy of sbg_rules_data, and how talents are named.
#pragma once

#include "stonebreak/character.h"

#include "game/character/hash_order.hpp"

#include <array>
#include <cstdint>
#include <memory>
#include <optional>
#include <string>
#include <string_view>
#include <vector>

namespace stonebreak::character {

// Java's int arithmetic.
inline int32_t plus(int32_t a, int32_t b) { return static_cast<int32_t>(static_cast<uint32_t>(a) + static_cast<uint32_t>(b)); }
inline int32_t minus(int32_t a, int32_t b) { return static_cast<int32_t>(static_cast<uint32_t>(a) - static_cast<uint32_t>(b)); }
inline int32_t times(int32_t a, int32_t b) { return static_cast<int32_t>(static_cast<uint32_t>(a) * static_cast<uint32_t>(b)); }

struct Talent {
    std::string name;
    int32_t most = 0;
};
struct Path {
    std::string name;
    int32_t ability = 0;
    std::array<Talent, SBG_TIERS> talents;
};
struct Class {
    std::string id, name;
    std::vector<Path> paths;
    int32_t abilities = 0;
};
struct Feat {
    std::string id, name;
    int32_t level = 0;
};

// "<class>:", or nothing for a key without one.
std::optional<std::string_view> class_of_key(std::string_view key);
inline bool is_talent_key(std::string_view key) { return key.find(":p") != std::string_view::npos; }

struct Points {
    int32_t talent = 0, skill = 0, feat = 0;
};
Points granted(int32_t level);  // with levels 1 to this one
Points granted_with(int32_t level);  // with this one alone

class Rules {
public:
    explicit Rules(const sbg_rules_data& data);

    const Class* find_class(std::string_view id) const;
    const Feat* find_feat(std::string_view id) const;

    struct Node {
        const Class* of;
        int32_t path, tier;
        const Talent& talent() const { return of->paths[static_cast<size_t>(path)].talents[static_cast<size_t>(tier)]; }
    };
    std::optional<Node> talent(std::string_view key) const;  // nothing for a key that is none
    struct Ability {
        const Class* of;
        int32_t index;
    };
    std::optional<Ability> ability(std::string_view key) const;
    int32_t tier(std::string_view key) const;  // -1 for what is no talent
    static std::string key(const Node& node, int32_t tier);

    std::optional<int32_t> weapon_of(std::string_view skill) const;  // the group a skill keeps the rank of

    int32_t price(int32_t place) const;
    int32_t price_of(const Counts& ranks, const std::vector<std::string>& classes) const;
    int32_t training_earned(const Counts& ranks, const std::vector<std::string>& classes) const;
    int32_t training_spent(const Counts& skills) const;

    std::vector<Class> classes;
    std::vector<Feat> feats;
    std::vector<std::string> weapons;
    std::array<int32_t, SBG_TIERS> gates{};
    std::array<int32_t, SBG_TRAINED_RANKS> weapon_levels{};
    int32_t extra_class_price = 0, training_at_start = 0, training_ranks = 1, training_most = 0;
};

int32_t ranks_in(const Counts& ranks, std::string_view class_id);
inline int32_t trained(int32_t skill) { return std::max(0, std::min(skill, SBG_TRAINED_RANKS - 1)); }  // the rank a skill level is

}  // namespace stonebreak::character

struct sbg_rules {
    std::shared_ptr<const stonebreak::character::Rules> rules;
};
