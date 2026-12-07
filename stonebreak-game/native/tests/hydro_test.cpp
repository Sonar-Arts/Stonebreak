/* Standard shape 3 hydrology (hydro.cpp, agent SP2 2026-12-02): the region lattice of rivers and lakes.
 *
 *   - shapes 1-2 have no lattice (the hooks are no-ops; their golden digests pin the bytes);
 *   - rivers run monotonically downhill on the lattice everywhere, ACROSS REGION BORDERS too (owner values), and each
 *     region's halo equals the owning region's cells (the margin certificate);
 *   - along every river curve the block columns stay wet and their water surface never rises downstream (block level);
 *   - tiles == Standard aprons == FastLOD point samples (heights, water, biome, surface) over river-rich tiles and
 *     region borders; far-zoom previews (sea-only lattice) == tiles under the sea, sea and lake;
 *   - a region built cold == the same region built after its neighbours; regions / tiles built from many threads in
 *     shuffled orders == single-threaded ones (byte for byte);
 *   - river columns: water above the bed, flow octant set, land biome kept; no water walls at the banks (every dry
 *     neighbour of a river column stands at least as high as its water); lakes stay lakes / become ocean only where the
 *     cell grew from the sea; rivers end in the sea or a lake;
 *   - cost: region build, tile and point-sample overhead (printed). */
#include "gen.hpp"
#include "hydro.hpp"
#include "stonebreak/worldgen.h"

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstdio>
#include <cstring>
#include <random>
#include <thread>
#include <vector>

using namespace sbw;

namespace sbw {
void standardColumnPoint(Generator& g, int64_t x, int64_t z, int32_t& h, int32_t& water, int& biome, uint16_t& surface,
                         int32_t* refH, bool surfacePass);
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
    const double rates[4] = {32.0, 16.0 * k, 24.0 * k, 38.0 * k};
    const double knots[5] = {600.0, 2000.0, 10.0, 150.0, 300.0};
    std::memcpy(c.curve_rates, rates, sizeof(rates));
    std::memcpy(c.curve_knots, knots, sizeof(knots));
    c.flags |= SBW_FLAG_SEA_FLOOR | SBW_FLAG_LAND_SURFACE | SBW_FLAG_BOULDERS | SBW_FLAG_VEGETATION;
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

bool sameRegion(const HydroRegion& a, const HydroRegion& b) {
    return a.side == b.side && a.c0i == b.c0i && a.c0j == b.c0j && a.flags == b.flags && a.dirs == b.dirs
           && a.water == b.water && a.halfWidth == b.halfWidth && a.depth == b.depth && a.lakeDist == b.lakeDist
           && a.riverNear == b.riverNear && a.accLog == b.accLog && a.nodeH == b.nodeH;
}

bool sameBase(const BaseTile& a, const BaseTile& b) {
    return std::memcmp(a.h, b.h, sizeof(a.h)) == 0 && std::memcmp(a.water, b.water, sizeof(a.water)) == 0
           && std::memcmp(a.biome, b.biome, sizeof(a.biome)) == 0
           && std::memcmp(a.surface, b.surface, sizeof(a.surface)) == 0 && a.rivers == b.rivers
           && std::memcmp(a.riverFlow, b.riverFlow, sizeof(a.riverFlow)) == 0
           && std::memcmp(a.surf, b.surf, sizeof(a.surf)) == 0;
}

constexpr int OCT_DX[8] = {1, 1, 0, -1, -1, -1, 0, 1};
constexpr int OCT_DZ[8] = {0, 1, 1, 1, 0, -1, -1, -1};

/* owner-region value lookup over a set of generators' regions */
struct Owner {
    Generator& g;
    const HydroRegion* get(int64_t ci, int64_t cj) {
        auto r = hydroRegion(g, hydroRegionOf(ci), hydroRegionOf(cj));
        keep.push_back(r);
        return r.get();
    }
    std::vector<std::shared_ptr<const HydroRegion>> keep;
};

long riverCells(const HydroRegion& r) {
    long n = 0;
    for (auto f : r.flags) n += (f & HF_RIVER) != 0;
    return n;
}

}  // namespace

