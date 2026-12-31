/* The storms: each one a thing of its own, with a birth, a life and a seed that draws its shape, so that no two are
 * alike. Pure functions of (seed, clock, air), like all of the weather; only the ones a player calls up are sent and
 * saved.
 *
 * They ride the wind on a grid of cells. Every cell has a candidate each slot of time, and the air at the place and
 * time of its birth decides whether it comes to anything. The land has no say in that: what is known of it differs from
 * machine to machine. Supercells have a slower grid of their own, and no other storm grows close beside one.
 * A storm makes the weather under it (CloudField::local), so rain, lightning and shadows follow from the map; the march
 * alone draws its body (cloud_storm.glsl). */
#pragma once

#include "cloud_state.hpp"

#include <algorithm>
#include <array>
#include <cstdint>
#include <span>
#include <vector>

namespace stonebreak::weather {

struct Storm {
    uint64_t seed;
    double born;        /* weather seconds */
    float life;         /* seconds */
    double x, z;        /* cloud space: it rides the wind */
    float vigour;       /* 0..1: the air it was born in */
    bool super;         /* a supercell: one great turning updraft, its rain beside it */
    float room = 1.0f;  /* 0..1: how far no supercell beside it takes its air */

    /* How much storm there is `seconds` into the weather, 0..1: it fades in and out. */
    [[nodiscard]] float strength(double seconds) const;
    /* Blocks from its middle to its edge, roughly, when it is grown. */
    [[nodiscard]] float radius() const;

    /* How a supercell turned out, 0..1: slim and high over hardly any rain, classic, or broad, low and wrapped in rain. */
    [[nodiscard]] float wetness() const;

    /* Where it rains: under an ordinary storm, and ahead of a supercell, whose updraft stays dry. */
    struct Rain { float x, z, radius; };   /* from the storm's middle */
    [[nodiscard]] Rain rain() const;
};

/* One tower of a storm: a column of rising air, relative to the storm's middle. */
struct StormCore {
    float x, z, radius, top;
};

/* What a storm looks like at a moment. As cloud_storm.glsl takes it: STORM_VECTORS vec4s. */
struct StormBody {
    static constexpr int CORES = 6;
    float x, z;             /* relative to where it was asked for */
    float base, strength;
    float leanX, leanZ;     /* blocks per block of height, on top of the lean of all cloud */
    float anvilTop, anvilDepth;
    float windX, windZ;     /* the way the anvil spreads, unit length */
    float anvilLength, anvilWidth;
    float noiseX, noiseZ;   /* its own part of the noise */
    float towersReach, reach; /* no tower, and no part of it at all, is farther from its middle than this */
    std::array<StormCore, CORES> cores;
    /* A supercell's; all 0 in others. */
    float super;            /* 1 in one */
    float turn, twist;      /* radians its great tower has turned, and turns more per block of height */
    float pouches;          /* blocks that mammatus hangs from the anvil */
    float wallX, wallZ, wallRadius, wallBottom; /* the wall cloud, lowered from the base */
    float aheadX, aheadZ;   /* the way it rains, unit length */
    float shelfRadius, shelf; /* the shelf cloud: an arc round the rain, and how much of it there is */
    float grooves, grooveLength; /* blocks deep and apart, wound round the great tower */
    float rainAhead;        /* blocks from the middle to that of the rain */
    float anvilStrength;    /* as strength: it outlives the towers. In every storm. */
    float bellRadius, bellHeight; /* the foot of the great tower flares out to this, from this far over its base down */
    float waist;            /* its radius over the bell, as a share of what it is higher up */
    float tail;             /* blocks from the wall cloud to the tip of the tail cloud, on the way to the rain; 0 = none */
};
static_assert(sizeof(StormBody) == (9 + StormBody::CORES) * 4 * sizeof(float));

class Storms {
public:
    /* A storm clears the sky round it out to this many times the radius of its rain; and the most blocks from its middle
     * at which it changes the weather. */
    static constexpr float MOAT = 2.3f;
    static constexpr double REACH = 1800.0;

    explicit Storms(int64_t seed) : seed_(seed) {}

