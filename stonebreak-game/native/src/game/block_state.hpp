// The texts that hold a cell's state (stonebreak/blocks.h).
#pragma once

#include "game/content.hpp"
#include "game/facing.hpp"
#include "stonebreak/blocks.h"

#include <optional>
#include <string>
#include <string_view>

namespace stonebreak {

using Text = std::optional<std::string>;            // nothing: no state
using TextView = std::optional<std::string_view>;

namespace state {

TextView payload(TextView raw);
TextView meta(TextView raw);
std::string whole(TextView raw);
Text compose(TextView payload, TextView meta);
TextView get(TextView raw, std::string_view key);
Text with(TextView raw, std::string_view key, TextView value);
int32_t facing(TextView raw);  // SBG_NONE
Text with_facing(TextView raw, int32_t facing);
bool storable(std::string_view value);
Text mesh_key(TextView raw);
Text facing_key(TextView variant, int32_t facing);

bool turns(const Content& content, int32_t block);
int32_t quarter_turns(const Content& content, int32_t block, TextView raw);
Text facing_state(const Content& content, int32_t block, int32_t facing);
int32_t turns_of_key(const Content& content, int32_t block, TextView key);
int32_t placed_facing(const Content& content, int32_t block, float look_x, float look_z);
Text shown(const Content& content, int32_t block, TextView raw);

}  // namespace state

namespace door {
sbg_door parse(TextView payload);
std::string to_state(const sbg_door& d);
sbg_door placed(double placer_x, double placer_z, int32_t x, int32_t z);
facing::Point anchor(const sbg_door& d);
void box(const sbg_door& d, const float model[6], int32_t x, int32_t y, int32_t z, float out[6]);
}  // namespace door

namespace torch {
sbg_torch make(bool side, int32_t facing);
sbg_torch parse(TextView payload);
std::string to_state(const sbg_torch& t);
std::optional<sbg_torch> on(int32_t nx, int32_t ny, int32_t nz);
void box(const sbg_torch& t, int32_t x, int32_t y, int32_t z, float out[6]);
void ember(const sbg_torch& t, int64_t x, int64_t y, int64_t z, double out[3]);
}  // namespace torch

namespace palisade {
int32_t facing_of(TextView payload);
std::string to_state(int32_t facing);
int32_t beside(float look_x, float look_z, const int32_t around[9]);
void lean(int32_t facing, int32_t ax, int32_t az, int32_t out[2]);
}  // namespace palisade

namespace stalagmite {
sbg_stalagmite make(int32_t size, bool hanging, int32_t facing);
sbg_stalagmite parse(TextView payload);
std::string to_state(const sbg_stalagmite& s);
inline int32_t direction(const sbg_stalagmite& s) { return s.hanging != 0 ? -1 : 1; }
}  // namespace stalagmite

namespace plants {
inline constexpr int32_t kRipeWheat = 5;
int32_t wheat_stage(TextView payload);
std::string wheat_state(int32_t stage);
int32_t moisture(TextView payload);
std::string soil_state(int32_t moisture);
int32_t bush_stage_named(std::string_view name);
std::optional<sbg_bush> bush(TextView payload);
std::string bush_state(const sbg_bush& b, bool with_time);
}  // namespace plants

}  // namespace stonebreak
