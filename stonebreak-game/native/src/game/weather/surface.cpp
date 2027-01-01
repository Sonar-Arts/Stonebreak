#include "game/weather/surface.hpp"

#include "game/java_math.hpp"

#include <algorithm>
#include <cmath>

namespace stonebreak::surface {

namespace {

constexpr int64_t MIN_Y = -384, MAX_Y = 640;  // of the world (WorldConfiguration)

}  // namespace

int32_t ground(int64_t top, bool known) { return known ? static_cast<int32_t>(std::clamp(top, MIN_Y, MAX_Y)) : SBG_SURFACE_UNKNOWN; }

double cover(int32_t ground, double y) {
    const double over = ground - y;
    return ground == SBG_SURFACE_UNKNOWN ? 0 : over != over ? over : std::max(0.0, over);
}

std::array<int64_t, 2 * SBG_SURFACE_AROUND> around(double x, double z) {
    constexpr double SPREAD = 6;  // blocks
    const double diagonal = SPREAD / std::sqrt(2.0);
    const std::array<std::array<double, 2>, SBG_SURFACE_AROUND> places = {{{0, 0},
                                                                          {SPREAD, 0},
                                                                          {-SPREAD, 0},
                                                                          {0, SPREAD},
                                                                          {0, -SPREAD},
                                                                          {diagonal, diagonal},
                                                                          {diagonal, -diagonal},
                                                                          {-diagonal, diagonal},
                                                                          {-diagonal, -diagonal}}};
    std::array<int64_t, 2 * SBG_SURFACE_AROUND> out{};
    for (size_t i = 0; i < places.size(); i++) {
        out[2 * i] = java::floor_long(x + places[i][0]);
        out[2 * i + 1] = java::floor_long(z + places[i][1]);
    }
    return out;
}

double cover_around(std::span<const int32_t, SBG_SURFACE_AROUND> grounds, double y) {
    std::array<double, SBG_SURFACE_AROUND> covers{};
    std::transform(grounds.begin(), grounds.end(), covers.begin(), [y](int32_t g) { return cover(g, y); });
    std::sort(covers.begin(), covers.end(), [](double a, double b) { return a < b || (a == a && b != b); });  // NaN last
    return covers[covers.size() / 2];
}

}  // namespace stonebreak::surface
