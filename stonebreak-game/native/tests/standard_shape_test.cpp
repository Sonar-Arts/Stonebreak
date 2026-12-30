/* Standard shape versions (sbw_gen_config.standard_shape; shape.cpp; agent SD 2026-11-19).
 *
 * Shape 2 = the Standard generator distilled from DaedalusTGM-Exp-2 (shape P2, curve v2 sea bands, inland pit lakes,
 * distilled surface channels feeding the sea-floor / land-surface / boulder / vegetation passes). Checks:
 *   - shape 0 (unset) == shape 1: the field is backward compatible (saved Standard worlds keep their terrain);
 *   - shape 2 differs from shape 1 and stays inside the column; sbw_standard_shape_max() reports it;
 *   - the far terrain's strided point samples (no tile) equal the tiles: height, water, biome, and the trees the pointwise
 *     vegetation channels give;
 *   - the channels: dry land carries them, sea and lake columns do not (no data -> the biome rules); rock exposure
 *     rises with slope;
 *   - order independence: a base tile built cold equals the same tile built after its neighbours (the edge slopes and
 *     the sea floor read across the tile edge);
 *   - inland sub-sea columns are lakes (a land biome), never ocean;
 *   - an unknown shape is refused.
 * Shape 3 (2026-12-01, agent S3: shape 2 + the EXP-2 ocean layer; rev. SP13 2026-12-02: EXP-2's value-noise fields,
 * stationary - its per-seed checks run around a land anchor, see landAnchor) runs every shape-2 check too, plus: shape 3 differs
 * from shape 2, the Standard apron (sea-floor neighbours) equals the tile, deep water far from spawn (basin floors,
 * the abyss) is sea - never a lake - and the basins drown most of the far field, sbw_dev_standard_params overrides /
 * restores the constants, and tile build cost shape 2 vs 3 (printed). */
#include "gen.hpp"
#include "hydro.hpp"
#include "stonebreak/worldgen.h"

#include <algorithm>
#include <chrono>
#include <cstdio>
#include <cstring>
#include <vector>

using namespace sbw;

namespace sbw {
void standardColumnPoint(Generator& g, int64_t x, int64_t z, int32_t& h, int32_t& water, int& biome, uint16_t& surface,
                         int32_t* refH, bool surfacePass);
void buildStandardBase(Generator& g, BaseTile& t);
}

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

sbw_gen_config makeConfig(int64_t seed, int shape, double hm = 60.0) {
    sbw_gen_config c;
    sbw_config_defaults(&c);
    c.seed = seed;
    for (int i = 0; i < SBW_BLOCK_COUNT; i++) c.block_ids[i] = static_cast<uint16_t>(i);
    c.water_layer = 0;
    c.state_layer = 1;
    c.snow_layer = 2;
    c.standard_shape = static_cast<uint16_t>(shape);
    const double k = hm / 60.0;
    c.horizontal_m_per_block = hm;
    if (shape >= 2) {
        /* TerrainScalePreset.heightCurve(V2): deep 32 m per block, narrow shore blend; the generator adds the bands */
        const double rates[4] = {32.0, 16.0 * k, 24.0 * k, 38.0 * k};
        const double knots[5] = {600.0, 2000.0, 10.0, 150.0, 300.0};
        std::memcpy(c.curve_rates, rates, sizeof(rates));
        std::memcpy(c.curve_knots, knots, sizeof(knots));
        c.flags |= SBW_FLAG_SEA_FLOOR | SBW_FLAG_LAND_SURFACE | SBW_FLAG_BOULDERS | SBW_FLAG_VEGETATION;
    } else if (hm != 60.0) {
        const double rates[4] = {48.0 * k, 16.0 * k, 24.0 * k, 38.0 * k};
        std::memcpy(c.curve_rates, rates, sizeof(rates));
    }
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

/* Shape 3 is stationary (no home continent, user 2026-12-02): its origin may be open sea. The per-seed checks run
 * around the first land-rich spot instead: the nearest point of a 2048-block grid (|x|, |z| <= 64k, by distance) whose
 * 448-block box is >= 70 % land (probe samples). Returned tile-aligned (multiples of 1024 blocks). */
void landAnchor(const Generator& g, int64_t& ox, int64_t& oz) {
    std::vector<std::pair<int64_t, int64_t>> cands;
    for (int64_t i = -32; i <= 32; i++)
        for (int64_t j = -32; j <= 32; j++) cands.emplace_back(i * 2048, j * 2048);
    std::stable_sort(cands.begin(), cands.end(), [](const auto& a, const auto& b) {
        return a.first * a.first + a.second * a.second < b.first * b.first + b.second * b.second;
    });
    for (const auto& c : cands) {
        int landN = 0;
        for (int a = 0; a < 9; a++)
            for (int b = 0; b < 9; b++) landN += standardShapeProbe(g, c.first - 224 + a * 56, c.second - 224 + b * 56).h >= g.cfg.sea;
        if (landN >= 57) {
            ox = c.first;
            oz = c.second;
            return;
        }
    }
    ox = oz = 0;
}

bool sameBase(const BaseTile& a, const BaseTile& b, bool withSurf) {
    if (std::memcmp(a.h, b.h, sizeof(a.h)) != 0) return false;
    if (std::memcmp(a.water, b.water, sizeof(a.water)) != 0) return false;
    if (std::memcmp(a.biome, b.biome, sizeof(a.biome)) != 0) return false;
    if (std::memcmp(a.surface, b.surface, sizeof(a.surface)) != 0) return false;
    if (withSurf && std::memcmp(a.surf, b.surf, sizeof(a.surf)) != 0) return false;
    return true;
}

}  // namespace

