// The land as those who look for a place on it see it, and where somebody can be on it.
#pragma once

#include "game/content.hpp"
#include "game/world/looks.hpp"
#include "java_compat.hpp"
#include "stonebreak/generation.h"

#include <array>
#include <cstdint>
#include <optional>

namespace stonebreak::generation {

using Spot = std::array<double, 3>;
double distance(const Spot& a, const Spot& b);

// A sbg_land: the cells of a world of ours, or those somebody lends.
class Land {
public:
    explicit Land(const sbg_land* land);

    int32_t block(int64_t x, int64_t y, int64_t z) const;
    bool still_water(int64_t x, int64_t y, int64_t z) const;
    int64_t surface(int64_t x, int64_t z) const;
    int64_t top(int64_t x, int64_t z) const;
    bool ready(int64_t cx, int64_t cz) const { return l_.ready(l_.user, cx, cz) != 0; }
    bool ready_at(int64_t x, int64_t z) const { return ready(x >> 5, z >> 5); }

    int32_t biome(int32_t x, int32_t z) const { return l_.biome(l_.user, x, z); }
    int32_t biome(const Spot& at) const;
    bool is_shade(const Spot& at) const { return biome(at) == SBG_BIOME_SHADE; }
    int32_t height(int32_t x, int32_t z) const { return l_.height(l_.user, x, z); }
    int32_t made_water(int64_t x, int64_t z) const { return l_.made_water(l_.user, x, z); }

private:
    const sbg_land& l_;
};

// ---- Standing ------------------------------------------------------------------------------------------------------------------------------------

// A creature with its feet at `y`: on ground, which a tree is not, with two cells for its body, which flowers and snow leave it.
// `block(y)` is the column; negative: nothing.
template <class Column>
bool can_stand(const Content& content, int64_t y, const Column& block) {
    if (y <= SBG_MIN_Y || y + 1 >= SBG_MAX_Y) return false;
    const auto room = [&](int32_t b) { return b < 0 || b == content.blocks.AIR || b == content.blocks.SNOW || (content.rules(b) & SBG_FLOWER) != 0; };
    const int32_t ground = block(y - 1);
    return ground >= 0 && stops_sky(content, ground) && (content.rules(ground) & SBG_LOG) == 0 && room(block(y)) && room(block(y + 1));
}

// The place of a column under the sky where a creature can stand, when the column is there.
std::optional<Spot> standing_place(const Content& content, const Land& land, int64_t x, int64_t z);

// ---- Fresh water -----------------------------------------------------------------------------------------------------------------------------------

bool is_fresh_water(const Land& land, int64_t x, int64_t z);
// The blocks are asked first: most columns are dry, and the generator takes longer.
std::optional<Spot> fresh_water_spot(const Land& land, int64_t x, int64_t z);

// ---- Where players begin ----------------------------------------------------------------------------------------------------------------------------

int64_t stand_below(const Content& content, const Land& land, int64_t x, int64_t z, int64_t from);
std::optional<Spot> accept_spawn(const Content& content, const Land& land, const Spot& at);
std::optional<Spot> nearest_spawn(const Content& content, const Land& land, int64_t x, int64_t z, int32_t radius);

class SpawnSearch {
public:
    SpawnSearch(int64_t seed, int32_t radius);
    bool next(const Land& land, sbg_spawn_place& out);
    static int32_t radius(int32_t attempt, int32_t first);

private:
    int32_t first_;
    JavaRandom random_;
    int32_t drawn_ = 0;  // over all calls, so that the circle goes on growing
};

}  // namespace stonebreak::generation

struct sbg_spawn_search : stonebreak::generation::SpawnSearch {
    using SpawnSearch::SpawnSearch;
};
