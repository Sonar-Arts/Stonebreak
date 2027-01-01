// Where the Shade may stand: the world is cut into large irregular regions, and a few of them, by chance, are the Shade's. In one all the land
// that can be Shade is, so that it stands as one wood. The generator has the same rule (shape.cpp), to the last bit.
#pragma once

#include "stonebreak/generation.h"

#include <cstdint>

namespace stonebreak::generation {

inline constexpr double SHADE_REGION = 1536.0;  // blocks across
inline constexpr double SHADE_CHANCE = SBG_SHADE_CHANCE;

bool is_shade_region(int64_t seed, int64_t x, int64_t z);

}  // namespace stonebreak::generation
