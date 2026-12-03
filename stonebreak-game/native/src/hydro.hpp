/* Standard shape 3 hydrology: rivers and lakes "in the vein of" DaedalusTGM-Exp-2 (agent SP2, 2026-12-02; design and
 * conditioning in Dev Working/docs/exp2-work/SP2-lakes-rivers.md).
 *
 * A canonical regional lattice: CELL-block cells (16 at 1:4), each owned by exactly one REGION of REGION_CELLS^2
 * cells. A region is computed once, alone, from the shape probe (standardShapeProbes) over its window = the region +
 * MARGIN_CELLS on every side: sea / lake decision (EXP-2's sea-mask growth), an integer priority flood (epsilon-filled
 * routing surface, outlets = sub-sea cells), steepest-descent D8 receivers, runoff-weighted flow accumulation, river
 * cells (accumulation >= threshold), the monotone river water surface and channel widths / depths, lake shore
 * distances. The region stores its own cells plus a HALO; a column reads only the region that owns its cell, so tiles,
 * aprons and FastLOD point samples run one per-column function on the same data and agree exactly. Region results do
 * not depend on any other region or on build order; adjacent regions agree on their shared halo cells whenever every
 * drainage path involved stays inside both windows (the margin; counted by the region's certificate).
 *
 * A column then reads the river curves (cubic Hermite through jittered cell nodes, C1 along the main stem, tributaries
 * end ON the main stem's node) within its reach: channel (bed below a monotone water surface, land biome kept, flow
 * octant for the water layer), bank (never a water wall: flush with the water), valley floor (lowered toward the river,
 * EXP-2's cross-section), and sub-sea columns (sea vs lake by connectivity to the open sea: pointwise lakes connected
 * to it turn ocean, pointwise sea pits that are not take their land's biome (BaseTile::inlandBiome); lake beds capped at
 * EXP-2's LAKE_DEPTH_M0 + LAKE_DEPTH_SLOPE x shore distance). Shapes 1-2: nothing (the hooks return at once). */
#pragma once

#include "gen.hpp"

#include <memory>

