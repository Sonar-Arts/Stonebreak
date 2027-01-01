#include "game/generation/land.hpp"

#include "game/abi.hpp"
#include "game/java.hpp"
#include "game/java_math.hpp"
#include "game/world/world.hpp"

#include <algorithm>
#include <cmath>
#include <limits>
#include <utility>
#include <vector>

namespace stonebreak::generation {

double distance(const Spot& a, const Spot& b) {
    const double x = a[0] - b[0];
    const double y = a[1] - b[1];
    const double z = a[2] - b[2];
    return std::sqrt(x * x + (y * y + z * z));
}

// ---- What is asked -------------------------------------------------------------------------------------------------------------------------------------

Land::Land(const sbg_land* land) : l_(abi::need(land, "land")) {
    if (l_.ready == nullptr || l_.biome == nullptr || l_.height == nullptr || l_.made_water == nullptr) throw Error("land that answers nothing");
    if (l_.world == nullptr && (l_.block == nullptr || l_.still_water == nullptr || l_.surface == nullptr || l_.top == nullptr)) {
        throw Error("land without cells");
    }
}

int32_t Land::block(int64_t x, int64_t y, int64_t z) const { return l_.world != nullptr ? l_.world->block({x, y, z}) : l_.block(l_.user, x, y, z); }

bool Land::still_water(int64_t x, int64_t y, int64_t z) const {
    return l_.world != nullptr ? l_.world->water({x, y, z}) == SBG_WATER_SOURCE : l_.still_water(l_.user, x, y, z) != 0;
}

int64_t Land::surface(int64_t x, int64_t z) const {
    if (l_.world == nullptr) return l_.surface(l_.user, x, z);
    int64_t y = SBG_MIN_Y;
    if (!l_.world->closed() && cv_surface_y(l_.world->voxels(), x, z, &y) < 0) throw Error("cv_surface_y failed");
    return y;
}

int64_t Land::top(int64_t x, int64_t z) const {
    if (l_.world == nullptr) return l_.top(l_.user, x, z);
    int64_t y = SBG_MIN_Y;
    if (!l_.world->closed() && cv_top_y(l_.world->voxels(), x, z, &y) < 0) throw Error("cv_top_y failed");
    return y;
}

int32_t Land::biome(const Spot& at) const { return biome(java::to_int(std::floor(at[0])), java::to_int(std::floor(at[2]))); }

// ---- Standing ------------------------------------------------------------------------------------------------------------------------------------------

std::optional<Spot> standing_place(const Content& content, const Land& land, int64_t x, int64_t z) {
    if (!land.ready_at(x, z)) return std::nullopt;
    // Water does not keep the sky out: in a lake this is its bed, where there is no room for the body.
    const int64_t y = land.surface(x, z);
    if (y >= SBG_MAX_Y || !can_stand(content, y, [&](int64_t at) { return land.block(x, at, z); })) return std::nullopt;
    return Spot{static_cast<double>(x) + 0.5, static_cast<double>(y), static_cast<double>(z) + 0.5};
}

// ---- Fresh water ---------------------------------------------------------------------------------------------------------------------------------------

bool is_fresh_water(const Land& land, int64_t x, int64_t z) {
    constexpr int64_t SEA = 12;  // so far off it must be: nothing in a river's mouth
    constexpr std::pair<int64_t, int64_t> PROBES[] = {{0, 0}, {SEA, 0}, {-SEA, 0}, {0, SEA}, {0, -SEA}};
    const int32_t here = land.biome(static_cast<int32_t>(x), static_cast<int32_t>(z));
    if (here == SBG_NONE || land.made_water(x, z) == SBG_NO_WATER) return false;
    for (const auto& [dx, dz] : PROBES) {
        const int32_t b = dx == 0 && dz == 0 ? here : land.biome(static_cast<int32_t>(x + dx), static_cast<int32_t>(z + dz));
        if (b == SBG_BIOME_OCEAN || b == SBG_BIOME_ICE_FIELDS) return false;
    }
    return true;
}

std::optional<Spot> fresh_water_spot(const Land& land, int64_t x, int64_t z) {
    constexpr int64_t DEPTH = 2;  // at least
    constexpr int64_t REACH = 4;
    constexpr int32_t AREA = 24;  // of the columns that far each way, so many are water as high as here
    if (!land.ready_at(x, z)) return std::nullopt;
    const int64_t bed = land.surface(x, z);
    int64_t top = bed;
    while (land.still_water(x, top, z)) top++;
    if (top - bed < DEPTH) return std::nullopt;
    int32_t area = 0;
    for (int64_t dx = -REACH; dx <= REACH; dx++) {
        for (int64_t dz = -REACH; dz <= REACH; dz++) area += land.still_water(x + dx, top - 1, z + dz) ? 1 : 0;
    }
    if (area < AREA || !is_fresh_water(land, x, z)) return std::nullopt;
    return Spot{static_cast<double>(x) + 0.5, static_cast<double>(bed + top) * 0.5, static_cast<double>(z) + 0.5};
}

// ---- Where players begin --------------------------------------------------------------------------------------------------------------------------------

namespace {

constexpr int32_t FIRST_ATTEMPTS = 64;  // before the circle grows,
constexpr int32_t NEXT_ATTEMPTS = 32;   // and before it grows again
constexpr int32_t MOST_ATTEMPTS = 512;
constexpr int32_t WIDEST = 256'000;  // seas are tens of thousands of blocks across
constexpr int64_t LAND_AROUND = 48;  // so far on each side there has to be land too: no islet and no sandbar

// By the land as it was made. Out of the generator's reach the surface of what is there.
int64_t stand_as_made(const Land& land, int64_t x, int64_t z) {
    if (x != static_cast<int32_t>(x) || z != static_cast<int32_t>(z)) return land.surface(x, z);
    return int64_t{land.height(static_cast<int32_t>(x), static_cast<int32_t>(z))} + 1;
}

int64_t dry_stand(const Land& land, int64_t x, int64_t z) {
    const int64_t y = stand_as_made(land, x, z);
    if (y <= SBG_MIN_Y || y >= SBG_MAX_Y) return SBG_NO_STAND;
    return land.made_water(x, z) > y - 1 ? SBG_NO_STAND : y;
}

}  // namespace

int64_t stand_below(const Content& content, const Land& land, int64_t x, int64_t z, int64_t from) {
    constexpr int64_t DEEPEST = 384;  // further down it is a cave
    const auto air = [&](int64_t y) {
        const int32_t b = land.block(x, y, z);
        return b < 0 || b == content.blocks.AIR;
    };
    for (int64_t y = std::min<int64_t>(from, SBG_MAX_Y - 2); y >= std::max<int64_t>(SBG_MIN_Y + 1, from - DEEPEST); y--) {
        if (!air(y - 1) && land.block(x, y - 1, z) != content.blocks.WATER && air(y) && air(y + 1)) return y;
    }
    return SBG_NO_STAND;
}

std::optional<Spot> accept_spawn(const Content& content, const Land& land, const Spot& at) {
    constexpr int64_t PIT = 4;  // deeper than this under the land as it was made something has cut it out
    const int64_t x = java::floor_long(at[0]);
    const int64_t z = java::floor_long(at[2]);
    const int64_t y = stand_below(content, land, x, z, land.top(x, z));
    if (y == SBG_NO_STAND || java::floor_long(at[1]) - y > PIT || land.made_water(x, z) > y - 1) return std::nullopt;
    return Spot{static_cast<double>(x) + 0.5, static_cast<double>(y), static_cast<double>(z) + 0.5};
}

std::optional<Spot> nearest_spawn(const Content& content, const Land& land, int64_t x, int64_t z, int32_t radius) {
    std::vector<std::pair<int32_t, int32_t>> around;
    const auto far = [](const std::pair<int32_t, int32_t>& o) { return o.first * o.first + o.second * o.second; };
    for (int32_t dx = -radius; dx <= radius; dx++) {
        for (int32_t dz = -radius; dz <= radius; dz++) {
            if (far({dx, dz}) <= radius * radius) around.emplace_back(dx, dz);
        }
    }
    std::ranges::stable_sort(around, {}, far);
    for (const auto& [dx, dz] : around) {
        const Spot at{static_cast<double>(x + dx), static_cast<double>(stand_as_made(land, x + dx, z + dz)), static_cast<double>(z + dz)};
        if (const auto found = accept_spawn(content, land, at)) return found;
    }
    return std::nullopt;
}

SpawnSearch::SpawnSearch(int64_t seed, int32_t radius) : first_(radius > 0 ? radius : 1000), random_(seed ^ 0x5BAAAD5) {}

int32_t SpawnSearch::radius(int32_t attempt, int32_t first) {
    if (attempt < FIRST_ATTEMPTS) return first;
    const int32_t rings = 1 + (attempt - FIRST_ATTEMPTS) / NEXT_ATTEMPTS;
    return static_cast<int32_t>(std::min<int64_t>(std::max<int64_t>(int64_t{first} << std::min(rings, 30), first), WIDEST));
}

bool SpawnSearch::next(const Land& land, sbg_spawn_place& out) {
    while (drawn_ < MOST_ATTEMPTS) {
        const int32_t r = radius(drawn_, first_);
        drawn_++;
        const int64_t x = random_.nextInt(2 * r + 1) - r;
        const int64_t z = random_.nextInt(2 * r + 1) - r;
        const int64_t y = dry_stand(land, x, z);
        if (y == SBG_NO_STAND || dry_stand(land, x + LAND_AROUND, z) == SBG_NO_STAND || dry_stand(land, x - LAND_AROUND, z) == SBG_NO_STAND ||
            dry_stand(land, x, z + LAND_AROUND) == SBG_NO_STAND || dry_stand(land, x, z - LAND_AROUND) == SBG_NO_STAND) {
            continue;
        }
        out = {.x = x, .y = y, .z = z, .radius = r, .attempt = drawn_};
        return true;
    }
    out = {.x = 0, .y = SBG_SEA_LEVEL + 36, .z = 0, .radius = radius(MOST_ATTEMPTS, first_), .attempt = MOST_ATTEMPTS};
    return false;
}

}  // namespace stonebreak::generation
