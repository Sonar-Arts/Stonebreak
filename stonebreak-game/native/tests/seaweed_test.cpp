/* Seaweed (2026-12-26, within SBW ABI 7; features.cpp seaweedAt).
 *
 * On flat water of a given depth: plants grow all over soft sea and lake floors 1-3 blocks tall (few 16 x 16 patches
 * stay bare) and in rivers sparser and shorter; every plant is a gapless column standing on the floor under a free water cell; two-deep water holds
 * one-block plants only; nothing grows in one-deep water, in the abyss, on stone, or under ice; withholding the id
 * (0, an older game) places none and moves no other feature; populate writes the plant into the world. */
#include "gen.hpp"
#include "stonebreak/worldgen.h"

#include <cstdio>
#include <cstring>
#include <unordered_map>

using namespace sbw;

namespace {

int g_failures = 0, g_checks = 0;
#define CHECK(c)                                                                                     \
    do {                                                                                             \
        ++g_checks;                                                                                  \
        if (!(c)) {                                                                                  \
            ++g_failures;                                                                            \
            std::fprintf(stderr, "  FAIL %s:%d  %s\n", __FILE__, __LINE__, #c);                      \
        }                                                                                            \
    } while (0)

struct Water {
    int depth;
    uint8_t biome;
    int8_t flow;   /* river octant, -1 = standing water */
};

int32_t waterProfile(void* user, int64_t, int64_t, sbw_column_profile* out) {
    const Water& w = *static_cast<const Water*>(user);
    for (int c = 0; c < 1024; c++) {
        out->height[c] = 64 - w.depth;
        out->water[c] = 64;
        out->biome[c] = w.biome;
        out->river_floor[c] = 0;
        out->river_roof[c] = 0;
        out->river_flow[c] = w.flow;
        out->carve[c] = 0;
    }
    return 1;
}

sbw_gen_config makeConfig(Water& w, bool withSeaweed) {
    sbw_gen_config c;
    sbw_config_defaults(&c);
    c.seed = 4242;
    c.kind = SBW_KIND_PROFILE;
    c.column_fn = waterProfile;
    c.column_user = &w;
    for (int i = 0; i < SBW_BLOCK_COUNT; i++) c.block_ids[i] = static_cast<uint16_t>(i);
    if (!withSeaweed) c.block_ids[SBW_SEAWEED] = 0;
    c.surface_prefetch = SBW_PREFETCH_OFF;
    return c;
}

struct Gen {
    const cv_generator* t = nullptr;
    explicit Gen(const sbw_gen_config& c) : t(sbw_cv_generator_create(&c)) {
        if (t == nullptr) std::fprintf(stderr, "create failed: %s\n", sbw_last_error());
    }
    ~Gen() { sbw_cv_generator_destroy(t); }
    Generator& g() const { return *static_cast<Generator*>(t->user); }
};

struct FakeWorld {
    std::unordered_map<uint64_t, uint16_t> ids;
};
uint64_t key(int64_t x, int64_t y, int64_t z) {
    return (static_cast<uint64_t>(x & 0x1FFFFF) << 42) | (static_cast<uint64_t>(y & 0x1FFFFF) << 21)
           | static_cast<uint64_t>(z & 0x1FFFFF);
}
int32_t fwGet(cv_world*, int64_t, int64_t, int64_t) { return 0; }
int32_t fwSet(cv_world* w, int64_t x, int64_t y, int64_t z, uint16_t id) {
    reinterpret_cast<FakeWorld*>(w)->ids[key(x, y, z)] = id;
    return 1;
}
int32_t fwLayerGet(cv_world*, int32_t, int64_t, int64_t, int64_t) { return 0; }
int32_t fwLayerSet(cv_world*, int32_t, int64_t, int64_t, int64_t, uint16_t) { return 1; }
int32_t fwSurface(cv_world*, int64_t, int64_t, int64_t* out) { *out = 0; return 1; }
const cv_gen_api API = {fwGet, fwSet, fwLayerGet, fwLayerSet, fwSurface, {}};

int64_t floorDiv(int64_t a, int64_t b) { return a >= 0 ? a / b : -((-a + b - 1) / b); }

bool isSeaweed(const Feature& f) { return f.kind == Feature::PLANT && !f.cells.empty() && f.cells[0].id == SBW_SEAWEED; }

/* The share of columns with a plant over 2n x n column cubes; every plant is checked on the way. */
double scan(const char* name, Water w, int n, int tallest) {
    Gen gen(makeConfig(w, true));
    Gen none(makeConfig(w, false));
    if (gen.t == nullptr || none.t == nullptr) { CHECK(false); return 0; }
    int heights[4] = {0, 0, 0, 0};
    long columns = 0, patches = 0, bare = 0;
    const Feature* sample = nullptr;
    std::shared_ptr<const FeatureTile> keep;
    for (int64_t cx = -n; cx < n; cx++) {
        for (int64_t cz = 0; cz < n; cz++) {
            auto t = gen.g().features(cx, cz);
            auto u = none.g().features(cx, cz);
            CHECK(t != nullptr && u != nullptr);
            if (!t || !u) continue;
            columns += 1024;
            size_t others = 0;
            bool grown[4] = {false, false, false, false};
            for (const Feature& f : t->fs) {
                if (!isSeaweed(f)) { others++; continue; }
                const int height = static_cast<int>(f.cells.size());
                CHECK(height >= 1 && height <= tallest);
                heights[height <= 3 ? height : 0]++;
                grown[(((f.ax & 31) >> 4) << 1) | ((f.az & 31) >> 4)] = true;
                for (int i = 0; i < height; i++) {
                    const FeatureCell& c = f.cells[static_cast<size_t>(i)];
                    CHECK(c.id == SBW_SEAWEED && c.x == f.ax && c.z == f.az && c.y == 64 - w.depth + i);
                }
                CHECK(f.cells.back().y < 63);   /* the top water cell stays water */
                if (height == tallest) { sample = &f; keep = t; }
            }
            for (bool g : grown) { patches++; bare += !g; }
            CHECK(others == u->fs.size());      /* the seaweed rule moves nothing else, and id 0 grows none */
            for (const Feature& f : u->fs) CHECK(f.cells.empty() || f.cells[0].id != 0);
        }
    }
    const int total = heights[1] + heights[2] + heights[3];
    if (sample != nullptr) {
        FakeWorld fw;
        CHECK(gen.g().populate(&API, reinterpret_cast<cv_world*>(&fw), floorDiv(sample->ax - 16, 32),
                               floorDiv(sample->ay - 2, 32), floorDiv(sample->az - 16, 32)) >= 0);
        for (const FeatureCell& c : sample->cells) {
            auto it = fw.ids.find(key(c.x, c.y, c.z));
            CHECK(it != fw.ids.end() && it->second == SBW_SEAWEED);
        }
    }
    const double share = columns > 0 ? static_cast<double>(total) / static_cast<double>(columns) : 0.0;
    std::printf("  %-22s %5d plants (%d / %d / %d tall) = %.4f of the floor, %ld of %ld patches bare\n", name, total,
                heights[1], heights[2], heights[3], share, bare, patches);
    if (tallest == 3) CHECK(bare * 50 < patches);   /* spread out: no wide bare stretches in a sea or a lake */
    return share;
}

} // namespace

int main() {
    const double sea = scan("sea, 10 deep", {10, SBW_OCEAN, -1}, 6, 3);
    const double lake = scan("lake, 6 deep", {6, SBW_PLAINS, -1}, 6, 3);
    const double river = scan("river, 4 deep", {4, SBW_PLAINS, 2}, 6, 2);
    CHECK(sea > 0.12 && sea < 0.25);
    CHECK(lake > 0.12 && lake < 0.25);
    CHECK(river > 0.02 && river < sea / 2);
    CHECK(scan("sea, 2 deep", {2, SBW_OCEAN, -1}, 4, 1) > 0);
    CHECK(scan("sea, 1 deep", {1, SBW_OCEAN, -1}, 4, 0) == 0);
    CHECK(scan("sea, 100 deep", {100, SBW_OCEAN, -1}, 6, 3) > 0.12);
    CHECK(scan("sea, 101 deep", {101, SBW_OCEAN, -1}, 4, 0) == 0);
    CHECK(scan("ice fields, 10 deep", {10, SBW_ICE_FIELDS, -1}, 4, 0) == 0);
    std::printf("seaweed_test: %d checks, %d failures\n", g_checks, g_failures);
    return g_failures == 0 ? 0 : 1;
}