namespace sbw {

/* Fitted knobs (compiled HYDRO_P in hydro.cpp; sbw_dev_hydro_params replaces them for generators created afterwards,
 * distillation tooling only). Distances / heights in blocks at 1:4; other scales multiply distances by 1 / shapeScale. */
struct HydroParams {
    double threshold;      /* river cell: runoff-weighted accumulation >= threshold (cells of unit runoff) */
    double runoffBase;     /* per-cell runoff weight = runoffBase + runoffMoist * moisture (EXP-2: precipitation) */
    double runoffMoist;
    double hwBase;         /* channel half-width = hwBase + hwLog * log2(acc / threshold), clamped to [hwMin, hwMax] */
    double hwLog;
    double hwMin;
    double hwMax;
    double depthBase;      /* channel centre depth = depthBase + depthLog * log2(acc / threshold), clamped */
    double depthLog;
    double depthMin;
    double depthMax;
    double bankDrop;       /* the water surface stands this far below the cell node's ground */
    double valleyReach;    /* the valley carve's reach beyond the bank */
    double valleyStrength; /* 0 = off; 1 = ground above the profile is brought onto it at the bank */
    double valley0;        /* the valley profile: ground above the water at bank distance 0, 8, 32, 128 */
    double valley8;
    double valley32;
    double valley128;
    double levee;          /* bank band width (blocks) raised flush with the water where the ground is lower */
    double oceanGrow;      /* sea-mask growth from the open sea through 4-connected sub-sea cells (cells) */
    double lakeDepthM0;    /* EXP-2 LAKE_DEPTH_M0 (m) */
    double lakeDepthSlope; /* EXP-2 LAKE_DEPTH_SLOPE (m of depth per m from the shore) */
    double jitter;         /* cell node jitter (blocks, +-) */
    double valleyMaxCut;   /* the valley carve lowers a column by at most this much (blocks at 1:4) */
    double marginCells;    /* a region's window margin (cells): routing is exact where every path stays inside */
};
constexpr int HYDRO_PARAM_COUNT = 25;
static_assert(sizeof(HydroParams) == HYDRO_PARAM_COUNT * sizeof(double), "HydroParams = doubles only");

struct HydroRegion;
class HydroLattice;

/* The hooks (shape.cpp, marked HYDRO HOOK). hydroApplyTile rewrites the tile's h / water / biome / surface / rivers /
 * riverFlow and its minH / maxH / maxTop; hydroApplyColumn is the same per-column rule for one point sample. */
void hydroApplyTile(Generator& g, BaseTile& t);
void hydroApplyColumn(Generator& g, int64_t x, int64_t z, int32_t& h, int32_t& water, int& biome, uint16_t& surface,
                      float temp, int inlandBiome);

/* sbw_sample_columns' scope (api.cpp, HYDRO HOOK): coarse requests - stride >= HYDRO_FAR_STRIDE (far LOD views, world
 * maps, distillation windows) and single-column previews (count 1, stride > 1: the terrain mapper) - read the pointwise
 * column and the sea-only lattice (sea vs lake), not the full lattice: a full region per far sample would cost
 * 50-200x the column itself; strides above HYDRO_SEA_MAX_STRIDE read the pure shape. Rivers (a few blocks wide) are invisible at those strides; FastLOD (strides <= 16) and
 * every tile keep the fine lattice, so they agree exactly. */
constexpr int32_t HYDRO_FAR_STRIDE = 64;
/* Coarser still (samples farther apart than this: statistical far-field scans, sparse distillation windows) read the
 * pure shape: every sample would land in its own sea-only region (~0.2 s each). */
constexpr int32_t HYDRO_SEA_MAX_STRIDE = 256;

/* The flow octant (0..7, -1 none) the last hydroApplyColumn on this thread left (sbw_preview_column). */
int hydroLastFlow();
class HydroSampleScope {
public:
    HydroSampleScope(int32_t count, int32_t stride);
    ~HydroSampleScope();
    HydroSampleScope(const HydroSampleScope&) = delete;
    HydroSampleScope& operator=(const HydroSampleScope&) = delete;

private:
    int prev_;
};

/* Point queries on this thread inside the scope read the pointwise column without the lattice (tools and statistical
 * tests that scan sparse far-field points: a region per isolated point would cost ~0.35 s). Tiles never bypass: they
 * are cached and must hold the real terrain. */
class HydroBypass {
public:
    HydroBypass();
    ~HydroBypass();
    HydroBypass(const HydroBypass&) = delete;
    HydroBypass& operator=(const HydroBypass&) = delete;

private:
    int prev_;
};

/* The terrain mapper's far zoom (sbw_preview_column hydro = 0): point queries read the pointwise column, then the
 * sea-only lattice decides sea vs lake - the full lattice's cells, seeds and growth (so the same answer and lake bed as
 * the world's column) without the rivers, in larger regions with a smaller margin - the same rule
 * sbw_sample_columns' coarse requests use. */
class HydroCoarseScope {
public:
    HydroCoarseScope();
    ~HydroCoarseScope();
    HydroCoarseScope(const HydroCoarseScope&) = delete;
    HydroCoarseScope& operator=(const HydroCoarseScope&) = delete;

private:
    int prev_;
};

/* Inside a tile build (shape.cpp standardChannels' edge samples): point queries use the lattice even when the thread
 * is inside a coarse request (HydroSampleScope / HydroBypass), so a cached tile never depends on who built it. */
class HydroTileScope {
public:
    HydroTileScope();
    ~HydroTileScope();
    HydroTileScope(const HydroTileScope&) = delete;
    HydroTileScope& operator=(const HydroTileScope&) = delete;

private:
    int prev_;
};

/* tests / benchmarks only: switch the hooks off process-wide (generators made while off keep no lattice effects in
 * the tiles they build then - never use it beside a live world) */
void hydroSetEnabledForTests(bool on);

/* What the lattice says about one column (tests / tools): the nearest river curve within reach, the region's cell. */
struct HydroColumnInfo {
    double dist = -1.0;    /* distance to the nearest river curve (blocks), -1 = none within reach */
    double waterY = 0.0;   /* that curve's water surface there (first non-water y, fractional) */
    double halfWidth = 0.0;
    int flow = -1;         /* flow octant (0 = +x, 2 = +z) of the curve there */
    int64_t cellX = 0, cellZ = 0;
    uint8_t cellFlags = 0; /* HydroRegion flag bits of the column's cell */
};
HydroColumnInfo hydroColumnInfo(Generator& g, int64_t x, int64_t z);

/* the river curve of cell (ci, cj) (tests): 9 points node -> receiver node, water surface at both ends; false = the
 * cell is not a river cell */
bool hydroCurve(Generator& g, int64_t ci, int64_t cj, double px[9], double pz[9], double& w0, double& w1);

/* the region owning cell (ci, cj) and its grid (tests / tools) */
int64_t hydroCellBlocks(const Generator& g);
int64_t hydroRegionOf(int64_t cell);
std::shared_ptr<const HydroRegion> hydroRegion(Generator& g, int64_t ri, int64_t rj);

/* Region flag bits */
constexpr uint8_t HF_RIVER = 1, HF_SUB = 2, HF_OCEAN = 4, HF_SOURCE = 8, HF_BOUNDARY = 16, HF_LAKE = 32;

struct HydroRegion {
    int64_t ri = 0, rj = 0;
    int64_t c0i = 0, c0j = 0;   /* global cell of stored index (0, 0) */
    int32_t side = 0;           /* stored cells per axis (owned + 2 x halo) */
    std::vector<uint8_t> flags;
    std::vector<uint8_t> dirs;  /* low nibble receiver octant (15 = none), high nibble main river donor (15 = none) */
    std::vector<int16_t> water; /* river cells: water surface x 8 (first non-water y); others: 0 */
    std::vector<uint8_t> halfWidth; /* river cells: x 16 */
    std::vector<uint8_t> depth;     /* river cells: x 16 */
    std::vector<uint8_t> lakeDist;  /* lake cells: distance to the shore in quarter cells (cap 255) */
    std::vector<uint8_t> riverNear; /* distance (cells, chebyshev, cap 255) to the nearest river cell */
    std::vector<uint16_t> accLog;   /* runoff-weighted accumulation (cells) as round(2048 log2(1 + acc)), tools */
    std::vector<int16_t> nodeH;     /* probe block height at the cell centre, tools */
    /* certificate / cost */
    int64_t boundaryCells = 0;  /* stored cells whose routing came from the window edge (exactness not certified) */
    double buildMs = 0.0, probeMs = 0.0;
    [[nodiscard]] int64_t index(int64_t ci, int64_t cj) const { return (cj - c0j) * side + (ci - c0i); }
    [[nodiscard]] bool holds(int64_t ci, int64_t cj) const {
        return ci >= c0i && cj >= c0j && ci < c0i + side && cj < c0j + side;
    }
    [[nodiscard]] size_t bytes() const;
};

} // namespace sbw
