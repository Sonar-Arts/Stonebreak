/* Where the clouds are (2026-12-30). Pure functions of (seed, position, weather clock), so the server syncs only the
 * clock and the mode, and rain, lightning, sound and picture agree on every machine.
 *
 * Three layers of it:
 *  - Climate: the weather systems, some 8000 blocks across, that the mode (or AUTO) sets and zones override.
 *  - CloudLocal: what they make of a place: how cloudy, moist, capped and unstable. Clouds come in fields about
 *    2000 blocks across, which form and fade with time. Smooth, so the client keeps it on a coarse map (WeatherMap).
 *  - The pattern: single clouds. Time is cut into epochs, each with a noise field of its own; the pattern turns from one
 *    epoch's field into the next's. No field is ever used again, so no layout comes back.
 *
 * What they add up to over a place is cloudResolve in cloud_column.glsl, which the shaders compile too. */
#pragma once

#include "../java_compat.hpp"
#include "../jsimplex.hpp"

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

/* WeatherMode's ordinals (Java, and the wire). */
enum class Mode : int32_t { Clear, Cloudy, Rain, Storm, Auto };

struct Zone {
    double x, z;
    float radius;
    Mode mode;
};

/* The weather systems over a place, before the local noise. */
struct Climate {
    float coverage;     /* -1 clears the sky .. 1 overcasts it */
    float wetness;      /* added to the moisture noise */
    float inversion;    /* 0..1: how strong a lid caps the cloud */
    float instability;  /* 0..1 */
};

/* The pattern's two fields at a moment, and how much of each it holds. */
struct Epoch {
    int64_t index;      /* the field that is going; index + 1 is coming */
    float going, coming; /* cos and sin of a quarter turn: their mix always has one field's spread */
    static Epoch at(double seconds);
};

class CloudField {
public:
    explicit CloudField(int64_t seed);

    /* The weather systems over a world column; every zone that reaches it is blended over. */
    [[nodiscard]] Climate climate(Mode mode, std::span<const Zone> zones, double x, double z, double seconds) const;

    /* What `climate` makes of a world column. */
    [[nodiscard]] CloudLocal local(const Climate& climate, double x, double z, double seconds) const;

    /* The cloud over a world column, under `local` there. */
    [[nodiscard]] CloudColumn column(const CloudLocal& local, double x, double z, double seconds) const;

    /* Dev: holds the inversion at this strength everywhere; NaN leaves it to the weather. */
    void forceInversion(float strength) { forcedInversion_ = strength; }

    /* One cell of epoch `epoch`'s field as the pattern map holds it: heap, cloud, puff, top in bytes 0..3. */
    [[nodiscard]] uint32_t cell(int64_t epoch, int64_t cellX, int64_t cellZ) const;

private:
    [[nodiscard]] Climate modeClimate(Mode mode, double x, double z, double seconds) const;

    int64_t seed_;
    float forcedInversion_ = NAN;
    JavaSimplex pattern_, systems_, places_;
};

/* Cubic B-spline weights of the four cells around fraction `f`: smooth in value and slope, as the shaders filter. */
struct Spline {
    float w[4];
    explicit Spline(float f) {
        const float f2 = f * f, f3 = f2 * f;
        w[0] = (1.0f - 3.0f * f + 3.0f * f2 - f3) / 6.0f;
        w[1] = (4.0f - 6.0f * f2 + 3.0f * f3) / 6.0f;
        w[2] = (1.0f + 3.0f * f + 3.0f * f2 - 3.0f * f3) / 6.0f;
        w[3] = f3 / 6.0f;
    }
};

/* World position minus the wind's drift. */
inline double cloudX(double x, double seconds) { return x - WIND_X * seconds; }
inline double cloudZ(double z, double seconds) { return z - WIND_Z * seconds; }

} // namespace stonebreak::weather