    /* The storms alive whose middles are within `range` of a world column, and of `summoned` too. `airAt` gives the air
     * (over neutral land) at a world place, weather time and hour. */
    template <typename AirAt>
    [[nodiscard]] std::vector<Storm> near(double x, double z, double seconds, float day, double range,
                                          std::span<const Summon> summoned, const AirAt& airAt) const;

    [[nodiscard]] static StormBody body(const Storm& storm, double x, double z, double seconds);

private:
    static constexpr double DAY_SECONDS = 2400.0;
    /* A storm this near a supercell has none of its own air left, and one this far all of it. */
    static constexpr double CROWDED = 600.0, FREE = 1000.0;

    /* Most of the supercells that could stand that do, in the best air: the rest leaves it to ordinary storms. */
    static constexpr float SUPER_MOST = 0.4f;

    /* A grid of candidates. */
    struct Grid {
        uint64_t salt;
        double cell, slot, lifeMin, lifeMax;
        bool super;
    };
    static constexpr Grid ORDINARY{0x53544F524DULL, 1200.0, 900.0, 600.0, 900.0, false};
    static constexpr Grid SUPER{0x5355504552ULL, 1400.0, 2400.0, 1200.0, 2400.0, true};

    struct Candidate {
        Storm storm;
        float chance;
    };
    [[nodiscard]] Candidate candidate(const Grid& grid, int64_t i, int64_t j, double seconds, int back) const;
    /* Chance that air like this makes a storm of a candidate. */
    [[nodiscard]] static float odds(const Air& air);
    [[nodiscard]] static Storm called(const Summon& summon);

    template <typename AirAt>
    void grown(const Grid& grid, double cx, double cz, double seconds, float day, double range, const AirAt& airAt,
               std::vector<Storm>& out) const;

    int64_t seed_;
};

template <typename AirAt>
void Storms::grown(const Grid& grid, double cx, double cz, double seconds, float day, double range, const AirAt& airAt,
                   std::vector<Storm>& out) const {
    const auto cell = [&](double v) { return static_cast<int64_t>(std::floor(v / grid.cell)); };
    for (int64_t j = cell(cz - range); j <= cell(cz + range); j++) {
        for (int64_t i = cell(cx - range); i <= cell(cx + range); i++) {
            for (int back = 0; back < 2; back++) {
                Candidate c = candidate(grid, i, j, seconds, back);
                const Storm& s = c.storm;
                if (seconds >= s.born + static_cast<double>(s.life)
                    || std::hypot(s.x - cx, s.z - cz) > range) continue;
                const double hour = static_cast<double>(day) - (seconds - s.born) / DAY_SECONDS;
                const float o = odds(airAt(s.x + WIND_X * s.born, s.z + WIND_Z * s.born, s.born,
                                           static_cast<float>(hour - std::floor(hour))));
                if (c.chance >= (grid.super ? std::min(2.0f * o, SUPER_MOST) : o)) continue;
                c.storm.vigour = o;
                out.push_back(c.storm);
            }
        }
    }
}

template <typename AirAt>
std::vector<Storm> Storms::near(double x, double z, double seconds, float day, double range,
                                std::span<const Summon> summoned, const AirAt& airAt) const {
    const double cx = cloudX(x, seconds), cz = cloudZ(z, seconds);
    std::vector<Storm> supers, out;
    grown(SUPER, cx, cz, seconds, day, range + FREE, airAt, supers);
    for (const Summon& s : summoned) {
        const Storm storm = called(s);
        if (seconds >= s.born && seconds < s.born + static_cast<double>(storm.life)) supers.push_back(storm);
    }
    for (const Storm& s : supers) if (std::hypot(s.x - cx, s.z - cz) <= range) out.push_back(s);
    const size_t first = out.size();
    grown(ORDINARY, cx, cz, seconds, day, range, airAt, out);
    for (size_t i = first; i < out.size(); i++) {
        for (const Storm& s : supers) {
            const auto d = static_cast<float>(std::hypot(s.x - out[i].x, s.z - out[i].z));
            out[i].room *= 1.0f - s.strength(seconds) * (1.0f - smoothstep(static_cast<float>(CROWDED), static_cast<float>(FREE), d));
        }
    }
    return out;
}

} // namespace stonebreak::weather
