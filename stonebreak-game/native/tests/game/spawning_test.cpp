// Where creatures can stand, when those of the night come, what the Shade does to who comes, and the room trees take, on land made up here, with the
// game's own blocks.
//   game_spawning_test <the engine's library> <the game's resources>
#include "check.hpp"

#include "game/content.hpp"
#include "game/generation/spawner.hpp"
#include "game/generation/trees.hpp"
#include "java_compat.hpp"

#include <algorithm>
#include <cstdlib>
#include <map>
#include <vector>

using namespace stonebreak;
using namespace stonebreak::generation;

namespace {

void standing(const Content& c) {
    const BlockNumbers& b = c.blocks;
    constexpr int64_t Y = SBG_SEA_LEVEL + 40;
    const auto on = [&](int64_t y, int32_t ground, int32_t cover) {
        return can_stand(c, y, [&](int64_t at) { return at < y ? ground : at == y ? cover : b.AIR; });
    };
    // The same ground at every height there is: no band of heights may come back.
    for (const int64_t y : {int64_t{SBG_MIN_Y} + 1, int64_t{-100}, int64_t{1}, int64_t{SBG_SEA_LEVEL}, Y, int64_t{SBG_MAX_Y} / 2, int64_t{SBG_MAX_Y} - 2}) CHECK(on(y, b.GRASS, b.AIR));
    for (const int64_t y : {int64_t{SBG_MIN_Y}, int64_t{SBG_MIN_Y} - 1, int64_t{SBG_MAX_Y} - 1}) CHECK(!on(y, b.GRASS, b.AIR));
    CHECK(!can_stand(c, Y, [&](int64_t) { return b.STONE; }) && !can_stand(c, Y, [&](int64_t) { return b.AIR; }));
    CHECK(!on(Y, b.SAND, b.WATER));  // a sea bed
    for (const int32_t tree : {b.LEAVES, b.PINE_LEAVES, b.ELM_LEAVES, b.WOOD, b.PINE, b.ELM_WOOD_LOG}) CHECK(!on(Y, tree, b.AIR));
    for (const int32_t cover : {b.SNOW, b.ROSE, b.DANDELION, b.WILDGRASS}) CHECK(on(Y, b.SNOWY_DIRT, cover));
    CHECK(!can_stand(c, Y, [&](int64_t at) { return at == Y ? b.AIR : b.STONE; }));  // one cell is not enough
    CHECK(!can_stand(c, Y, [](int64_t) { return -1; }) && can_stand(c, Y, [&](int64_t at) { return at < Y ? b.GRASS : -1; }));
}

// Flat grass, the Shade west of 0, one player, and a night that can be told how it is.
struct Night {
    const Content& content;
    double x;
    bool dark = true;
    float fog = 1.0f;
    bool camp = false;
    std::vector<sbg_creature> creatures{};
    JavaRandom random{7};
    std::map<int32_t, int32_t> came{};
    std::vector<int32_t> groups{};

    static Night& of(void* user) { return *static_cast<Night*>(user); }

