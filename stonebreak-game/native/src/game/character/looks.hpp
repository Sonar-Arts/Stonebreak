// How players can look: the catalogue of what can be worn, and one look.
#pragma once

#include "stonebreak/character.h"

#include "game/json.hpp"

#include <map>
#include <optional>
#include <string>
#include <string_view>
#include <vector>

namespace stonebreak::character {

// Names by their UTF-16 units, as Java sorts them. Only names beyond U+FFFF are somewhere else than in UTF-8's order.
struct ByUnits {
    using is_transparent = void;
    bool operator()(std::string_view a, std::string_view b) const;
};

struct Look {
    std::map<std::string, std::string, ByUnits> items;  // ids in capitals, SBG_NOTHING_WORN for none
    std::map<std::string, int32_t, ByUnits> tints;      // 0xRRGGBB
    std::map<std::string, bool, ByUnits> groups;

    static Look of(const sbg_look_row* rows, int32_t count);
    static Look read(std::string_view record);  // the engine's, binary or JSON
    std::string write(const char* character, int32_t form) const;
};

class Cosmetics {
public:
    explicit Cosmetics(const Json& file);
    Cosmetics(const Cosmetics&) = delete;
    Cosmetics& operator=(const Cosmetics&) = delete;

    const sbg_cosmetics_view& view() const { return view_; }

    // What it has against a look. A slot the look does not have is fine; fill gives it its usual value.
    std::optional<std::string> problem(const Look& look) const;
    void fill(Look& look) const;
    Look accept(std::string_view record) const;  // throws Error with the problem

private:
    struct Tint {
        std::string name;
        int32_t color;
    };
    struct Slot {
        std::string name;
        std::optional<std::string> socket;
        std::string nothing;
        std::optional<std::string> usual;
        int32_t kind;
        bool required;
    };
    struct Item {
        std::string key;  // the id in capitals
        std::string id, slot, name, asset;
        std::optional<std::string> variant, socket;
        std::vector<std::string> covers;
        std::vector<const char*> cover_rows;
    };
    const Slot* slot(std::string_view name) const;
    const Item* item(std::string_view id) const;
    void publish();

    std::vector<Tint> tints_;
    std::vector<std::string> groups_;
    std::vector<Slot> slots_;
    std::vector<Item> items_;

    sbg_cosmetics_view view_{};
    std::vector<sbg_tint> tint_rows_;
    std::vector<const char*> group_rows_;
    std::vector<sbg_wear_slot> slot_rows_;
    std::vector<sbg_wear_item> item_rows_;
};

// A record of a new character with a look in it.
std::string creation_with_look(std::string_view creation, std::string_view look);

}  // namespace stonebreak::character

struct sbg_cosmetics {
    stonebreak::character::Cosmetics it;
};
