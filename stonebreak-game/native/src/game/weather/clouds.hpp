// The cloud field: what cloud there is over a place, as a pure function of the seed, the weather and its clock.
//
// It lies in cloud space, the world less what the wind has drifted. Each cell of SBG_CLOUD_CELL blocks has eight channels of noise, which neither
// weather nor time changes (raw, raw_life); sample() filters them between cells and mixes them into the channels of a moment, and resolve() makes a
// column of those under the weather there. The GPU gets the raw channels and does the rest itself (cloud_field.glsl), so neither weather nor time
// ever makes the maps anew.
#pragma once

#include "game/weather/weather.hpp"

#include "jsimplex.hpp"

#include <array>
#include <span>

namespace stonebreak {

using Channels = sbg_cloud_channels;
using Column = sbg_cloud_column;

namespace clouds {

inline constexpr std::array<sbg_cloud_type, SBG_CLOUD_TYPES> TYPES = {{
    // base  height  sigma   albedo  rain   storm
    {176, 64, 0.060f, 1.00f, 0.0f, 0},
    // Stratus has the cumulus' base: the edges of a cloud are drier than its heart, so every fair-weather cloud's rim goes over into stratus. With a
    // higher base each rim curled up into a sheet as thin as paper.
    {176, 20, 0.025f, 0.95f, 0.0f, 0},
    {160, 48, 0.090f, 0.62f, 0.7f, 0},
    {152, 136, 0.140f, 0.52f, 1.0f, 1},
}};
constexpr int32_t slab_bottom() {
    int32_t y = TYPES[0].base_y;
    for (const sbg_cloud_type& t : TYPES) y = t.base_y < y ? t.base_y : y;
    return y;
}
constexpr int32_t slab_top() {
    int32_t y = 0;
    for (const sbg_cloud_type& t : TYPES) y = t.base_y + t.max_height > y ? t.base_y + t.max_height : y;
    return y;
}
int32_t type_of(float wetness);
inline bool clear(const Column& c) { return c.density <= 0; }
inline constexpr Column CLEAR{0, -1, 0, 0, 0, 0};
// Each type's rain by its share of the column, so that rain fades in where one goes over into the other; lighter from small clouds.
float rain(float density, float build, float wet);
inline float rain(const Column& c) { return rain(c.density, c.build, c.wet); }

extern const std::array<std::array<float, 3>, 3> SIZES;  // [day][heap, cloud, puff]
std::array<float, 6> life(double seconds);

std::array<float, 2> wind();
inline double drift_x(double seconds) { return SBG_WIND_X * seconds; }
inline double drift_z(double seconds) { return SBG_WIND_Z * seconds; }

// The stratocumulus cells.
std::span<const uint8_t, SBG_CLOUD_CELLS * SBG_CLOUD_CELLS> cells();
float cell_at(double cloud_x, double cloud_z);

// From channels to a column.
float wetness(const Channels& ch, const Bias& bias);
float mass(const Channels& ch, const Bias& bias);
float deck(const Channels& ch, const Bias& bias);
Column resolve(const Channels& ch, const Bias& bias);

}  // namespace clouds

class CloudField {
public:
    CloudField(int64_t seed, float inversion);

    int64_t seed() const { return seed_; }

    uint32_t raw(int32_t x, int32_t z) const;
    uint32_t raw_life(int32_t x, int32_t z) const;
    Channels in_cell(int32_t x, int32_t z, double seconds, float instability) const;
    Channels sample(double cloud_x, double cloud_z, double seconds, float instability) const;

    Bias bias(int32_t mode, double x, double z, double seconds) const;
    Bias bias(int32_t mode, std::span<const WeatherZone> zones, double x, double z, double seconds) const;

private:
    Bias wandering(double x, double z, double seconds) const;
    float inversion(float coverage, float wetness, float rx, float rz, double seconds) const;
    float instability(const Bias& bias, double x, double z, double seconds) const;

    int64_t seed_;
    float inversion_;
    JavaSimplex coverage_;
    JavaSimplex organisation_;
    JavaSimplex wetness_;
    JavaSimplex climate_;
};

}  // namespace stonebreak
