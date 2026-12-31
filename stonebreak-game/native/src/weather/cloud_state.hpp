/* What all of the weather is built on: the rule the shaders share (cloud_column.glsl), the wind, and the state the server
 * sets. */
#pragma once

#include "air.hpp"

#include "../java_compat.hpp"

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <span>

namespace stonebreak::weather {

/* GLSL's functions, for the shared file. */
inline float clamp(float v, float lo, float hi) { return std::min(std::max(v, lo), hi); }
inline float mix(float a, float b, float t) { return a + (b - a) * t; }
inline float smoothstep(float e0, float e1, float x) {
    const float t = clamp((x - e0) / (e1 - e0), 0.0f, 1.0f);
    return t * t * (3.0f - 2.0f * t);
}

namespace shared {
using std::max;
using std::min;
using std::sqrt;
using weather::clamp;
using weather::mix;
using weather::smoothstep;
#include "cloud_column.glsl"
} // namespace shared

using shared::CloudColumn;
using shared::CloudLocal;
using shared::CloudPattern;

/* Blocks per second. Enough that a storm on the horizon is seen to arrive. */
constexpr double WIND_X = 1.16;
constexpr double WIND_Z = 0.29;
/* Weather seconds in which the pattern turns from one noise field into the next: a new sky in about ten minutes. */
constexpr double EPOCH_SECONDS = 480.0;

struct Zone {
    double x, z;
    float radius;
    Mode mode;
};

/* A supercell that a player called up: where it stood in the world when it was born. */
struct Summon {
    double born, x, z;
    int64_t seed;
};

/* The weather of a world at a moment, as the server says. */
struct State {
    Mode mode;
    std::span<const Zone> zones;
    double seconds;
    float day;          /* the hour: 0 at dawn .. 0.25 noon .. 0.5 dusk .. 1 */
    std::span<const Summon> summoned = {};
};

/* World position minus the wind's drift. */
inline double cloudX(double x, double seconds) { return x - WIND_X * seconds; }
inline double cloudZ(double z, double seconds) { return z - WIND_Z * seconds; }

} // namespace stonebreak::weather