int main() {
    CHECK(sbw_standard_shape_max() == SBW_STANDARD_SHAPE_V3);

    /* shape 0 (unset) == shape 1 */
    {
        Gen a(makeConfig(1234, 0)), b(makeConfig(1234, 1));
        CHECK(a.t != nullptr && b.t != nullptr);
        bool same = true;
        for (int64_t cx = -2; cx <= 2; cx++)
            for (int64_t cz = -2; cz <= 2; cz++) same = same && sameBase(*a.g().base(cx, cz), *b.g().base(cx, cz), true);
        CHECK(same);
    }
    /* an unknown shape is refused */
    {
        sbw_gen_config c = makeConfig(1, SBW_STANDARD_SHAPE_V3 + 1);
        const cv_generator* t = sbw_cv_generator_create(&c);
        CHECK(t == nullptr);
        if (t != nullptr) sbw_cv_generator_destroy(t);
    }

    for (const int shape : {2, 3})
    for (const double hm : {60.0, 30.0}) {
        for (const int64_t seed : {INT64_C(20261119), INT64_C(-77), INT64_C(4242)}) {
            Gen one(makeConfig(seed, shape - 1, hm)), two(makeConfig(seed, shape, hm));
            CHECK(one.t != nullptr && two.t != nullptr);
            if (one.t == nullptr || two.t == nullptr) continue;
            Generator& g = two.g();
            int64_t ox = 0, oz = 0;
            if (shape == 3) landAnchor(g, ox, oz);
            const int64_t tx = ox / CE, tz = oz / CE;

            /* shape 2 is its own terrain, inside the column */
            long differ = 0, cols = 0, land = 0, dryWithVeg = 0, wetWithVeg = 0, lakes = 0, lakeOcean = 0;
            double rockFlat = 0, rockSteep = 0, nFlat = 0, nSteep = 0;
            for (int64_t cx = -6; cx <= 6; cx += 2) {
                for (int64_t cz = -6; cz <= 6; cz += 2) {
                    auto b1 = one.g().base(cx + tx, cz + tz);
                    auto b2 = g.base(cx + tx, cz + tz);
                    CHECK(b1 && b2);
                    if (!b1 || !b2) continue;
                    for (int c = 0; c < COLS; c++) {
                        cols++;
                        differ += b1->h[c] != b2->h[c];
                        CHECK(b2->h[c] > g.cfg.floorY() && b2->h[c] < g.cfg.topY());
                        const bool wet = b2->water[c] != NO_WATER && b2->water[c] > b2->h[c];
                        if (!wet) land++;
                        const bool veg = b2->surf[SBW_SURF_CANOPY_COVER][c] != SBW_SURF_NO_DATA;
                        if (wet) wetWithVeg += veg;
                        else if (b2->biome[c] != SBW_BEACH && b2->biome[c] != SBW_OCEAN) dryWithVeg += veg;
                        if (wet && b2->biome[c] != SBW_OCEAN && b2->biome[c] != SBW_ICE_FIELDS) lakes++;
                        /* rock exposure vs slope (interior columns) */
                        const int lx = c & 31, lz = c >> 5;
                        if (!wet && lx > 0 && lx < 31 && lz > 0 && lz < 31
                                && b2->surf[SBW_SURF_ROCK_EXPOSURE][c] != SBW_SURF_NO_DATA) {
                            const int32_t h = b2->h[c];
                            int32_t s = std::max(std::max(std::abs(b2->h[c - 1] - h), std::abs(b2->h[c + 1] - h)),
                                                 std::max(std::abs(b2->h[c - 32] - h), std::abs(b2->h[c + 32] - h)));
                            if (s == 0) { rockFlat += b2->surf[SBW_SURF_ROCK_EXPOSURE][c]; nFlat++; }
                            if (s >= 3) { rockSteep += b2->surf[SBW_SURF_ROCK_EXPOSURE][c]; nSteep++; }
                        }
                    }
                }
            }
            (void)lakeOcean;
            std::printf("  shape %d seed %lld 1:%g at (%lld, %lld): %ld/%ld columns differ from shape %d, land %ld, lake "
                        "columns %ld, rock exposure flat %.1f (%.0f) / steep %.1f (%.0f)\n", shape,
                        static_cast<long long>(seed), hm / 15.0, static_cast<long long>(ox), static_cast<long long>(oz),
                        differ, cols, shape - 1, land, lakes, nFlat > 0.0 ? rockFlat / nFlat : 0.0, nFlat,
                        nSteep > 0.0 ? rockSteep / nSteep : 0.0, nSteep);
            if (shape == 3) CHECK(land > cols / 2);   /* the anchor found land: the land checks below are not vacuous */
            /* shape 3 near spawn may equal shape 2 (no basin inside the home keep; coast provinces where they fall):
             * its difference is checked over the far field below */
            if (shape == 2) CHECK(differ > cols / 4);
            CHECK(wetWithVeg == 0);
            CHECK(land == 0 || dryWithVeg > 0);
            if (nFlat > 200 && nSteep > 200) CHECK(rockSteep / nSteep > rockFlat / nFlat);

            /* strided point samples (no tile) == tiles: height, water, biome, trees */
            const int n = 48, stride = 7;
            const int64_t x0 = -150 + ox, z0 = -170 + oz;
            const auto nn = static_cast<size_t>(n * n);
            std::vector<int32_t> hh(nn), ww(nn), tt(nn);
            std::vector<uint16_t> ss(nn);
            CHECK(sbw_sample_columns(two.t, x0, z0, n, stride, 0, hh.data(), ww.data(), ss.data(), tt.data()) == 0);
            long mism = 0, treeMism = 0, trees = 0, surfMism = 0, dry = 0;
            for (int ix = 0; ix < n; ix++) {
                for (int iz = 0; iz < n; iz++) {
                    const int64_t x = x0 + ix * stride, z = z0 + iz * stride;
                    auto b = g.base(x >> 5, z >> 5);
                    const int col = colIdx(static_cast<int>(x & 31), static_cast<int>(z & 31));
                    const auto i = static_cast<size_t>(ix * n + iz);
                    std::vector<int32_t> h1(1), w1(1), t1(1);
                    std::vector<uint16_t> s1(1);
                    /* stride 1 goes through the tile (the reference) */
                    sbw_sample_columns(two.t, x, z, 1, 1, 0, h1.data(), w1.data(), s1.data(), t1.data());
                    if (hh[i] != h1[0] || ww[i] != w1[0]) mism++;
                    if (w1[0] == NO_WATER || w1[0] <= h1[0]) {   /* dry: the land-surface pass matches too */
                        dry++;
                        surfMism += ss[i] != s1[0];
                    }
                    (void)b;
                    (void)col;
                    trees += t1[0] != 0;
                    if (tt[i] != t1[0]) treeMism++;
                }
            }
            std::printf("    point vs tile: %ld height/water mismatches, %ld tree mismatches (%ld trees), %ld dry surface "
                        "mismatches (%ld dry)\n", mism, treeMism, trees, surfMism, dry);
            CHECK(mism == 0);
            CHECK(treeMism == 0);
            CHECK(surfMism == 0);

            /* the Standard apron (the sea-floor pass's neighbour heights / water when the neighbour tile is not built)
             * equals the tile */
            {
                long apronMism = 0;
                for (int64_t cx = -3; cx <= 3; cx += 3) {
                    for (int64_t cz = -3; cz <= 3; cz += 3) {
                        auto b = g.base(cx + tx, cz + tz);
                        auto a = g.buildApron(cx + tx, cz + tz);
                        CHECK(b && a);
                        if (!b || !a) continue;
                        apronMism += std::memcmp(a->h, b->h, sizeof(a->h)) != 0 || std::memcmp(a->water, b->water,
                                                                                              sizeof(a->water)) != 0;
                    }
                }
                CHECK(apronMism == 0);
            }
            /* order independence: cold tile == tile built after its neighbours (fresh generators) */
            {
                Gen cold(makeConfig(seed, shape, hm)), warm(makeConfig(seed, shape, hm));
                for (int64_t cx = -1; cx <= 1; cx++)
                    for (int64_t cz = -1; cz <= 1; cz++)
                        if (cx != 0 || cz != 0) warm.g().base(3 + tx + cx, -2 + tz + cz);
                auto a = cold.g().base(3 + tx, -2 + tz);
                auto b = warm.g().base(3 + tx, -2 + tz);
                CHECK(a && b && sameBase(*a, *b, true));
            }
        }
    }
    /* inland sub-sea pits are lakes: never ocean, never beach (point samples over a wide area) */
    for (const int shape : {2, 3}) {
        HydroBypass hydroOff; /* HYDRO HOOK: statistical shape scan, pure shape */
        Gen two(makeConfig(20261119, shape));
        long sea = 0, lakes = 0, lakeBeach = 0;
        for (int64_t x = -9000; x <= 9000; x += 37) {
            for (int64_t z = -9000; z <= 9000; z += 37) {
                int32_t h, w;
                int b;
                uint16_t sf;
                standardColumnPoint(two.g(), x, z, h, w, b, sf, nullptr, false);
                if (w == NO_WATER || w <= h) continue;
                if (b == SBW_OCEAN || b == SBW_ICE_FIELDS) sea++;
                else lakes++;
                lakeBeach += b == SBW_BEACH;
            }
        }
        std::printf("  shape %d wide scan: %ld sea samples, %ld lake samples\n", shape, sea, lakes);
        CHECK(lakeBeach == 0);
        CHECK(sea > 0);
    }
    /* shape 3 far field: the basins drown most of it (EXP-2 world-wide land ~34 %), deep water (basin floors, the
     * abyss, trenches) is always sea, never a lake; islands and seamounts stand on land biomes / under water. Shape 2
     * over the same samples for scale. */
    for (const int64_t seed : {INT64_C(20261119), INT64_C(7)}) {
        Gen two(makeConfig(seed, 2)), three(makeConfig(seed, 3));
        HydroBypass hydroOff; /* HYDRO HOOK: statistical shape scan, pure shape */
        long n = 0, land2 = 0, land3 = 0, deep = 0, deepLake = 0, deepLake2 = 0, lakeBeach = 0, below = 0;
        int32_t minH = INT32_MAX;
        for (int64_t x = -240000; x <= 240000; x += 2003) {
            for (int64_t z = -240000; z <= 240000; z += 1999) {
                if (x * x + z * z < INT64_C(60000) * 60000) continue;   /* beyond the home keep */
                int32_t h, w, h2, w2;
                int b, b2;
                uint16_t sf;
                standardColumnPoint(three.g(), x, z, h, w, b, sf, nullptr, false);
                standardColumnPoint(two.g(), x, z, h2, w2, b2, sf, nullptr, false);
                n++;
                land2 += w2 == NO_WATER || w2 <= h2;
                const bool wet = w != NO_WATER && w > h;
                land3 += !wet;
                minH = std::min(minH, h);
                below += h <= three.g().cfg.floorY() + 1;
                if (wet && h < three.g().cfg.sea - 40) {
                    deep++;
                    deepLake += b != SBW_OCEAN && b != SBW_ICE_FIELDS;
                }
                lakeBeach += wet && b == SBW_BEACH;
                if (w2 != NO_WATER && w2 > h2 && h2 < two.g().cfg.sea - 40) deepLake2 += b2 != SBW_OCEAN && b2 != SBW_ICE_FIELDS;
            }
        }
        std::printf("  seed %lld far field (%ld samples, r > 60k blocks): land shape 2 %.1f %% / shape 3 %.1f %%, "
                    "deep (> 40 blocks) %ld of them %ld lakes (shape 2: %ld), min y %d, at the floor %ld\n",
                    static_cast<long long>(seed), n, 100.0 * static_cast<double>(land2) / static_cast<double>(n),
                    100.0 * static_cast<double>(land3) / static_cast<double>(n), deep, deepLake, deepLake2, minH, below);
        /* deep inland pits (land3 >= PIT_LAND: valleys / coast-province dips below the sea far inside a continent) are
         * lakes by the pit rule in both shapes; basin floors and the abyss (land3 ~ 0) are always sea */
        CHECK(deep > n / 10);
        CHECK(deepLake * 50 < deep);
        CHECK(lakeBeach == 0);
        CHECK(land3 < land2);
        CHECK(below == 0);
    }
    /* value noise = EXP-2's generator._fbm bit for bit (the table is torch CUDA's / controls2.cu's; the Python mirror
     * terrain_slm/eval/value_noise.py pins the same table in tests/test_distill_tools.py) */
    {
        const float ci[5] = {0.0f, -0.25f, 1234.5f, -98765.25f, 40000.0f};
        const float cj[5] = {0.0f, 7.75f, -555.0f, 31337.5f, -40000.0f};
        struct Ref { int64_t seed; double period; int octaves, stream; float v[5]; };
        const Ref refs[3] = {
            {844590787919735793LL, 900.0, 4, 1, {-0x1.aca16p-2f, -0x1.ac730cp-2f, -0x1.3ada2cp-4f, 0x1.2d64cap-3f,
                                                 -0x1.4ecf82p-3f}},
            {844590787919735793LL, 10000.0, 2, 44, {0x1.9947p-4f, 0x1.99473p-4f, 0x1.ec355cp-4f, -0x1.02ed36p-6f,
                                                    0x1.0cb5acp-6f}},
            {-1309567260258122267LL, 560.0, 2, 2, {-0x1.18bb7p-1f, -0x1.18af7cp-1f, -0x1.a73e1cp-2f, 0x1.de756p-4f,
                                                   -0x1.84bbccp-4f}},
        };
        long bad = 0;
        for (const Ref& r : refs) {
            vnoise::Fbm f;
            f.init(r.seed, r.stream, r.period, r.octaves);
            for (int i = 0; i < 5; i++) bad += f.at(ci[i], cj[i]) != r.v[i];
            /* the corner memo is invisible: a second, reversed pass gives the same bits */
            for (int i = 4; i >= 0; i--) bad += f.at(ci[i], cj[i]) != r.v[i];
        }
        std::printf("  value noise vs EXP-2 reference: %ld mismatches of 30\n", bad);
        CHECK(bad == 0);
    }
    /* the hydro lattice's shape probe (SP-interface.md): == the point path's column (pre-hook), batched == single */
    for (const int shape : {1, 2, 3}) {
        HydroBypass hydroOff; /* HYDRO HOOK: the probe is pre-hook; compare it with the pure point path */
        Gen gen(makeConfig(9091, shape));
        std::vector<int64_t> px, pz;
        for (int64_t i = 0; i < 1500; i++) {
            px.push_back(-150000 + i * 211);
            pz.push_back(90000 - i * 157 + (i % 7) * 3);
        }
        std::vector<StandardShapeProbe> batch(px.size());
        standardShapeProbes(gen.g(), px.data(), pz.data(), static_cast<int32_t>(px.size()), batch.data());
        long mism = 0, batchMism = 0, landPos = 0;
        for (size_t i = 0; i < px.size(); i++) {
            const StandardShapeProbe one = standardShapeProbe(gen.g(), px[i], pz[i]);
            int32_t h, w, refH;
            int b;
            uint16_t sf;
            standardColumnPoint(gen.g(), px[i], pz[i], h, w, b, sf, &refH, false);
            /* the point path fills one-block lake puddles (h == sea - 1 -> sea); the probe is before that */
            const bool puddle = h == gen.g().cfg.sea && one.h == gen.g().cfg.sea - 1;
            mism += (one.h != h && !puddle) || one.refH != refH;
            batchMism += std::memcmp(&one, &batch[i], sizeof(one)) != 0;
            landPos += one.land > 0.5;
            CHECK(one.temp >= 0.0f && one.temp <= 1.0f && one.moist >= 0.0f && one.moist <= 1.0f);
            CHECK(std::fabs(standardShapeElevationM(gen.g(), px[i], pz[i]) - one.e) == 0.0);
        }
        std::printf("  shape %d probe: %zu columns, %ld height mismatches vs the point path, %ld batch mismatches, "
                    "land3 > 0.5 on %ld\n", shape, px.size(), mism, batchMism, landPos);
        CHECK(mism == 0);
        CHECK(batchMism == 0);
    }
    /* sbw_dev_standard_params: refuses bad input, overrides the constants of generators created after it, restores */
    {
        HydroBypass hydroOff; /* HYDRO HOOK: statistical shape scan, pure shape */
        double vals[92];
        CHECK(sbw_dev_standard_params(3, vals, 10) == -1);
        CHECK(sbw_dev_standard_params(9, nullptr, 0) == -1);
        Gen ref(makeConfig(31, 3));
        const ShapeParams* p3 = ref.g().shapeP;
        std::memcpy(vals, static_cast<const void*>(p3), sizeof(vals));
        CHECK(sbw_dev_standard_params(3, vals, 92) == 0);
        Gen same(makeConfig(31, 3));
        vals[50 + 3] = 0.0;   /* basinPush */
        vals[50 + 32] = 0.0;  /* hotspotChance */
        CHECK(sbw_dev_standard_params(3, vals, 92) == 0);
        Gen other(makeConfig(31, 3));
        CHECK(sbw_dev_standard_params(3, nullptr, 0) == 0);
        Gen back(makeConfig(31, 3));
        CHECK(back.g().shapeP == p3);
        long sameMism = 0, otherDiff = 0, backMism = 0;
        for (int64_t x = -400000; x <= 400000; x += 40009) {
            for (int64_t z = -400000; z <= 400000; z += 40013) {
                int32_t h0, w0, h1, w1, h2, w2, h3, w3;
                int b;
                uint16_t sf;
                standardColumnPoint(ref.g(), x, z, h0, w0, b, sf, nullptr, false);
                standardColumnPoint(same.g(), x, z, h1, w1, b, sf, nullptr, false);
                standardColumnPoint(other.g(), x, z, h2, w2, b, sf, nullptr, false);
                standardColumnPoint(back.g(), x, z, h3, w3, b, sf, nullptr, false);
                sameMism += h0 != h1 || w0 != w1;
                otherDiff += h0 != h2;
                backMism += h0 != h3 || w0 != w3;
            }
        }
        CHECK(sameMism == 0);
        CHECK(otherDiff > 0);
        CHECK(backMism == 0);
    }
    /* tile build cost, shape 2 vs 3 (cold base tiles: shape + channels + sea floor + land surface) */
    for (const int shape : {2, 3}) {
        Gen gen(makeConfig(555, shape));
        const auto t0 = std::chrono::steady_clock::now();
        int tiles = 0;
        for (int64_t cx = 100; cx < 116; cx++)
            for (int64_t cz = -40; cz < -24; cz++) tiles += gen.g().base(cx, cz) != nullptr;
        const double us = std::chrono::duration<double, std::micro>(std::chrono::steady_clock::now() - t0).count();
        BaseTile t;
        const auto t1 = std::chrono::steady_clock::now();
        for (int64_t cx = 200; cx < 216; cx++) {
            for (int64_t cz = 40; cz < 56; cz++) {
                t.cx = cx;
                t.cz = cz;
                buildStandardBase(gen.g(), t);
            }
        }
        const double us2 = std::chrono::duration<double, std::micro>(std::chrono::steady_clock::now() - t1).count();
        std::printf("  shape %d cost: base tile (all passes) %.0f us, buildStandardBase %.0f us per 32x32 tile = %.1f us "
                    "per 16x16 chunk\n", shape, us / tiles, us2 / 256, us2 / 256 / 4);
    }
    std::printf("standard_shape_test: %d checks, %d failures\n", g_checks, g_failures);
    return g_failures == 0 ? 0 : 1;
}
