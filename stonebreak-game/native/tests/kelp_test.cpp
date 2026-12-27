/* Kelp (2026-12-26, within SBW ABI 7; features.cpp kelpAt).
 *
 * On flat water of a given depth: forests with bare floor (or seaweed) between them; every plant is a gapless column from
 * the floor to just below the surface, whole in the world populate writes even at the greatest depth and across cube
 * borders; none in rivers, shallow or deep water, or under ice; withholding the id (0, an older game) places none and
 * changes no other feature but the seaweed whose columns kelp takes. */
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

sbw_gen_config makeConfig(Water& w, bool withKelp) {
    sbw_gen_config c;
    sbw_config_defaults(&c);
    c.seed = 4242;
    c.kind = SBW_KIND_PROFILE;
    c.column_fn = waterProfile;
    c.column_user = &w;
    for (int i = 0; i < SBW_BLOCK_COUNT; i++) c.block_ids[i] = static_cast<uint16_t>(i);
    if (!withKelp) c.block_ids[SBW_KELP] = 0;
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

bool isPlant(const Feature& f, uint16_t id) { return f.kind == Feature::PLANT && !f.cells.empty() && f.cells[0].id == id; }

/* The share of columns with kelp over 2n x n column cubes; every plant is checked on the way. */
double scan(const char* name, Water w, int n) {
    Gen gen(makeConfig(w, true));
    Gen none(makeConfig(w, false));
    if (gen.t == nullptr || none.t == nullptr) { CHECK(false); return 0; }
    long columns = 0, plants = 0, patches = 0, bare = 0;
    const Feature* sample = nullptr;
    std::shared_ptr<const FeatureTile> keep;
    for (int64_t cx = -n; cx < n; cx++) {
        for (int64_t cz = 0; cz < n; cz++) {
            auto t = gen.g().features(cx, cz);
            auto u = none.g().features(cx, cz);
            CHECK(t != nullptr && u != nullptr);
            if (!t || !u) continue;
            columns += 1024;
            size_t others = 0, seaweed = 0, othersWithout = 0, seaweedWithout = 0;
            long here = 0;
            for (const Feature& f : t->fs) {
                if (isPlant(f, SBW_SEAWEED)) { seaweed++; continue; }
                if (!isPlant(f, SBW_KELP)) { others++; continue; }
                here++;
                CHECK(static_cast<int>(f.cells.size()) == w.depth - 1);   /* full-grown: one water cell stays free */
                for (size_t i = 0; i < f.cells.size(); i++) {
                    const FeatureCell& c = f.cells[i];
                    CHECK(c.id == SBW_KELP && c.x == f.ax && c.z == f.az && c.y == 64 - w.depth + static_cast<int64_t>(i));
                }
                sample = &f;
                keep = t;
            }
            for (const Feature& f : u->fs) {
                CHECK(!isPlant(f, SBW_KELP) && (f.cells.empty() || f.cells[0].id != 0));
                if (isPlant(f, SBW_SEAWEED)) seaweedWithout++; else othersWithout++;
            }
            CHECK(others == othersWithout);
            CHECK(seaweed <= seaweedWithout && seaweed + static_cast<size_t>(here) >= seaweedWithout);
            plants += here;
            patches++;
            bare += here == 0;
        }
    }
    if (sample != nullptr) {
        FakeWorld fw;
        for (int dy = -1; dy <= 1; dy++) {   /* exactly one of these cubes owns the plant */
            CHECK(gen.g().populate(&API, reinterpret_cast<cv_world*>(&fw), floorDiv(sample->ax - 16, 32),
                                   floorDiv(sample->ay - 2, 32) + dy, floorDiv(sample->az - 16, 32)) >= 0);
        }
        for (const FeatureCell& c : sample->cells) {
            auto it = fw.ids.find(key(c.x, c.y, c.z));
            CHECK(it != fw.ids.end() && it->second == SBW_KELP);
        }
    }
    const double share = columns > 0 ? static_cast<double>(plants) / static_cast<double>(columns) : 0.0;
    std::printf("  %-22s %6ld plants = %.4f of the floor, %ld of %ld cubes bare\n", name, plants, share, bare, patches);
    if (plants > 0) CHECK(bare > 0);   /* forests, not a carpet */
    return share;
}

} // namespace

int main() {
    const double sea = scan("sea, 27 deep", {27, SBW_OCEAN, -1}, 10);
    CHECK(sea > 0.005 && sea < 0.05);
    CHECK(scan("lake, 6 deep", {6, SBW_PLAINS, -1}, 10) > 0.005);
    for (int depth = 28; depth <= 31; depth++) CHECK(scan("sea, 28-31 deep", {depth, SBW_OCEAN, -1}, 6) > 0);
    CHECK(scan("sea, 5 deep", {5, SBW_OCEAN, -1}, 6) == 0);
    CHECK(scan("sea, 32 deep", {32, SBW_OCEAN, -1}, 6) == 0);
    CHECK(scan("river, 10 deep", {10, SBW_PLAINS, 2}, 6) == 0);
    CHECK(scan("ice fields, 20 deep", {20, SBW_ICE_FIELDS, -1}, 6) == 0);
    std::printf("kelp_test: %d checks, %d failures\n", g_checks, g_failures);
    return g_failures == 0 ? 0 : 1;
}