    void pass(Spawner& spawner, int32_t seconds) {
        sbg_land l{};
        l.user = this;
        l.block = [](void* u, int64_t, int64_t y, int64_t) { return y < 64 ? of(u).content.blocks.GRASS : of(u).content.blocks.AIR; };
        l.still_water = [](void*, int64_t, int64_t, int64_t) { return 0; };
        l.surface = l.top = [](void*, int64_t, int64_t) -> int64_t { return 64; };
        l.ready = [](void*, int64_t, int64_t) { return 1; };
        l.biome = [](void*, int32_t at, int32_t) -> int32_t { return at < 0 ? SBG_BIOME_SHADE : SBG_BIOME_PLAINS; };
        l.height = [](void*, int32_t, int32_t) { return 63; };
        l.made_water = [](void*, int64_t, int64_t) -> int32_t { return SBG_NO_WATER; };
        sbg_spawn_host h{};
        h.user = this;
        h.players = [](void* u, sbg_spawn_player* out, int32_t cap) {
            if (cap > 0) *out = {.x = of(u).x, .y = 64, .z = 0, .view = 4, .alive = 1, .number = 1, .reserved = 0};
            return 1;
        };
        h.creatures = [](void* u, sbg_creature* out, int32_t cap) {
            const auto& all = of(u).creatures;
            for (size_t i = 0; i < all.size() && i < static_cast<size_t>(cap); i++) out[i] = all[i];
            return static_cast<int32_t>(all.size());
        };
        h.crowd = [](void*, double, double, double) { return 0; };
        h.night = [](void* u) { return of(u).dark ? 1 : 0; };
        h.fog = [](void* u) { return of(u).fog; };
        h.camp = [](void* u, double, double, double) { return of(u).camp ? 1 : 0; };
        h.place = [](void* u, int32_t kind, int32_t, double px, double py, double pz) {
            Night& n = of(u);
            n.came[kind]++;
            n.creatures.push_back({.x = px, .y = py, .z = pz, .kind = kind, .called = 1, .stays = 1, .reserved = 0});
            return static_cast<int32_t>(n.creatures.size()) - 1;
        };
        h.turn = [](void*, int32_t, float) {};
        h.group = [](void* u, const int32_t*, int32_t count) { of(u).groups.push_back(count); };
        h.remove = [](void*, int32_t) {};
        const sbg_random dice{.user = this, .next_int = [](void* u, int32_t bound) { return of(u).random.nextInt(bound); }, .next_float = [](void* u) { return of(u).random.nextFloat(); }};
        const Land land(&l);
        Spawning s{.content = content, .land = land, .host = h, .chance = Chance(dice)};
        for (int32_t i = 0; i < seconds; i++) spawner.tick(s, 1.0f);
    }
};

void the_night(const Content& c) {
    {
        Spawner s;
        Night day{.content = c, .x = 500, .dark = false};
        day.pass(s, 200);
        CHECK(day.came[SBG_MOB_GOBLIN] == 0 && day.came[SBG_MOB_COW] + day.came[SBG_MOB_SHEEP] + day.came[SBG_MOB_CHICKEN] + day.came[SBG_MOB_GOOSE] > 0);
    }
    {
        Spawner s;
        Night night{.content = c, .x = 500};
        night.pass(s, 20);
        CHECK(night.came[SBG_MOB_GOBLIN] >= 2 && night.groups.size() == 1);  // a band at the first chance
        night.pass(s, 2000);
        CHECK(night.came[SBG_MOB_GOBLIN] <= 8 && night.came[SBG_MOB_VESTIGE] == 0);
    }
    {
        Spawner s;
        Night camp{.content = c, .x = 500, .camp = true};
        camp.pass(s, 400);
        CHECK(camp.came[SBG_MOB_GOBLIN] == 0);
    }
    {
        Spawner s;
        Night shade{.content = c, .x = -500, .fog = 0.3f};
        shade.pass(s, 400);
        CHECK(shade.came[SBG_MOB_VESTIGE] == 0);  // dusk is not enough
        shade.fog = 1.0f;
        shade.pass(s, 89);
        const int32_t first = shade.came[SBG_MOB_VESTIGE];
        shade.pass(s, 900);
        CHECK(first <= 2 && shade.came[SBG_MOB_VESTIGE] >= 1 && shade.came[SBG_MOB_VESTIGE] <= 2);  // never more about
    }
    int32_t bands = 0;
    for (int64_t seed = 0; seed < 50; seed++) {  // goblins are rare there: one try in fifty
        Spawner s;
        Night shade{.content = c, .x = -500, .fog = 0.0f};
        shade.random.setSeed(seed);
        shade.pass(s, 20);
        bands += shade.came[SBG_MOB_GOBLIN] > 0 ? 1 : 0;
    }
    CHECK(bands <= 5);
}

// The Shade is the Vestiges': one group of animals in ten stays there, and a Vestige comes only into it, for somebody who stands in it.
void the_shade(const Content& c) {
    const auto animals = [&](double x) {
        int32_t n = 0;
        for (int64_t seed = 0; seed < 40; seed++) {
            Spawner s;
            Night day{.content = c, .x = x, .dark = false, .fog = 0.0f};
            day.random.setSeed(seed);
            day.pass(s, 10);  // the first chance
            n += static_cast<int32_t>(day.creatures.size());
        }
        return n;
    };
    const int32_t outside = animals(5000), inside = animals(-5000);
    CHECK(outside > 300 && inside > 0 && inside * 5 < outside);

    int32_t beside = 0, within = 0;
    for (int64_t seed = 0; seed < 20; seed++) {
        Spawner s, t;
        Night out{.content = c, .x = 5}, in{.content = c, .x = -5};  // on both sides of the edge, the Shade in reach of both
        out.random.setSeed(seed);
        in.random.setSeed(seed);
        out.pass(s, 200);
        beside += out.came[SBG_MOB_VESTIGE];
        in.pass(t, 89);
        CHECK(in.came[SBG_MOB_VESTIGE] == 0);
        in.pass(t, 1);  // a minute and a half
        within += in.came[SBG_MOB_VESTIGE];
        in.pass(t, 400);
        for (const sbg_creature& v : in.creatures) CHECK(v.kind != SBG_MOB_VESTIGE || v.x < 0);
    }
    CHECK(beside == 0 && within >= 10);
}

// A sapling asks for this much known land, and free cells over it, before it grows. The numbers are those of the trees' Java classes.
void trees_keep_to_their_room(const Content& c) {
    constexpr trees::Extent WAS[] = {{13, 3, 7}, {18, 4, 15}, {13, 2, 11}, {28, 7, 11}, {13, 7, 8}};
    for (int32_t i = 0; i < trees::SPECIES; i++) {
        const auto species = static_cast<trees::Species>(i);
        const trees::Extent e = trees::extent(species);
        CHECK(e.height == WAS[i].height && e.reach == WAS[i].reach && e.wood == WAS[i].wood);
        int32_t top = 0, side = 0, lowest = 0;
        for (int32_t n = 0; n < 400; n++) {
            for (const auto& [at, block] : trees::grow(c, species, n * 7, 64, n * -13).cells()) {
                top = std::max(top, at.y);
                lowest = std::min(lowest, at.y);
                side = std::max({side, std::abs(at.x), std::abs(at.z)});
            }
        }
        CHECK(top <= e.height && top > e.height / 2 && lowest == 0 && side <= e.reach && side >= e.reach - 1);
    }
}

}  // namespace

int main(int, char** argv) {
    if (sbg_engine(engine_at(argv[1])) != SBG_OK) {
        std::fprintf(stderr, "%s\n", sbg_last_error());
        return 1;
    }
    mason::host::Assets assets(mason::host::folders({argv[2]}), 4);
    Content content(assets);
    content.start();
    content.load();
    standing(content);
    the_night(content);
    the_shade(content);
    trees_keep_to_their_room(content);
    return report();
}
