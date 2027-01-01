// Where rain lands: on top of a column, so on water and not on the lake's bed, on ice, on leaves and on roofs.
#pragma once

#include "stonebreak/weather.h"

#include <array>
#include <cstdint>
#include <span>

namespace stonebreak::surface {

int32_t ground(int64_t top, bool known);
double cover(int32_t ground, double y);
std::array<int64_t, 2 * SBG_SURFACE_AROUND> around(double x, double z);
double cover_around(std::span<const int32_t, SBG_SURFACE_AROUND> grounds, double y);

}  // namespace stonebreak::surface