int main() {
    /* Progress lines must reach the log if a check aborts. Unbuffered, not line-buffered: the Microsoft C runtime
     * rejects _IOLBF with size 0 (it wants 2 <= size) through its invalid-parameter handler, which ends the process
     * with 0xC0000409 before the first check runs. _IONBF ignores the size on every runtime. */
    std::setvbuf(stdout, nullptr, _IONBF, 0);
    /* shapes 1-2: no lattice */
    for (const int shape : {1, 2}) {
        Gen gen(makeConfig(77, shape));
        CHECK(hydroRegion(gen.g(), 0, 0) == nullptr);
    }

    const int64_t seed = 844590787919735793LL;
    Gen gen(makeConfig(seed, 3));
    Generator& g = gen.g();
    const int64_t C = hydroCellBlocks(g);
    CHECK(C == 16);

    /* pick the river-richest regions of a 5 x 5 block (and one neighbour pair across a border) */
    struct Cand { int64_t ri, rj; long rivers; };
    std::vector<Cand> cands;
    double buildMs = 0, probeMs = 0;
    size_t bytes = 0;
    long boundary = 0;
    for (int64_t ri = -2; ri <= 2; ri++) {
        for (int64_t rj = -2; rj <= 2; rj++) {
            auto r = hydroRegion(g, ri, rj);
            CHECK(r != nullptr);
            if (!r) continue;
            cands.push_back({ri, rj, riverCells(*r)});
            buildMs += r->buildMs;
            probeMs += r->probeMs;
            bytes = std::max(bytes, r->bytes());
            boundary += static_cast<long>(r->boundaryCells);  /* a small count; long is 32 bits on Windows */
        }
    }
    std::sort(cands.begin(), cands.end(), [](const Cand& a, const Cand& b) { return a.rivers > b.rivers; });
    std::printf("  25 regions: build %.0f ms each (probe %.0f ms), %zu bytes, %ld uncertified (window-edge) cells; "
                "river cells best %ld, median %ld\n", buildMs / 25.0, probeMs / 25.0, bytes, boundary,
                cands.front().rivers, cands[12].rivers);
    CHECK(cands.front().rivers > 1000);
    CHECK(boundary == 0);

    /* lattice monotone + halo == owner, over all 25 regions (owner values across every border) */
    {
        Owner own{g, {}};
        long edges = 0, cross = 0, rises = 0, haloCells = 0, haloMism = 0, toSea = 0, toLake = 0, sinks = 0;
        for (const Cand& cd : cands) {
            auto R = hydroRegion(g, cd.ri, cd.rj);
            const int64_t o0i = cd.ri * 512 - 256, o0j = cd.rj * 512 - 256;
            for (int64_t cj = R->c0j; cj < R->c0j + R->side; cj++) {
                for (int64_t ci = R->c0i; ci < R->c0i + R->side; ci++) {
                    const auto k = static_cast<size_t>(R->index(ci, cj));
                    const bool owned = ci >= o0i && ci < o0i + 512 && cj >= o0j && cj < o0j + 512;
                    if (!owned) {
                        const int64_t ori = hydroRegionOf(ci), orj = hydroRegionOf(cj);
                        if (std::max(std::abs(ori), std::abs(orj)) > 2) continue;
                        const HydroRegion* O = own.get(ci, cj);
                        const auto ok = static_cast<size_t>(O->index(ci, cj));
                        haloCells++;
                        haloMism += O->flags[ok] != R->flags[k] || O->dirs[ok] != R->dirs[k] || O->water[ok] != R->water[k]
                                    || O->halfWidth[ok] != R->halfWidth[k] || O->depth[ok] != R->depth[k]
                                    || O->lakeDist[ok] != R->lakeDist[k];
                        continue;
                    }
                    if (!(R->flags[k] & HF_RIVER)) continue;
                    const int ro = R->dirs[k] & 15;
                    CHECK(ro < 8);
                    if (ro >= 8) continue;
                    const int64_t ri2 = ci + OCT_DX[ro], rj2 = cj + OCT_DZ[ro];
                    const HydroRegion* O = own.get(ri2, rj2);
                    const auto rk = static_cast<size_t>(O->index(ri2, rj2));
                    edges++;
                    cross += O != R.get();
                    if (O->flags[rk] & HF_RIVER) rises += O->water[rk] > R->water[k];
                    else if (O->flags[rk] & HF_SUB) {
                        toSea += (O->flags[rk] & HF_OCEAN) != 0;
                        toLake += (O->flags[rk] & HF_LAKE) != 0;
                    } else sinks++;
                }
            }
        }
        std::printf("  lattice: %ld river edges (%ld across region borders), %ld rise, mouths sea %ld / lake %ld, %ld "
                    "into dry cells; halo cells %ld, %ld differ from their owner\n", edges, cross, rises, toSea, toLake,
                    sinks, haloCells, haloMism);
        CHECK(edges > 0 && cross > 0);
        CHECK(rises == 0);
        CHECK(sinks == 0);
        CHECK(haloMism == 0);
    }

    /* block level along the curves of the best region: every column on a curve is wet; walking downstream the river
     * columns' water surface never rises. Where a curve crosses a column-scale sub-sea pocket (a lake / sea column the
     * 16-block lattice does not see) the river meets standing water at sea level: counted, not a rise. */
    const Cand best = cands.front();
    {
        auto R = hydroRegion(g, best.ri, best.rj);
        long samples = 0, dry = 0, rise = 0, curves = 0, standing = 0, confluenceSteps = 0;
        for (int64_t cj = best.rj * 512 - 256; cj < best.rj * 512 + 256; cj += 1) {
            for (int64_t ci = best.ri * 512 - 256; ci < best.ri * 512 + 256; ci += 1) {
                if (!(R->flags[static_cast<size_t>(R->index(ci, cj))] & HF_RIVER)) continue;
                if (((ci * 7 + cj * 13) & 3) != 0) continue;   /* every 4th river cell */
                double px[9], pz[9], w0, w1;
                if (!hydroCurve(g, ci, cj, px, pz, w0, w1)) continue;
                curves++;
                CHECK(w0 >= w1);
                int32_t prevW = INT32_MAX;
                for (int s = 0; s < 8; s++) {
                    for (int u = 0; u < 8; u++) {
                        const double x = px[s] + (px[s + 1] - px[s]) * u / 8.0, z = pz[s] + (pz[s + 1] - pz[s]) * u / 8.0;
                        const auto bx = static_cast<int64_t>(std::floor(x)), bz = static_cast<int64_t>(std::floor(z));
                        auto b = g.base(bx >> 5, bz >> 5);
                        const int col = colIdx(static_cast<int>(bx & 31), static_cast<int>(bz & 31));
                        samples++;
                        const bool wet = b->water[col] != NO_WATER && b->water[col] > b->h[col];
                        if (!wet) {
                            dry++;
                            continue;
                        }
                        if (!(b->rivers && b->riverFlow[col] >= 0)) {   /* standing water (sea level) */
                            standing++;
                            continue;
                        }
                        if (b->water[col] > prevW) {
                            /* a confluence zone: a cell within 2 of the column's cell receives >= 2 river cells */
                            const int64_t qi = floorDiv64(bx, C), qj = floorDiv64(bz, C);
                            bool confluence = false;
                            for (int64_t a = qi - 2; a <= qi + 2 && !confluence; a++) {
                                for (int64_t bb = qj - 2; bb <= qj + 2 && !confluence; bb++) {
                                    int donors = 0;
                                    for (int o = 0; o < 8; o++) {
                                        const int64_t na = a + OCT_DX[o], nb = bb + OCT_DZ[o];
                                        const auto nk = static_cast<size_t>(R->index(na, nb));
                                        if ((R->flags[nk] & HF_RIVER) && (R->dirs[nk] & 15) == ((o + 4) & 7)) donors++;
                                    }
                                    confluence = donors >= 2;
                                }
                            }
                            if (confluence) confluenceSteps++;
                            else rise++;
                        }
                        prevW = std::min(prevW, b->water[col]);
                    }
                }
            }
        }
        std::printf("  block level: %ld curves, %ld columns on them, %ld dry, %ld in standing water, %ld river water rises "
                    "downstream (+ %ld one-block steps where two channels overlap at a confluence)\n", curves, samples, dry,
                    standing, rise, confluenceSteps);
        CHECK(confluenceSteps * 10000 <= samples);
        CHECK(curves > 50);
        CHECK(dry == 0);
        CHECK(rise == 0);
    }

    /* tiles == aprons == point samples, river columns sane, no water walls: tiles across the best region and a border */
    {
        long tiles = 0, cols = 0, rivers = 0, mism = 0, apronMism = 0, walls = 0, riverBad = 0, wetDry = 0;
        long previews = 0, previewMism = 0, previewFarMism = 0;
        const int64_t bx0 = best.ri * 8192, bz0 = best.rj * 8192;
        std::vector<std::pair<int64_t, int64_t>> list;
        for (int64_t k = 0; k < 24; k++) list.push_back({(bx0 >> 5) - 12 + k * 11 % 24, (bz0 >> 5) - 12 + k * 5 % 24});
        const int64_t edge = best.ri * 8192 - 4096;   /* the region's west border */
        for (int64_t k = -2; k < 2; k++) list.push_back({(edge >> 5) + k, (bz0 >> 5) + k * 3});
        for (const auto& [cx, cz] : list) {
            auto b = g.base(cx, cz);
            auto a = g.buildApron(cx, cz);
            CHECK(b && a);
            if (!b || !a) continue;
            tiles++;
            apronMism += std::memcmp(a->h, b->h, sizeof(a->h)) != 0 || std::memcmp(a->water, b->water, sizeof(a->water)) != 0;
            for (int c = 0; c < COLS; c++) {
                const int64_t x = cx * 32 + (c & 31), z = cz * 32 + (c >> 5);
                int32_t h, w;
                int bio;
                uint16_t sf;
                standardColumnPoint(g, x, z, h, w, bio, sf, nullptr, false);
                cols++;
                /* the surface: the tile's later passes (sea floor, land surface) re-pick some; sbw_sample_columns' surface
                 * pass is compared by worldgen_standard_shape */
                mism += h != b->h[c] || w != b->water[c] || bio != b->biome[c];
                const bool river = b->rivers && b->riverFlow[c] >= 0;
                if (c % 7 == 0 || river) {
                    /* sbw_preview_column (terrain mapper): the world's column with the lattice, the shape alone without */
                    StandardPreviewColumn pv;
                    {
                        HydroTileScope lattice;
                        pv = standardPreviewColumn(g, x, z);
                    }
                    previewMism += pv.h != b->h[c] || pv.water != b->water[c] || pv.biome != b->biome[c]
                                   || pv.flow != (b->rivers ? b->riverFlow[c] : -1);
                    StandardPreviewColumn far;
                    int32_t fh, fw;
                    int fb;
                    uint16_t fs;
                    {
                        HydroBypass pointwise;
                        far = standardPreviewColumn(g, x, z);
                        standardColumnPoint(g, x, z, fh, fw, fb, fs, nullptr, false);
                    }
                    const StandardShapeProbe pr = standardShapeProbe(g, x, z);
                    previewFarMism += far.h != fh || far.water != fw || far.biome != fb || far.flow != -1
                                      || far.fields[SBW_PREVIEW_ELEVATION] != static_cast<float>(pr.e)
                                      || far.fields[SBW_PREVIEW_LAND] != static_cast<float>(pr.land)
                                      || far.fields[SBW_PREVIEW_TEMPERATURE] != pr.temp
                                      || far.fields[SBW_PREVIEW_MOISTURE] != pr.moist
                                      || std::memcmp(far.fields, pv.fields, sizeof(far.fields)) != 0;
                    previews++;
                }
                rivers += river;
                if (river) {
                    riverBad += !(b->water[c] != NO_WATER && b->water[c] > b->h[c]) || b->biome[c] == SBW_OCEAN;
                    /* banks: a dry neighbour (same tile) never stands below the river's water */
                    const int lx = c & 31, lz = c >> 5;
                    const int nb[4][2] = {{-1, 0}, {1, 0}, {0, -1}, {0, 1}};
                    for (const auto& d : nb) {
                        const int ax = lx + d[0], az = lz + d[1];
                        if (ax < 0 || az < 0 || ax > 31 || az > 31) continue;
                        const int n = colIdx(ax, az);
                        const bool nwet = b->water[n] != NO_WATER && b->water[n] > b->h[n];
                        if (!nwet && b->h[n] < b->water[c]) walls++;
                    }
                }
                if (b->water[c] != NO_WATER && b->water[c] > b->h[c] && b->water[c] > g.cfg.sea && !river) wetDry++;
            }
        }
        std::printf("  %ld tiles (%ld columns, %ld river): point vs tile %ld mismatches, apron %ld, river columns bad %ld, "
                    "water walls %ld, above-sea standing water off the rivers %ld\n", tiles, cols, rivers, mism, apronMism,
                    riverBad, walls, wetDry);
        std::printf("  preview columns: %ld, vs tile %ld mismatches, pointwise vs shape %ld\n", previews, previewMism,
                    previewFarMism);
        CHECK(previews > 1000);
        CHECK(previewMism == 0);
        CHECK(previewFarMism == 0);
        CHECK(rivers > 0);
        CHECK(mism == 0);
        CHECK(apronMism == 0);
        CHECK(riverBad == 0);
        CHECK(walls == 0);
        CHECK(wetDry == 0);
    }

    /* far zoom (sbw_preview_column hydro = 0: the sea-only lattice) == the world's tiles under the sea, sea and lake
     * alike: the mapper never shows a lake as sea (or the reverse) until zoomed in. Tiles over the best region's
     * sub-sea cells, both kinds. */
    {
        auto R = hydroRegion(g, best.ri, best.rj);
        CHECK(R != nullptr);
        std::vector<std::pair<int64_t, int64_t>> seaTiles, lakeTiles;
        for (int64_t cj = best.rj * 512 - 256; R && cj < best.rj * 512 + 256; cj += 3) {
            for (int64_t ci = best.ri * 512 - 256; ci < best.ri * 512 + 256; ci += 3) {
                const uint8_t f = R->flags[static_cast<size_t>(R->index(ci, cj))];
                auto& list = (f & HF_OCEAN) ? seaTiles : (f & HF_LAKE) ? lakeTiles : seaTiles;
                if (!(f & HF_SUB) || list.size() >= 24) continue;
                const std::pair<int64_t, int64_t> t{floorDiv64(ci * 16, 32), floorDiv64(cj * 16, 32)};
                if (std::find(list.begin(), list.end(), t) == list.end()) list.push_back(t);
            }
        }
        long sub = 0, seaCols = 0, lakeCols = 0, mism = 0, shore = 0, beach = 0, shoreMism = 0;
        for (const auto* list : {&seaTiles, &lakeTiles}) {
            for (const auto& [cx, cz] : *list) {
                auto b = g.base(cx, cz);
                CHECK(b != nullptr);
                if (!b) continue;
                for (int c = 0; c < COLS; c++) {
                    if (b->rivers && b->riverFlow[c] >= 0) continue;
                    const int64_t x = cx * 32 + (c & 31), z = cz * 32 + (c >> 5);
                    if (b->h[c] >= g.cfg.sea) {
                        /* low shore (beaches stand by the sea only): far zoom == tile biome (heights may differ:
                         * far zoom has no river valleys) */
                        if (b->h[c] > g.cfg.sea + 3) continue;
                        StandardPreviewColumn fz;
                        {
                            HydroCoarseScope coarse;
                            fz = standardPreviewColumn(g, x, z);
                        }
                        shore++;
                        beach += b->biome[c] == SBW_BEACH;
                        shoreMism += fz.biome != b->biome[c];
                        continue;
                    }
                    StandardPreviewColumn fz;
                    {
                        HydroCoarseScope coarse;
                        fz = standardPreviewColumn(g, x, z);
                    }
                    sub++;
                    const bool sea = b->biome[c] == SBW_OCEAN || b->biome[c] == SBW_ICE_FIELDS;
                    seaCols += sea;
                    lakeCols += !sea;
                    mism += fz.h != b->h[c] || fz.water != b->water[c] || fz.biome != b->biome[c] || fz.flow != -1;
                }
            }
        }
        std::printf("  far zoom (sea-only lattice) vs tiles under the sea: %ld columns (%ld sea, %ld lake), %ld "
                    "mismatches\n", sub, seaCols, lakeCols, mism);
        std::printf("  far zoom vs tiles on the low shore: %ld columns (%ld beach), %ld mismatches\n", shore, beach,
                    shoreMism);
        CHECK(seaCols > 1000);
        CHECK(lakeCols > 1000);
        CHECK(mism == 0);
        CHECK(shore > 1000);
        CHECK(shoreMism == 0);
    }

    /* cold region == region built after its neighbours; threaded / shuffled tile builds == single-threaded */
    {
        Gen cold(makeConfig(seed, 3)), warm(makeConfig(seed, 3));
        for (int64_t a = -1; a <= 1; a++)
            for (int64_t b = -1; b <= 1; b++)
                if (a != 0 || b != 0) hydroRegion(warm.g(), best.ri + a, best.rj + b);
        auto r1 = hydroRegion(cold.g(), best.ri, best.rj);
        auto r2 = hydroRegion(warm.g(), best.ri, best.rj);
        CHECK(r1 && r2 && sameRegion(*r1, *r2));
        auto r3 = hydroRegion(g, best.ri, best.rj);
        CHECK(r3 && sameRegion(*r1, *r3));
    }
    {
        const int64_t edge = best.ri * 8192 - 4096;
        std::vector<std::pair<int64_t, int64_t>> keys;
        for (int64_t a = -6; a < 6; a++)
            for (int64_t b = -3; b < 3; b++) keys.push_back({(edge >> 5) + a, (best.rj * 8192 >> 5) + b * 7});
        Gen one(makeConfig(seed, 3)), many(makeConfig(seed, 3));
        std::vector<std::shared_ptr<const BaseTile>> ref;
        for (const auto& k : keys) ref.push_back(one.g().base(k.first, k.second));
        std::vector<size_t> order(keys.size());
        for (size_t i = 0; i < order.size(); i++) order[i] = i;
        std::mt19937 rng(12345);
        std::shuffle(order.begin(), order.end(), rng);
        std::atomic<size_t> next{0};
        std::vector<std::shared_ptr<const BaseTile>> got(keys.size());
        std::vector<std::thread> pool;
        for (int t = 0; t < 8; t++) {
            pool.emplace_back([&] {
                for (size_t i; (i = next.fetch_add(1)) < order.size();) {
                    const auto& k = keys[order[i]];
                    got[order[i]] = many.g().base(k.first, k.second);
                }
            });
        }
        for (auto& th : pool) th.join();
        long differ = 0;
        for (size_t i = 0; i < keys.size(); i++) differ += !(ref[i] && got[i] && sameBase(*ref[i], *got[i]));
        std::printf("  %zu tiles across a region border, 8 threads shuffled vs 1 thread in order: %ld differ\n",
                    keys.size(), differ);
        CHECK(differ == 0);
    }

    /* 1:2 (30 m blocks): 32-block cells, 16k-block regions; the lattice holds the same rules (monotone, halo == owner,
     * tiles == points) */
    {
        Gen half(makeConfig(seed, 3, 30.0));
        Generator& h2 = half.g();
        CHECK(hydroCellBlocks(h2) == 32);
        long bestRivers = -1;
        int64_t bri = 0, brj = 0;
        /* a 1:2 region covers the same shape space as the 1:4 region with the same index */
        for (int64_t ri = best.ri - 1; ri <= best.ri + 1; ri++)
            for (int64_t rj = best.rj - 1; rj <= best.rj + 1; rj++) {
                auto r = hydroRegion(h2, ri, rj);
                CHECK(r != nullptr && r->boundaryCells == 0);
                if (r && riverCells(*r) > bestRivers) {
                    bestRivers = riverCells(*r);
                    bri = ri;
                    brj = rj;
                }
            }
        Owner own{h2, {}};
        auto R = hydroRegion(h2, bri, brj);
        long rises = 0, edges = 0;
        for (int64_t cj = brj * 512 - 256; cj < brj * 512 + 256; cj++)
            for (int64_t ci = bri * 512 - 256; ci < bri * 512 + 256; ci++) {
                const auto k = static_cast<size_t>(R->index(ci, cj));
                if (!(R->flags[k] & HF_RIVER)) continue;
                const int ro = R->dirs[k] & 15;
                const int64_t a = ci + OCT_DX[ro], b = cj + OCT_DZ[ro];
                if (std::max(std::abs(hydroRegionOf(a) - best.ri), std::abs(hydroRegionOf(b) - best.rj)) > 1) continue;
                const HydroRegion* O = own.get(a, b);
                const auto rk = static_cast<size_t>(O->index(a, b));
                edges++;
                if (O->flags[rk] & HF_RIVER) rises += O->water[rk] > R->water[k];
            }
        long mism = 0, rivers = 0;
        const int64_t bx = bri * 16384, bz = brj * 16384;
        for (int64_t k = 0; k < 12; k++) {
            const int64_t cx = (bx >> 5) + (k * 37) % 40 - 20, cz = (bz >> 5) + (k * 23) % 40 - 20;
            auto t = h2.base(cx, cz);
            for (int c = 0; c < COLS; c += 3) {
                int32_t hh, w;
                int bio;
                uint16_t sf;
                standardColumnPoint(h2, cx * 32 + (c & 31), cz * 32 + (c >> 5), hh, w, bio, sf, nullptr, false);
                mism += hh != t->h[c] || w != t->water[c] || bio != t->biome[c];
                rivers += t->rivers && t->riverFlow[c] >= 0;
            }
        }
        std::printf("  1:2: best region %ld river cells, %ld river edges, %ld rise; 12 tiles: %ld point vs tile mismatches "
                    "(%ld river columns)\n", bestRivers, edges, rises, mism, rivers);
        CHECK(bestRivers > 100);
        CHECK(rises == 0);
        CHECK(mism == 0);
    }

    /* cost: base tiles and point samples with / without the lattice (a river-rich area; regions already cached) */
    {
        const int64_t cx0 = best.ri * 256 - 20, cz0 = best.rj * 256 - 20;
        double tileUs[2] = {1e300, 1e300}, pointUs[2] = {1e300, 1e300};
        for (int rep = 0; rep < 6; rep++) {
            const int pass = rep & 1;
            hydroSetEnabledForTests(pass == 1);
            Gen fresh(makeConfig(seed, 3));
            if (pass == 1) hydroRegion(fresh.g(), best.ri, best.rj);
            auto t0 = std::chrono::steady_clock::now();
            int n = 0;
            for (int64_t cx = cx0; cx < cx0 + 16; cx++)
                for (int64_t cz = cz0; cz < cz0 + 16; cz++) n += fresh.g().base(cx, cz) != nullptr;
            tileUs[pass] = std::min(tileUs[pass], 1000.0 * std::chrono::duration<double, std::milli>(
                                                      std::chrono::steady_clock::now() - t0).count() / n);
            t0 = std::chrono::steady_clock::now();
            int m = 0;
            for (int64_t x = cx0 * 32; x < cx0 * 32 + 512; x += 7)
                for (int64_t z = cz0 * 32; z < cz0 * 32 + 512; z += 7) {
                    int32_t h, w;
                    int bio;
                    uint16_t sf;
                    standardColumnPoint(fresh.g(), x, z, h, w, bio, sf, nullptr, false);
                    m++;
                }
            pointUs[pass] = std::min(pointUs[pass], 1000.0 * std::chrono::duration<double, std::milli>(
                                                        std::chrono::steady_clock::now() - t0).count() / m);
        }
        hydroSetEnabledForTests(true);
        std::printf("  cost (river-rich area, region cached): base tile %.0f -> %.0f us (%.0f us per 16x16 chunk added), "
                    "point sample %.1f -> %.1f us\n", tileUs[0], tileUs[1], (tileUs[1] - tileUs[0]) / 4.0, pointUs[0],
                    pointUs[1]);
    }

    std::printf("hydro: %d checks, %d failures\n", g_checks, g_failures);
    return g_failures == 0 ? 0 : 1;
}
