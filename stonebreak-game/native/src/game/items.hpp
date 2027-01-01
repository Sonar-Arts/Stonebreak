// What items are good for: food, tools, weapons, and how they are held.
#pragma once

#include "game/content.hpp"
#include "game/dice.hpp"
#include "stonebreak/items.h"

#include <memory>
#include <optional>
#include <string>
#include <string_view>
#include <vector>

namespace stonebreak {

namespace items {

std::optional<int32_t> find(const Content& content, std::string_view name);  // as a player types it
std::string_view typed_name(std::string_view name);
bool has_icon(const Content& content, int32_t item);
std::optional<sbg_food> food(const Content& content, int32_t item);
std::optional<sbg_item_model> model(const Content& content, int32_t item);
int32_t held_kind(const Content& content, int32_t item);
std::vector<sbg_rolled> starting(const Content& content);

struct Grips : sbg_grips {
    std::vector<std::unique_ptr<Gameplay>> data;
};
std::unique_ptr<Grips> read_grips(const Json& root);  // throws Error

}  // namespace items

namespace mining {

float factor(const sbg_tool* tool, std::string_view material, int32_t required_tier);
float hardness(const sbg_tool* tool, std::string_view material, int32_t required_tier, float hardness);
float factor(const Content& content, int32_t item, int32_t block);
float hardness(const Content& content, int32_t item, int32_t block, float hardness);
float seconds(const Content& content, int32_t item, int32_t block);

}  // namespace mining

namespace combat {

void fix(const sbg_random* random);  // for tests: all of these roll with it
sbg_hit attack(const sbg_dice& d, float bonus_crit, const sbg_random& random);
sbg_hit spell(float average, int32_t bonus, const sbg_random& random);
sbg_hit tick(float average, int32_t bonus, const sbg_random& random);
bool save(int32_t dc, int32_t modifier, const sbg_random& random);
float halved(float amount);

inline constexpr sbg_weapon_stats FIST = {SBG_UNARMED, SBG_BLUNT, {1, 2, 0.0f}, 0.30f};
std::optional<sbg_weapon_stats> weapon(const Content& content, int32_t item);
std::string tooltip(const Content& content, int32_t item);

}  // namespace combat

}  // namespace stonebreak
