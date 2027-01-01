// What a world's land is made with, how many tiles are kept of it, and the rules of who comes to it that need no blocks.
#include "check.hpp"

#include "game/generation/land.hpp"
#include "game/generation/shade.hpp"
#include "game/generation/spawner.hpp"
#include "game/generation/terrain.hpp"
#include "game/generation/trees.hpp"
#include "game/generation/versions.hpp"

#include <vector>

using namespace stonebreak;
using namespace stonebreak::generation;

namespace {

void choices_of_a_world() {
    CHECK(curve(0, 1).rates[0] == 48.0 && curve(0, 2).rates[0] == 32.0 && curve(2, 1).rates[2] == 6.85);
    CHECK(curve(1, 1).shelf_rate == 0.0 && curve(1, 2).shelf_rate == 3.0 && curve(0, 2).knots[2] == 10.0);
    CHECK(curve(0, 99).number == CURRENT_CURVE && scale(-1).metres == 60.0);
    CHECK(shape(1).surface == 0 && shape(3).surface == 1 && shape(3).curve == 2 && shape(0).number == CURRENT_SHAPE);
    for (int32_t i = 0; i < FEATURES; i++) {
        CHECK(features(i).number == i && (features(i).boulders != 0) == (i >= 1) && (features(i).shade != 0) == (i >= 5));
        CHECK(features(i).boulders == 0 || features(i).rock_bank == 1);
    }
    CHECK(parse_layout(" Zones ") == 1 && !parse_layout("") && !parse_layout("belt"));
    CHECK(parse_curve("2") == 2 && parse_curve("v1") == 1 && !parse_curve("3") && !parse_curve("V3") && !parse_curve(""));
    CHECK(parse_type("diffusion") == SBG_TERRAIN_MODEL && !parse_type("noise"));
    CHECK(model_path(" a\\b ") == "a/b" && model_title("checkpoints/exp2-r3/", "0123456789abcdef") == "exp2-r3 (0123456789ab)" && model_title("v4", "") == "v4");
}

void tiles() {
    CHECK(overview_lod(0) == 4 && overview_lod(1) == 8 && overview_lod(2) == 16);  // whole cells of the model's planner
    CHECK(square_tiles(0, 256) == 1);
    CHECK(square_tiles(256, 256) == 9);
    CHECK(square_tiles(1024 + 256, 256) == 121);
    const int32_t square = square_tiles(4096, 512);
    const int32_t ring = ring_tiles(2048, 4096, 512);
    CHECK(ring < square && ring > 0 && ring_tiles(0, 4096, 512) == square);
    for (int32_t q = 0; q < SBG_LOD_QUALITIES; q++) {  // the bounds hold what every quality needs
        const int32_t cells = lod_quality(q).blocks_per_cell;
        const int32_t need = square_tiles(std::max(128, std::min(80 * 16, 8 * cells)) + 256, 256);
        CHECK(need <= NEAR_TILES_MAX && (need >= NEAR_TILES_MIN || cells < 128));
    }
}

void far_terrain() {
    const sbg_lod_bands b = lod_bands(64, 2048, 128);
    CHECK(b.blocks_per_cell == 64 && b.level == 5 && b.standby == 64);
    CHECK(lod_bands(1, 0, 0).blocks_per_cell == 46 && lod_bands(1, 0, 0).level == 0 && lod_bands(46, 1 << 30, 0).level == SBG_LOD_LEVELS);
    CHECK(lod_quality(3).carve_level == 4 && lod_quality(77).blocks_per_cell == 64);
}

void the_shade_is_in_regions() {
    int32_t inside = 0;
    int32_t edges = 0;
    bool before = false;
    for (int64_t x = 0; x < 2'000'000; x += 97) {
        const bool here = is_shade_region(1234, x, 0);
        inside += here ? 1 : 0;
        edges += here != before ? 1 : 0;
        before = here;
    }
    const double share = inside / (2'000'000 / 97.0);
    CHECK(share > 0.01 && share < 0.06);
    CHECK(inside > edges * 3);  // wide, not sprinkled
}

void the_search_widens() {
    for (int32_t i = 0; i < 64; i++) CHECK(SpawnSearch::radius(i, 1000) == 1000);
    CHECK(SpawnSearch::radius(64, 1000) == 2000 && SpawnSearch::radius(95, 1000) == 2000 && SpawnSearch::radius(96, 1000) == 4000);
    int32_t last = 0;
    for (int32_t i = 0; i < 2000; i++) {
        const int32_t r = SpawnSearch::radius(i, 1000);
        CHECK(r >= last && r <= 256'000);
        last = r;
    }
    CHECK(last == 256'000);
}

void animals_by_area() {
    const auto seen = [](int32_t view) { return (2 * view + 1) * (2 * view + 1); };
    CHECK(animal_limit(0) == 0 && animal_limit(seen(4)) == 10 && animal_limit(seen(8)) == 35 && animal_limit(seen(12)) == 76 && animal_limit(seen(24)) == 291);
    for (int32_t area = 0; area <= 2401; area++) CHECK(animal_limit(area + 1) >= animal_limit(area));  // more land never has fewer
}

// The Shade is all land west of 0.
sbg_land half_shade() {
    sbg_land l{};
    l.block = [](void*, int64_t, int64_t, int64_t) { return 0; };
    l.still_water = [](void*, int64_t, int64_t, int64_t) { return 0; };
    l.surface = l.top = [](void*, int64_t, int64_t) -> int64_t { return 64; };
    l.ready = [](void*, int64_t, int64_t) { return 1; };
    l.biome = [](void*, int32_t x, int32_t) -> int32_t { return x < 0 ? SBG_BIOME_SHADE : SBG_BIOME_PLAINS; };
    l.height = [](void*, int32_t, int32_t) { return 63; };
    l.made_water = [](void*, int64_t, int64_t) -> int32_t { return SBG_NO_WATER; };
    return l;
}

void a_lap_in_the_shade() {
    const sbg_land made = half_shade();
    const Land land(&made);
    const auto player = [](int32_t number, double x, int32_t alive) { return Player{.x = x, .y = 64, .z = 0, .view = 8, .alive = alive, .number = number, .reserved = 0}; };
    const auto laps = [&](ShadeClock& clock, int32_t seconds, int32_t watched, const std::vector<Player>& players) {
        int32_t n = 0;
        for (int32_t i = 0; i < seconds; i++) {
            for (const Player& p : clock.run(players, 1.0f, land)) n += p.number == watched ? 1 : 0;
        }
        return n;
    };
    ShadeClock a(90);
    CHECK(laps(a, 89, 1, {player(1, -10, 1)}) == 0 && laps(a, 1, 1, {player(1, -10, 1)}) == 1 && a.at(1) == 0.0f);  // on the minute and a half
    CHECK(laps(a, 360, 1, {player(1, -10, 1)}) == 4);
    CHECK(laps(a, 360, 2, {player(2, 10, 1)}) == 0);  // outside it never runs
    ShadeClock left(90);
    laps(left, 80, 1, {player(1, -10, 1)});
    laps(left, 1, 1, {player(1, 10, 1)});
    CHECK(laps(left, 80, 1, {player(1, -10, 1)}) == 0 && laps(left, 10, 1, {player(1, -10, 1)}) == 1);
    ShadeClock died(90);
    laps(died, 80, 1, {player(1, -10, 1), player(2, -10, 1)});
    laps(died, 1, 1, {player(1, -10, 0)});
    CHECK(died.at(1) == 0.0f && died.at(2) == 0.0f);
    ShadeClock two(90);
    laps(two, 60, 1, {player(1, -10, 1)});
    laps(two, 30, 1, {player(1, -10, 1), player(2, -20, 1)});
    CHECK(two.at(1) == 0.0f && two.at(2) == 30.0f);
}

void trees_need_so_much_room() {
    for (int32_t s = 0; s < trees::SPECIES; s++) {
        const trees::Extent e = trees::extent(static_cast<trees::Species>(s));
        CHECK(e.height >= e.wood && e.reach > 0);
    }
}

}  // namespace

int main() {
    choices_of_a_world();
    tiles();
    far_terrain();
    the_shade_is_in_regions();
    the_search_widens();
    animals_by_area();
    a_lap_in_the_shade();
    trees_need_so_much_room();
    return report();
}
