// The way a block's front points, as a number: the engine's facings (cenda/nav.h), whose rules these follow. 0 north (-Z, how every model is made),
// 1 west, 2 south, 3 east: how many quarter turns about +Y bring the front there.
#pragma once

#include "stonebreak/game.h"

#include <cmath>
#include <cstdint>
#include <string_view>

namespace stonebreak::facing {

inline constexpr int32_t NORTH = 0;
inline constexpr int32_t WEST = 1;
inline constexpr int32_t SOUTH = 2;
inline constexpr int32_t EAST = 3;
inline constexpr std::string_view NAMES[] = {"NORTH", "WEST", "SOUTH", "EAST"};
inline constexpr int32_t DX[] = {0, -1, 0, 1};
inline constexpr int32_t DZ[] = {-1, 0, 1, 0};

inline int32_t of_turns(int32_t turns) { return turns & 3; }
inline int32_t opposite(int32_t f) { return (f + 2) & 3; }
inline std::string_view name(int32_t f) { return NAMES[of_turns(f)]; }

// By the longer axis; north for no direction at all.
inline int32_t of_look(float dx, float dz) {
    if (std::abs(dx) > std::abs(dz)) return dx > 0 ? EAST : WEST;
    return dz > 0 ? SOUTH : NORTH;
}

// A name exactly as it is stored; SBG_NONE.
int32_t exact(std::string_view name);
// In any case and with blanks around it; anything else is north.
int32_t parse(std::string_view name);

struct Point {
    float x;
    float z;
};
// One turn takes (x, z) to (z, -x).
inline Point turn(float x, float z, int32_t turns) {
    switch (of_turns(turns)) {
        case 1: return {z, -x};
        case 2: return {-x, -z};
        case 3: return {-z, x};
        default: return {x, z};
    }
}

}  // namespace stonebreak::facing
