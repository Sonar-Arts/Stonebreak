/* Where the clouds are (2026-12-30). Pure functions of (seed, position, weather clock), so the server syncs only the
 * clock and the mode, and rain, lightning, sound and picture agree on every machine.
 *
 * The layers of it:
 *  - Air (air.hpp): air masses, fronts, the land and the hour; the mode (or AUTO) sets it and zones override it.
 *  - CloudLocal: what they make of a place: how cloudy, moist, capped and unstable. Clouds come in fields about
 *    2000 blocks across, which form and fade with time. Smooth, so the client keeps it on a coarse map (WeatherMap).
 *  - The storms (storms.hpp), which make the weather under them.
 *  - The pattern: single clouds. Time is cut into epochs, each with a noise field of its own; the pattern turns from one
 *    epoch's field into the next's. No field is ever used again, so no layout comes back.
 *
 * What they add up to over a place is cloudResolve in cloud_column.glsl, which the shaders compile too. */
#pragma once

#include "storms.hpp"

#include "../jsimplex.hpp"

namespace stonebreak::weather {

/* The pattern's two fields at a moment, and how much of each it holds. */
struct Epoch {
    int64_t index;      /* the field that is going; index + 1 is coming */
    float going, coming; /* cos and sin of a quarter turn: their mix always has one field's spread */
    static Epoch at(double seconds);
};

class CloudField {
public:
    explicit CloudField(int64_t seed);

    /* The air over a world column; every zone that reaches it is blended over. */
    [[nodiscard]] Air air(const State& state, double x, double z) const { return airOver(land_.at(x, z), state, x, z); }

    /* What the weather makes of a world column. */
    [[nodiscard]] CloudLocal local(const State& state, double x, double z) const {
        return local(state, x, z, storms(state, x, z, Storms::REACH));
    }
    /* ...with the storms that reach it at hand. */
    [[nodiscard]] CloudLocal local(const State& state, double x, double z, std::span<const Storm> storms) const;

    /* How dark a supercell's dry base makes the air below it, 0..1. */
    [[nodiscard]] float gloom(const State& state, double x, double z) const;

    /* The storms alive within `range` of a world column. */
    [[nodiscard]] std::vector<Storm> storms(const State& state, double x, double z, double range) const;

    /* The cloud over a world column, under `local` there. */
    [[nodiscard]] CloudColumn column(const CloudLocal& local, double x, double z, double seconds) const;

    /* Dev: holds the inversion at this strength everywhere; NaN leaves it to the weather. */
    void forceInversion(float strength) { forcedInversion_ = strength; }

    /* What lies under the weather; not from two threads at once. */
    LandMap& land() { return land_; }

    /* One cell of epoch `epoch`'s field as the pattern map holds it: heap, cloud, puff, top in bytes 0..3. */
    [[nodiscard]] uint32_t cell(int64_t epoch, int64_t cellX, int64_t cellZ) const;

private:
    [[nodiscard]] Air airOver(const Land& land, const State& state, double x, double z) const;

    int64_t seed_;
    float forcedInversion_ = NAN;
    JavaSimplex pattern_, places_;
    AirMasses masses_;
    Storms storms_;
    LandMap land_;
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

} // namespace stonebreak::weather
