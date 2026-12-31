/* The air over a place, and the weather it makes (2026-12-30): what decides which clouds form there.
 *
 *  - Air masses, warm and cold, moist and dry, some 14000 blocks across, ride the wind and change slowly. Where the air
 *    rises there is cloud; where it sinks the sky is clear.
 *  - Fronts are where two masses meet. A cold one comes on fast and steep: a narrow line of towers, and clear, unsettled
 *    air behind it. A warm one slides up over the cold air ahead of it for thousands of blocks, so it is announced: cirrus
 *    first, then a sheet of altostratus, then steady rain.
 *  - The ground and the clock: land heats by day, so heaps and storms peak in the middle of the afternoon and die at night;
 *    the sea hardly does. Hot, dry land lifts the clouds' base; moist land feeds them.
 *
 * Everything is a pure function of the seed, the place, the weather clock, the hour and the land. */
#pragma once

#include "../jsimplex.hpp"

#include <cstdint>
#include <unordered_map>

namespace stonebreak::weather {

/* WeatherMode's ordinals (Java, and the wire). */
enum class Mode : int32_t { Clear, Cloudy, Rain, Storm, Auto };

/* What the ground gives the air over it, each -1 .. 1 about 0, which is meadow. */
struct Land {
    float heat;      /* ice .. desert */
    float moisture;  /* desert .. sea */
    float swing;     /* 0..1: how far the day heats it; the sea keeps its warmth */
};

/* The land as the host has told it, on cells of LAND_CELL blocks; NEUTRAL where it has not. */
class LandMap {
public:
    static constexpr double CELL = 384.0;
    static constexpr Land NEUTRAL{0.0f, 0.0f, 0.7f};

    void set(int32_t cellX, int32_t cellZ, const Land& land);
    /* Between the middles of the cells around a world column. */
    [[nodiscard]] Land at(double x, double z) const;

private:
    [[nodiscard]] Land cell(int64_t i, int64_t j) const;

    std::unordered_map<uint64_t, Land> cells_;
};

/* The weather systems over a place, before the local noise. */
struct Air {
    float coverage;     /* -1 sinking, clears the sky .. 1 rising, overcasts it */
    float wetness;      /* added to the moisture noise */
    float inversion;    /* 0..1: how strong a lid caps the cloud */
    float instability;  /* 0..1 */
    float base;         /* blocks: where the cloud's base lies */
    float mid, high;    /* CloudLocal's: how much altocumulus or altostratus, and cirrus */
};

Air lerp(const Air& a, const Air& b, float t);

/* A front as a place sees it. */
struct Front {
    float distance;     /* blocks from it; below 0 in the cold air */
    float cold, warm;   /* 0..1: how far it is a cold front, a warm one; both 0 where there is none */
};

class AirMasses {
public:
    explicit AirMasses(int64_t seed);

    /* `day`: 0 at dawn .. 0.25 noon .. 0.5 dusk .. 1. */
    [[nodiscard]] Air at(Mode mode, double x, double z, double seconds, float day, const Land& land) const;
    [[nodiscard]] Front front(double x, double z, double seconds) const;

private:
    [[nodiscard]] Air free(double x, double z, double seconds) const;

    JavaSimplex systems_, masses_;
};

/* How far the hour heats the ground, -1 before dawn .. 1 in the middle of the afternoon. */
float heating(float day);

} // namespace stonebreak::weather
