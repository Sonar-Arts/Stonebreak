/* The land as the engine's far terrain sees it before anybody was there (cv_generator.lod_surface): the samplers of api.cpp as
 * columns, and trees as boxes. */
#include "decide.hpp"

#include <algorithm>
#include <cmath>
#include <stdexcept>
#include <string>
#include <vector>

namespace sbw {

namespace {

thread_local int32_t lodDistance = -1;

struct DistanceScope {
    int32_t outer = lodDistance;
    explicit DistanceScope(int32_t d) { lodDistance = d; }
    ~DistanceScope() { lodDistance = outer; }
};

struct BoxSink {
    cv_lod_box* out;
    int32_t cap;
    int32_t n = 0;
    void add(int x0, int y0, int z0, int x1, int y1, int z1, uint16_t id, uint32_t flags) {
        if (n < cap) out[n] = cv_lod_box{x0, z0, x1, z1, y0, y1, id, static_cast<uint16_t>(flags)};
        n++;
    }
};

int roundHalfUp(float v) { return static_cast<int>(std::floor(v + 0.5F)); }

/* A dead crown: four limbs of 3 or 4 blocks with turned-up ends, or two crossing beams from afar. */
void bareLimbs(BoxSink& s, int x, int z, int64_t wx, int64_t wz, int top, int w, uint16_t log, bool detailed) {
    const uint32_t hash = static_cast<uint32_t>(static_cast<int32_t>(wx)) * 73856093U ^ static_cast<uint32_t>(static_cast<int32_t>(wz)) * 19349663U;
    int len[4]; /* +x, +z, -x, -z */
    for (int d = 0; d < 4; d++) len[d] = 3 + static_cast<int>((hash >> (d + 3)) & 1U);
    if (!detailed) {
        s.add(x - len[2], top - w, z, x + w + len[0], top, z + w, log, CV_LOD_BOX_LYING | CV_LOD_BOX_TOP);
        s.add(x, top - 1 - w, z - len[3], x + w, top - 1, z + w + len[1], log, CV_LOD_BOX_LYING | CV_LOD_BOX_TOP);
        return;
    }
    for (int d = 0; d < 4; d++) {
        const int hi = top - (d & 1), lo = hi - w;
        const int sx = d == 0 ? 1 : d == 2 ? -1 : 0, sz = d == 1 ? 1 : d == 3 ? -1 : 0;
        const int x0 = sx > 0 ? x + w : sx < 0 ? x - len[d] : x, x1 = sx > 0 ? x + w + len[d] : sx < 0 ? x : x + w;
        const int z0 = sz > 0 ? z + w : sz < 0 ? z - len[d] : z, z1 = sz > 0 ? z + w + len[d] : sz < 0 ? z : z + w;
        s.add(x0, lo, z0, x1, hi, z1, log, CV_LOD_BOX_LYING | CV_LOD_BOX_TOP | CV_LOD_BOX_BOTTOM);
        const int tx = sx > 0 ? x1 - w : x0, tz = sz > 0 ? z1 - w : z0;
        s.add(tx, hi, tz, tx + w, hi + 2, tz + w, log, CV_LOD_BOX_LYING | CV_LOD_BOX_TOP);
    }
}

uint16_t blockUnder(const Config& c, uint16_t s) {
    const auto is = [&](int slot) { return s == c.id[slot]; };
    if (is(SBW_SAND) || is(SBW_SANDSTONE)) return c.id[SBW_SANDSTONE];
    if (is(SBW_RED_SAND) || is(SBW_RED_SANDSTONE)) return c.id[SBW_RED_SANDSTONE];
    if (is(SBW_GRASS) || is(SBW_SNOWY_DIRT) || is(SBW_SWAMPY_GRASS) || is(SBW_DRY_GRASS) || is(SBW_DIRT) || is(SBW_GRAVEL) || is(SBW_CLAY)) {
        return c.id[SBW_DIRT];
    }
    return is(SBW_ICE) ? s : c.id[SBW_STONE];
}

int32_t level(int32_t water) { return water == NO_WATER ? CV_LOD_NONE : water; }

} // namespace

int32_t currentLodDistance() { return lodDistance; }

int32_t lodTree(const Config& c, int kind, int trunk, int width, bool fullCrown, int x, int z, int64_t wx, int64_t wz, int base, cv_lod_box* out,
                int32_t cap) {
    BoxSink s{out, cap};
    static constexpr int kLog[] = {SBW_WOOD, SBW_ELM_WOOD_LOG, SBW_PINE, SBW_CYPRESS_LOG, SBW_DRY_OAK_LOG};
    static constexpr int kLeaves[] = {SBW_LEAVES, SBW_ELM_LEAVES, SBW_PINE_LEAVES, SBW_CYPRESS_LEAVES, SBW_DRY_OAK_LEAVES};
    if (kind < 0 || kind > SBW_TREE_DRY_OAK) return 0;
    const uint16_t log = c.id[kLog[kind]], leaves = c.id[kLeaves[kind]];
    const int h = trunk, w = width;
    s.add(x, base, z, x + w, base + h, z + w, log, 0);   /* its end is inside the crown */
    if (kind == SBW_TREE_DRY_OAK) bareLimbs(s, x, z, wx, wz, base + h, w, log, fullCrown);

    /* Crown tiers from the lowest: radius beyond the trunk, bottom, top. */
    int tiers[3][3], n = 0;
    const auto tier = [&](int r, int lo, int hi) {
        tiers[n][0] = r;
        tiers[n][1] = lo;
        tiers[n++][2] = hi;
    };
    switch (kind) {
        case SBW_TREE_ELM:
            tier(3, h - 1, h + 3);
            tier(2, h + 3, h + 5);
            break;
        case SBW_TREE_PINE: {
            const int total = h + 2, start = std::max(2, roundHalfUp(static_cast<float>(h) * 0.3F));
            const int layers = std::max(3, total - start);
            const int wide = start + std::max(1, roundHalfUp(static_cast<float>(layers) * 0.3F));
            const int mid = std::max(wide + 1, start + roundHalfUp(static_cast<float>(layers) * 0.85F));
            tier(2, start, wide);
            tier(1, wide, mid);
            tier(0, mid, std::max(mid + 1, total + 1));
            break;
        }
        case SBW_TREE_CYPRESS:
            tier(2, h - roundHalfUp(static_cast<float>(h) * 0.65F), h - 1);
            tier(1, h - 1, h + 2);
            break;
        case SBW_TREE_DRY_OAK: tier(1, h - 1, h + 2); break;
        default:
            tier(2, std::max(1, h - 2), h + 1);
            tier(1, h + 1, h + 2);
            break;
    }
    constexpr uint32_t kLeaf = CV_LOD_BOX_TOP | CV_LOD_BOX_CUTOUT;
    if (!fullCrown) {
        const int r = tiers[0][0];
        s.add(x - r, base + tiers[0][1], z - r, x + w + r, base + tiers[n - 1][2], z + w + r, leaves, kLeaf);
        return s.n;
    }
    for (int i = 0; i < n; i++) {
        const int r = tiers[i][0];
        s.add(x - r, base + tiers[i][1], z - r, x + w + r, base + tiers[i][2], z + w + r, leaves, kLeaf | (i == 0 ? CV_LOD_BOX_BOTTOM : 0U));
    }
    return s.n;
}

int32_t lodSurface(Generator& g, int64_t x0, int64_t z0, int32_t cells, int32_t cell, uint32_t flags, int32_t distance, cv_lod_column* out,
                   cv_lod_box* boxes, int32_t boxCap) {
    if (out == nullptr || cells <= 0 || cell <= 0 || (boxes == nullptr && boxCap > 0)) return -1;
    const DistanceScope scope(distance);
    const cv_generator* handle = &g.table;
    int32_t from = 0;
    for (const Generator::LodCoarse& c : g.lodCoarse) {
        if (c.generator != nullptr && cell >= c.minCell && c.minCell > from) {
            handle = c.generator;
            from = c.minCell;
        }
    }
    const auto need = [](int32_t r) {
        if (r < 0) throw std::runtime_error("surface unavailable");
        return r;
    };
    const auto row = static_cast<size_t>(cells) + 2, inner = static_cast<size_t>(cells);
    const bool carved = (flags & CV_LOD_SURFACE_CARVED) != 0, trees = (flags & CV_LOD_SURFACE_TREES) != 0, ownTrees = trees && cell == 1;
    /* A cell stands for its middle column. The samplers index [ix * n + iz]. */
    const int64_t at = -int64_t{cell} + (cell == 1 ? 0 : cell / 2);
    std::vector<int32_t> top(row * row), water(row * row), tree(ownTrees ? row * row : 0);
    std::vector<uint16_t> block(row * row);
    need(sbw_sample_columns(handle, x0 + at, z0 + at, cells + 2, cell, carved ? SBW_SAMPLE_CARVED : 0U, top.data(), water.data(), block.data(),
                            ownTrees ? tree.data() : nullptr));
    for (size_t iz = 0; iz < row; iz++) {
        for (size_t ix = 0; ix < row; ix++) {
            const size_t i = ix * row + iz;
            const bool cut = block[i] == g.cfg.id[SBW_STONE] || block[i] == g.cfg.id[SBW_MAGMA];
            out[iz * row + ix] = cv_lod_column{top[i], level(water[i]), CV_LOD_NONE, CV_LOD_NONE, block[i], blockUnder(g.cfg, block[i]), 0,
                                               static_cast<uint8_t>(cut ? CV_LOD_COLUMN_CUT : 0U), 0};
        }
    }
    std::vector<int32_t> h(inner * inner), w(inner * inner);
    std::vector<uint16_t> b(inner * inner);
    for (size_t ix = 0; ix < inner; ix++) {
        for (size_t iz = 0; iz < inner; iz++) {
            const size_t i = (ix + 1) * row + iz + 1;
            h[ix * inner + iz] = top[i];
            w[ix * inner + iz] = water[i];
            b[ix * inner + iz] = block[i];
        }
    }
    if (carved && cell > 1) {
        /* Mouths are smaller than a cell: gathered over all its columns, not seen from its middle one. */
        std::vector<int32_t> floor(inner * inner), wet(inner * inner);
        std::vector<uint8_t> share(inner * inner);
        need(sbw_sample_cell_openings_water(handle, x0, z0, cells, cell, h.data(), floor.data(), share.data(), wet.data()));
        for (size_t ix = 0; ix < inner; ix++) {
            for (size_t iz = 0; iz < inner; iz++) {
                const size_t i = ix * inner + iz;
                if (floor[i] == INT32_MIN) continue;
                cv_lod_column& c = out[(iz + 1) * row + ix + 1];
                c.mouth_floor = floor[i];
                c.mouth_water = level(wet[i]);
                c.mouth_share = share[i];
            }
        }
    }
    if (!trees) return 0;
    BoxSink sink{boxes, boxCap};
    const auto plant = [&](int x, int z, int base, int kind, int trunk) {
        /* A one-block trunk is under a pixel wide where cells of 8 begin. */
        const int32_t room = std::max(0, sink.cap - sink.n);
        sink.n += lodTree(g.cfg, kind, trunk, cell >= 8 ? 2 : 1, cell <= 2, x, z, x0 + x, z0 + z, base, room > 0 ? sink.out + sink.n : nullptr, room);
    };
    if (ownTrees) {
        for (size_t ix = 0; ix < inner; ix++) {
            for (size_t iz = 0; iz < inner; iz++) {
                const int32_t t = tree[(ix + 1) * row + iz + 1];
                if (t != 0) plant(static_cast<int>(ix), static_cast<int>(iz), h[ix * inner + iz], (t & 0xFF) - 1, (t >> 8) & 0xFF);
            }
        }
        return sink.n;
    }
    /* Every tree of the footprint, standing on its cell. The probe's spots reach 256 blocks: larger footprints in tiles. */
    const int side = std::min(cells, std::max(1, 256 / cell));
    const auto tile = static_cast<size_t>(side);
    std::vector<int32_t> spots(1024), th(tile * tile), tw(tile * tile);
    std::vector<uint16_t> tb(tile * tile);
    for (int bx = 0; bx < cells; bx += side) {
        for (int bz = 0; bz < cells; bz += side) {
            for (size_t ix = 0; ix < tile; ix++) {
                const size_t start = (static_cast<size_t>(bx) + ix) * inner + static_cast<size_t>(bz);
                std::copy_n(h.begin() + static_cast<std::ptrdiff_t>(start), side, th.begin() + static_cast<std::ptrdiff_t>(ix * tile));
                std::copy_n(w.begin() + static_cast<std::ptrdiff_t>(start), side, tw.begin() + static_cast<std::ptrdiff_t>(ix * tile));
                std::copy_n(b.begin() + static_cast<std::ptrdiff_t>(start), side, tb.begin() + static_cast<std::ptrdiff_t>(ix * tile));
            }
            const auto probe = [&] {
                return sbw_probe_cell_trees(handle, x0 + int64_t{bx} * cell, z0 + int64_t{bz} * cell, side, cell, th.data(), tw.data(), tb.data(),
                                            spots.data(), static_cast<int32_t>(spots.size()));
            };
            int32_t n = probe();
            if (CV_IS_NEED(n)) {
                spots.resize(static_cast<size_t>(CV_NEEDED(n)));
                n = probe();
            }
            need(n);
            for (int32_t i = 0; i < n; i++) {
                const int32_t s = spots[static_cast<size_t>(i)];
                const int lx = s & 0xFF, lz = (s >> 8) & 0xFF;
                plant(bx * cell + lx, bz * cell + lz, th[static_cast<size_t>(lx / cell) * tile + static_cast<size_t>(lz / cell)], (s >> 16) & 7,
                      (s >> 19) & 0xFF);
            }
        }
    }
    return sink.n;
}

} // namespace sbw
