/* cv_generator.lod_surface: the far terrain's view of land nobody generated.
 *  - trees as boxes against what FastLodMesher (Java, gone) made of every kind, trunk height, level and crown: golden/lod_trees.txt
 *    holds the ids of trunk and leaves per kind, then kind, trunk, level, number of faces and an FNV-1a hash of them, sorted;
 *  - columns, cave mouths, trees and their count against the samplers it is made of, on Standard land and at every level;
 *  - the distance a column_fn can ask for, the generator that answers for coarse cells, a refused profile. */
#include "gen.hpp"
#include "stonebreak/worldgen.h"

#include <algorithm>
#include <array>
#include <atomic>
#include <cstdio>
#include <fstream>
#include <string>
#include <vector>

using namespace sbw;

namespace {

int g_failures = 0, g_checks = 0;
#define CHECK(c)                                                                                     \
    do {                                                                                             \
        ++g_checks;                                                                                  \
        if (!(c)) {                                                                                  \
            ++g_failures;                                                                            \
            if (g_failures < 30) std::fprintf(stderr, "  FAIL %s:%d  %s\n", __FILE__, __LINE__, #c); \
        }                                                                                            \
    } while (0)

using Face = std::array<int16_t, 8>; /* face, x, y, z, width, height, layer (id * 6 + side), cutout */

void addFaces(std::vector<Face>& to, const cv_lod_box& b) {
    const auto put = [&](int face, int x, int y, int z, int w, int h, int side) {
        Face f{};
        const int v[8] = {face, x, y, z, w, h, b.id * 6 + side, (b.flags & CV_LOD_BOX_CUTOUT) != 0 ? 1 : 0};
        for (size_t i = 0; i < f.size(); i++) f[i] = static_cast<int16_t>(v[i]);
        to.push_back(f);
    };
    const int w = b.x1 - b.x0, d = b.z1 - b.z0, h = b.y1 - b.y0, end = (b.flags & CV_LOD_BOX_LYING) != 0 ? 2 : 0;
    if ((b.flags & CV_LOD_BOX_TOP) != 0) put(0, b.x0, b.y1, b.z0, w, d, end);
    if ((b.flags & CV_LOD_BOX_BOTTOM) != 0) put(1, b.x0, b.y0, b.z0, w, d, end);
    put(2, b.x0, b.y0, b.z0, w, h, 2);
    put(3, b.x0, b.y0, b.z1, w, h, 2);
    put(4, b.x1, b.y0, b.z0, d, h, 2);
    put(5, b.x0, b.y0, b.z0, d, h, 2);
}

void testTrees() {
    std::ifstream in(LOD_TREES_GOLDEN);
    Config c;
    constexpr int kLog[] = {SBW_WOOD, SBW_ELM_WOOD_LOG, SBW_PINE, SBW_CYPRESS_LOG, SBW_DRY_OAK_LOG};
    constexpr int kLeaves[] = {SBW_LEAVES, SBW_ELM_LEAVES, SBW_PINE_LEAVES, SBW_CYPRESS_LEAVES, SBW_DRY_OAK_LEAVES};
    for (int k = 0; k < 5; k++) in >> c.id[kLog[k]] >> c.id[kLeaves[k]];
    int kind, trunk, level, count, cases = 0;
    std::string hash;
    while (in >> kind >> trunk >> level >> count >> hash) {
        cv_lod_box box[16];
        const int32_t n = lodTree(c, kind, trunk, level >= 3 ? 2 : 1, level <= 1, 7, 9, 16 + 7, 32 + 9, 0, box, 16);
        CHECK(n > 0 && n <= 16);
        CHECK(lodTree(c, kind, trunk, level >= 3 ? 2 : 1, level <= 1, 7, 9, 16 + 7, 32 + 9, 0, nullptr, 0) == n);
        std::vector<Face> faces;
        for (int32_t i = 0; i < n; i++) addFaces(faces, box[i]);
        std::sort(faces.begin(), faces.end());
        uint64_t h = 0xcbf29ce484222325ULL;
        for (const Face& f : faces) {
            for (const int16_t v : f) {
                for (int s = 0; s < 16; s += 8) h = (h ^ ((static_cast<uint16_t>(v) >> s) & 0xFFU)) * 0x100000001b3ULL;
            }
        }
        char text[17];
        std::snprintf(text, sizeof text, "%016llx", static_cast<unsigned long long>(h));
        const bool same = static_cast<int>(faces.size()) == count && hash == text;
        if (!same) std::fprintf(stderr, "  tree kind %d trunk %d level %d: %zu faces, recorded %d\n", kind, trunk, level, faces.size(), count);
        CHECK(same);
        cases++;
    }
    CHECK(cases == 480);
}

sbw_gen_config standard(int64_t seed) {
    sbw_gen_config c;
    sbw_config_defaults(&c);
    c.seed = seed;
    c.flags |= SBW_FLAG_VEGETATION;
    c.standard_shape = SBW_STANDARD_SHAPE_V3;
    for (int i = 0; i < SBW_BLOCK_CAP; i++) c.block_ids[i] = static_cast<uint16_t>(i);
    return c;
}

void testColumns() {
    const sbw_gen_config config = standard(2);
    const cv_generator* g = sbw_cv_generator_create(&config);
    CHECK(g != nullptr && g->lod_surface != nullptr);
    int64_t trees = 0, mouths = 0, wet = 0, cut = 0;
    for (int level = 0; level <= 4; level++) {
        const int cell = 1 << level;
        static constexpr int64_t kFoot[5][2] = {{5, -11}, {0, -3}, {0, -2}, {0, -1}, {0, -1}}; /* woods, ravines */
        const int64_t x0 = int64_t{32} * cell * kFoot[level][0], z0 = int64_t{32} * cell * kFoot[level][1];
        for (const uint32_t flags : {0U, CV_LOD_SURFACE_CARVED | CV_LOD_SURFACE_TREES}) {
            if (level > 2 && flags != 0) continue; /* a carved 256-block footprint takes seconds */
            const bool carved = flags != 0;
            std::vector<cv_lod_column> col(34 * 34);
            std::vector<cv_lod_box> box(4);
            const int32_t n = g->lod_surface(g->user, x0, z0, 32, cell, flags, 7, col.data(), box.data(), 4);
            CHECK(n >= 0);
            if (n > 4) {
                box.resize(static_cast<size_t>(n));
                CHECK(g->lod_surface(g->user, x0, z0, 32, cell, flags, 7, col.data(), box.data(), n) == n);
            }
            std::vector<int32_t> h(34 * 34), w(34 * 34), t(34 * 34);
            std::vector<uint16_t> b(34 * 34);
            const int64_t at = cell == 1 ? -1 : -cell + cell / 2;
            CHECK(sbw_sample_columns(g, x0 + at, z0 + at, 34, cell, carved ? SBW_SAMPLE_CARVED : 0U, h.data(), w.data(), b.data(),
                                     cell == 1 ? t.data() : nullptr) == 0);
            std::vector<int32_t> ih(1024), iw(1024), floor(1024), mw(1024);
            std::vector<uint16_t> ib(1024);
            std::vector<uint8_t> share(1024);
            bool same = true;
            for (size_t x = 0; x < 34; x++) {
                for (size_t z = 0; z < 34; z++) {
                    const cv_lod_column& c = col[z * 34 + x];
                    const size_t i = x * 34 + z;
                    same = same && c.top == h[i] && c.water == (w[i] == SBW_NO_WATER ? CV_LOD_NONE : w[i]) && c.top_id == b[i];
                    cut += (c.flags & CV_LOD_COLUMN_CUT) != 0;
                    if (x == 0 || z == 0 || x == 33 || z == 33) {
                        same = same && c.mouth_floor == CV_LOD_NONE;
                        continue;
                    }
                    ih[(x - 1) * 32 + z - 1] = h[i];
                    iw[(x - 1) * 32 + z - 1] = w[i];
                    ib[(x - 1) * 32 + z - 1] = b[i];
                }
            }
            CHECK(same);
            const auto inner = [&](size_t i) -> const cv_lod_column& { return col[(i % 32 + 1) * 34 + i / 32 + 1]; };
            if (carved && cell > 1) {
                CHECK(sbw_sample_cell_openings_water(g, x0, z0, 32, cell, ih.data(), floor.data(), share.data(), mw.data()) == 0);
                for (size_t i = 0; i < 1024; i++) {
                    const cv_lod_column& c = inner(i);
                    const bool open = floor[i] != INT32_MIN;
                    same = same && (c.mouth_floor != CV_LOD_NONE) == open;
                    if (!open) continue;
                    same = same && c.mouth_floor == floor[i] && c.mouth_share == share[i]
                        && c.mouth_water == (mw[i] == SBW_NO_WATER ? CV_LOD_NONE : mw[i]);
                    mouths++;
                    wet += mw[i] != SBW_NO_WATER;
                }
                CHECK(same);
            } else {
                for (size_t i = 0; i < 1024; i++) same = same && inner(i).mouth_floor == CV_LOD_NONE;
                CHECK(same);
            }
            if (!carved) {
                CHECK(n == 0);
                continue;
            }
            /* Each tree in turn, as lodTree has it, standing on its cell. */
            int32_t boxes = 0;
            const auto expect = [&](int x, int z, int kind, int trunk) {
                cv_lod_box e[16];
                const int base = ih[static_cast<size_t>(x / cell) * 32 + static_cast<size_t>(z / cell)];
                const int32_t k = lodTree(static_cast<const Generator*>(g->user)->cfg, kind, trunk, 1, cell <= 2, x, z, x0 + x, z0 + z, base, e, 16);
                for (int32_t i = 0; i < k; i++) {
                    const auto& a = box[static_cast<size_t>(boxes + i)];
                    same = same && boxes + i < n && a.x0 == e[i].x0 && a.x1 == e[i].x1 && a.z0 == e[i].z0 && a.z1 == e[i].z1 && a.y0 == e[i].y0
                        && a.y1 == e[i].y1 && a.id == e[i].id && a.flags == e[i].flags;
                }
                boxes += k;
                trees++;
            };
            if (cell == 1) {
                for (size_t i = 0; i < 1024; i++) {
                    const int32_t v = t[(i / 32 + 1) * 34 + i % 32 + 1];
                    if (v != 0) expect(static_cast<int>(i / 32), static_cast<int>(i % 32), (v & 0xFF) - 1, v >> 8);
                }
            } else {
                std::vector<int32_t> spots(1 << 16);
                const int32_t k = sbw_probe_cell_trees(g, x0, z0, 32, cell, ih.data(), iw.data(), ib.data(), spots.data(), 1 << 16);
                CHECK(k >= 0);
                for (int32_t i = 0; i < k; i++) {
                    const int32_t s = spots[static_cast<size_t>(i)];
                    expect(s & 0xFF, (s >> 8) & 0xFF, (s >> 16) & 7, (s >> 19) & 0xFF);
                }
            }
            CHECK(same && boxes == n);
        }
    }
    std::printf("  %lld trees, %lld cave mouths (%lld flooded), %lld cut tops\n", static_cast<long long>(trees), static_cast<long long>(mouths),
                static_cast<long long>(wet), static_cast<long long>(cut));
    CHECK(trees > 100 && mouths > 0 && cut > 0);
    sbw_cv_generator_destroy(g);
}

struct Profile {
    int height;
    std::atomic<int32_t> distance{-2};
    std::atomic<int> calls{0};
    std::atomic<bool> refuse{false};
    static int32_t fill(void* user, int64_t, int64_t, sbw_column_profile* out) {
        auto& p = *static_cast<Profile*>(user);
        p.calls++;
        p.distance = sbw_lod_distance();
        if (p.refuse) return 0;
        for (int c = 0; c < 1024; c++) {
            out->height[c] = p.height;
            out->water[c] = SBW_NO_WATER;
            out->biome[c] = SBW_PLAINS;
            out->river_floor[c] = 0;
            out->river_roof[c] = 0;
            out->river_flow[c] = -1;
            out->carve[c] = 0;
        }
        return 1;
    }
};

void testProfiles() {
    Profile fine{80}, eight{90}, sixteen{100};
    const auto make = [](Profile& p) {
        sbw_gen_config c = standard(1);
        c.kind = SBW_KIND_PROFILE;
        c.column_fn = Profile::fill;
        c.column_user = &p;
        return sbw_cv_generator_create(&c);
    };
    const cv_generator *g = make(fine), *g8 = make(eight), *g16 = make(sixteen);
    CHECK(sbw_lod_coarse(g, 16, g16) == 0 && sbw_lod_coarse(g, 8, g8) == 0 && sbw_lod_coarse(g, 32, g8) == -1);
    std::vector<cv_lod_column> col(34 * 34);
    const auto ask = [&](int cell, int32_t distance) {
        return g->lod_surface(g->user, 1 << 14, 0, 32, cell, 0, distance, col.data(), nullptr, 0);
    };
    CHECK(sbw_lod_distance() == -1);
    CHECK(ask(4, 1234) == 0 && col[40].top == 80 && fine.distance == 1234 && eight.calls == 0 && sixteen.calls == 0);
    CHECK(ask(8, 77) == 0 && col[40].top == 90 && eight.distance == 77 && sixteen.calls == 0);
    CHECK(ask(16, 5000) == 0 && col[40].top == 100 && sixteen.distance == 5000);
    CHECK(sbw_lod_distance() == -1);
    /* Outside of the far terrain there is no distance. */
    int32_t h = 0;
    fine.distance = -2;
    CHECK(sbw_sample_columns(g, 1 << 20, 0, 1, 1, 0, &h, nullptr, nullptr, nullptr) == 0 && fine.distance == -1);
    /* No profile now: refused, and answered when it is there again. */
    fine.refuse = true;
    CHECK(g->lod_surface(g->user, 1 << 16, 0, 32, 1, 0, 0, col.data(), nullptr, 0) < 0);
    fine.refuse = false;
    CHECK(g->lod_surface(g->user, 1 << 16, 0, 32, 1, 0, 0, col.data(), nullptr, 0) == 0 && col[0].top == 80);
    CHECK(sbw_lod_coarse(g, 8, nullptr) == 0 && ask(8, 1) == 0 && col[40].top == 80);
    for (const cv_generator* x : {g, g8, g16}) sbw_cv_generator_destroy(x);
}

} // namespace

int main() {
    testTrees();
    testColumns();
    testProfiles();
    std::printf("lod_surface: %d checks, %d failures\n", g_checks, g_failures);
    return g_failures == 0 ? 0 : 1;
}
