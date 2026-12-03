/* Standard shape 3 hydrology (agent SP2, 2026-12-02): the canonical region lattice of rivers and lakes and the
 * per-column rule tiles, aprons and point samples share. Overview in hydro.hpp; design, EXP-2 conditioning and costs in
 * Dev Working/docs/exp2-work/SP2-lakes-rivers.md.
 *
 * Determinism: a region is a pure function of (seed, config, knobs, region coordinates). Its build is single-threaded
 * apart from the shape probes (pure, written to fixed slots). Routing uses integers only (elevation in 1/16 m, hashed
 * epsilon, integer slope comparison, global cell ids as tie-breaks); the priority flood's values are its unique minimum
 * path costs, so they do not depend on queue order. The per-column rule reads one region with fixed-order double
 * arithmetic (-ffp-contract=off). */
#include "hydro.hpp"

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cmath>
#include <condition_variable>
#include <cstdlib>
#include <cstring>
#include <map>
#include <tuple>
#include <mutex>
#include <queue>
#include <thread>
#include <utility>

namespace sbw {

void standardColumnPoint(Generator& g, int64_t x, int64_t z, int32_t& h, int32_t& water, int& biome, uint16_t& surface,
                         int32_t* refH, bool surfacePass); /* shape.cpp */

namespace {

/* the flow octant the last hydroApplyColumn on this thread gave (-1 none): dev sampling reads it */
thread_local int t_lastFlow = -1;
/* How point samples on this thread read the lattice: FULL (the world's own column), COARSE (sbw_sample_columns' coarse
 * requests and the mapper's far zoom: the sea-only lattice decides sea vs lake exactly as FULL does, no rivers), NONE (the pure shape:
 * tools and statistical tests) */
enum : int { MODE_FULL = 0, MODE_COARSE = 1, MODE_NONE = 2 };
thread_local int t_mode = MODE_FULL;

/* ------------------------------------------------------------------------------------------------ knobs */
// BEGIN HYDRO_P (SP2 2026-12-02: fitted on EXP-2's lod-2 river windows, 4 seeds; SP2-lakes-rivers.md section 3)
constexpr HydroParams HYDRO_P = {
    295.0,         /* threshold (cells of unit runoff): channel density 1,300 / 1e6 blocks^2 of land (EXP-2 1,266) */
    -0.4, 2.2,     /* runoff = max(0, base + moist * k): dry land drains little (EXP-2 weights by precipitation) */
    1.9, 0.35, 1.0, 3.25,   /* half-width = 1.9 + 0.35 log2(acc / threshold), 1 .. 3.25 (widths p50 / p90 3.7 / 5.4) */
    1.6, 0.5, 1.0, 4.0,     /* centre depth = 1.6 + 0.5 log2(acc / threshold), 1 .. 4 (depth p50 / p90 2 / 3.25) */
    1.0,           /* bankDrop: water one block below the node's ground (EXP-2 banks 0.75 above the water) */
    72.0, 1.0,     /* valley reach, strength */
    0.25, 1.25, 3.0, 9.0,   /* valley profile at 0 / 8 / 32 / 128 blocks off the bank (EXP-2 0.75 / 2 / 3.5-5) */
    2.0,           /* levee: bank band flush with the water */
    160.0,         /* ocean growth (cells, 4-connected from the open sea; 2026-12-02: was EXP-2's 18 from every pointwise
                    * sea column, which flooded inland pits of the coastal band as ocean; <= margin - halo keeps regions
                    * exact) */
    8.0, 0.08,     /* EXP-2 LAKE_DEPTH_M0, LAKE_DEPTH_SLOPE */
    1.5,           /* node jitter */
    6.0,           /* valley max cut: gorges stay gorges (EXP-2 bank-max p90 7, p99 25) */
    256.0};        /* margin (cells): 0 uncertified cells at 256, ~200-950 at 128 (interiors) */
// END HYDRO_P

/* Region geometry (cells). REGION even: a 32-block tile's cells (2 at 16 blocks) never straddle a region edge. */
constexpr int64_t REGION = 512;
/* The sea-only lattice (far samples, which cannot afford a full region each): the SAME cells, seeds and growth as the
 * full lattice - so its sea / lake answer and lake shore distance are the full lattice's exactly - without the
 * routing / rivers, in FAR_REGION-cell regions (16,384 blocks at 1:4) with only the margin the growth and the shore
 * distance need: ~2x fewer probes per block than a full region, and no routing. (A coarser 64-block grid was tried
 * first: it joined shallow pits of low coastal plains the 16-block grid keeps apart, so whole ponds read as sea.) */
constexpr int64_t FAR_REGION = 1024;
constexpr int64_t SHORE_CAP_CELLS = 64;   /* lakeDist saturates at 255 quarter cells */
constexpr int64_t FAR_HALO = 2;           /* stored halo: the sea test's 8 neighbours, the beach test's 2-cell reach */
constexpr int OCT_DX[8] = {1, 1, 0, -1, -1, -1, 0, 1};
constexpr int OCT_DZ[8] = {0, 1, 1, 1, 0, -1, -1, -1};
constexpr uint8_t NONE = 15;
constexpr float T_FREEZING = 0.20f;   /* shape.cpp selectBiome: a submerged column colder than this is ICE_FIELDS */
/* The sea mask's seeds: sub-sea cells of the OPEN sea (continent land weight below this). The pointwise rule
 * (land < lakeLand 0.999) also calls every pit of the coastal band "sea"; seeding from it turned inland lakes km from
 * the coast into ocean (2026-12-02: 26 % of unconnected lake water -> 4 %, sea water called lake 0.00 %). */
constexpr double SEA_SEED_LAND = 0.1;
constexpr uint64_t SALT_EPS = UINT64_C(0x485944524F455053), SALT_JX = UINT64_C(0x485944524F4A4958),
                   SALT_JZ = UINT64_C(0x485944524F4A495A);

uint64_t cellHash(int64_t seed, int64_t ci, int64_t cj, uint64_t salt) {
    uint64_t h = static_cast<uint64_t>(seed) ^ salt;
    h = stonebreak::mix64(h + static_cast<uint64_t>(ci) * UINT64_C(0x9E3779B97F4A7C15));
    h = stonebreak::mix64(h + static_cast<uint64_t>(cj) * UINT64_C(0xC2B2AE3D27D4EB4F));
    return h;
}
double unitOf(uint64_t h) { return static_cast<double>(h >> 11) * 0x1.0p-53; }
double smooth01(double x) { const double t = std::max(0.0, std::min(1.0, x)); return t * t * (3.0 - 2.0 * t); }

/* developer overrides (sbw_dev_hydro_params): the knobs a generator's lattice is made with when set */
std::mutex g_devMutex;
std::shared_ptr<const HydroParams> g_devParams;

} // namespace

/* ------------------------------------------------------------------------------------------------ lattice */
class HydroLattice {
public:
    HydroLattice(const Generator& g, const HydroParams& p) : P(p) {
        const double s = g.shapeScale > 0.0 ? g.shapeScale : 1.0;
        inv = 1.0 / s;
        C = std::max<int64_t>(8, static_cast<int64_t>(std::llround(16.0 * inv)));
        cf = static_cast<double>(C);
        reach = P.hwMax + P.levee + P.valleyReach * inv;
        const double j = P.jitter * inv;
        K1 = static_cast<int>(std::ceil(reach / cf + 2.8 + 3.5 * j / cf)) + 1;
        K = K1 + 2;
        T256 = std::llround(P.threshold * 256.0);
        M = std::clamp<int64_t>(std::llround(P.marginCells), static_cast<int64_t>(K) + 4, 2048);
        FC = C;
        FG = static_cast<int>(std::max(0.0, std::min(1000.0, P.oceanGrow)));
        /* exact: every growth path (<= FG steps) and every saturating shore distance of a stored cell stays inside */
        FM = std::max<int64_t>(FG, SHORE_CAP_CELLS) + FAR_HALO + 1;
    }
    const HydroParams P;
    double inv = 1.0;     /* 1 / shapeScale: distances / heights multiplier */
    int64_t C = 16;       /* cell blocks */
    double cf = 16.0;
    double reach = 0.0;   /* blocks: the farthest a river curve changes a column */
    int K1 = 0;           /* cells around a column whose curves can reach it */
    int K = 0;            /* stored halo (cells) */
    int64_t T256 = 0;
    int64_t M = 256;      /* window margin (cells) */
    /* the sea-only lattice (far samples): cell blocks, growth steps, window margin (cells) */
    int64_t FC = 16;
    int FG = 160;
    int64_t FM = 162;

    std::shared_ptr<const HydroRegion> get(Generator& g, int64_t ri, int64_t rj) { return getAt(g, 0, ri, rj); }
    std::shared_ptr<const HydroRegion> getFar(Generator& g, int64_t ri, int64_t rj) { return getAt(g, 1, ri, rj); }
    void nodeOf(int64_t seed, int64_t ci, int64_t cj, double& x, double& z) const {
        const double j = P.jitter * inv;
        x = static_cast<double>(ci) * cf + cf * 0.5 + j * (2.0 * unitOf(cellHash(seed, ci, cj, SALT_JX)) - 1.0);
        z = static_cast<double>(cj) * cf + cf * 0.5 + j * (2.0 * unitOf(cellHash(seed, ci, cj, SALT_JZ)) - 1.0);
    }

private:
    struct Entry {
        std::mutex m;
        std::condition_variable cv;
        bool ready = false;
        std::shared_ptr<const HydroRegion> value;
        uint64_t stamp = 0;
    };
    /* regions kept per level: full (~2-3 MB each, 8,192 blocks), sea-only (~2 MB each, 16,384 blocks: a zoomed-out
     * map spans up to ~25) */
    static constexpr size_t CAPACITY[2] = {16, 32};
    using Key = std::tuple<int, int64_t, int64_t>;   /* level (0 full, 1 sea-only), region */
    std::shared_ptr<const HydroRegion> getAt(Generator& g, int level, int64_t ri, int64_t rj);
    std::mutex m_;
    std::map<Key, std::shared_ptr<Entry>> map_;
    size_t count_[2] = {0, 0};
    uint64_t clock_ = 0;
};

std::shared_ptr<HydroRegion> buildRegion(Generator& g, const HydroLattice& L, int64_t ri, int64_t rj);
std::shared_ptr<HydroRegion> buildFarRegion(Generator& g, const HydroLattice& L, int64_t ri, int64_t rj);

std::shared_ptr<const HydroRegion> HydroLattice::getAt(Generator& g, int level, int64_t ri, int64_t rj) {
    std::shared_ptr<Entry> e;
    bool builder = false;
    const Key key{level, ri, rj};
    {
        std::lock_guard<std::mutex> lock(m_);
        auto it = map_.find(key);
        if (it != map_.end()) {
            e = it->second;
        } else {
            e = std::make_shared<Entry>();
            map_.emplace(key, e);
            count_[level]++;
            builder = true;
            if (count_[level] > CAPACITY[level]) {   /* evict the level's least recently used finished region */
                auto victim = map_.end();
                for (auto v = map_.begin(); v != map_.end(); ++v) {
                    if (v->second == e || std::get<0>(v->first) != level) continue;
                    std::lock_guard<std::mutex> el(v->second->m);
                    if (!v->second->ready) continue;
                    if (victim == map_.end() || v->second->stamp < victim->second->stamp) victim = v;
                }
                if (victim != map_.end()) {
                    map_.erase(victim);
                    count_[level]--;
                }
            }
        }
        e->stamp = ++clock_;
    }
    if (builder) {
        std::shared_ptr<const HydroRegion> v;
        try {
            v = level == 0 ? buildRegion(g, *this, ri, rj) : buildFarRegion(g, *this, ri, rj);
        } catch (...) {
            v = nullptr;
        }
        {
            std::lock_guard<std::mutex> lock(e->m);
            e->value = v;
            e->ready = true;
        }
        e->cv.notify_all();
        if (!v) {
            std::lock_guard<std::mutex> lock(m_);
            auto it = map_.find(key);
            if (it != map_.end() && it->second == e) {
                map_.erase(it);
                count_[level]--;
            }
        }
        return v;
    }
    std::unique_lock<std::mutex> lock(e->m);
    e->cv.wait(lock, [&] { return e->ready; });
    return e->value;
}

size_t HydroRegion::bytes() const {
    return flags.size() * (6 * sizeof(uint8_t) + 3 * sizeof(int16_t)) + sizeof(*this);
}

namespace {

HydroLattice& latticeOf(Generator& g) {
    HydroLattice* l = g.hydroLattice.load(std::memory_order_acquire);
    if (l != nullptr) return *l;
    std::lock_guard<std::mutex> lock(g.hydroMutex);
    l = g.hydroLattice.load(std::memory_order_acquire);
    if (l != nullptr) return *l;
    HydroParams p = HYDRO_P;
    {
        std::lock_guard<std::mutex> dl(g_devMutex);
        if (g_devParams) p = *g_devParams;
    }
    auto own = std::make_shared<HydroLattice>(g, p);
    g.hydroOwned.push_back(own);
    g.hydroLattice.store(own.get(), std::memory_order_release);
    return *own;
}

/* process-wide switch (distillation tooling / tests): env STONEBREAK_HYDRO=off|0 at load, sbw_dev_hydro_enable */
bool enabledFromEnv() {
    const char* v = std::getenv("STONEBREAK_HYDRO");
    return v == nullptr || !(std::strcmp(v, "off") == 0 || std::strcmp(v, "0") == 0 || std::strcmp(v, "false") == 0);
}
std::atomic<bool> g_enabled{enabledFromEnv()};

bool hydroOn(const Generator& g) {
    return g.cfg.kind == SBW_KIND_STANDARD && g.cfg.standardShape >= SBW_STANDARD_SHAPE_V3
           && g_enabled.load(std::memory_order_relaxed);
}

/* the region a cell belongs to (regions are centred on cell multiples of REGION: region 0 = cells [-256, 256)) */
int64_t regionOfCell(int64_t c) { return floorDiv64(c + REGION / 2, REGION); }
/* the same for the sea-only lattice */
int64_t farRegionOfCell(int64_t c) { return floorDiv64(c + FAR_REGION / 2, FAR_REGION); }

/* thread-local last region (no lock on the hot path) */
std::shared_ptr<const HydroRegion> regionFor(Generator& g, HydroLattice& L, int64_t ri, int64_t rj) {
    struct Last {
        uint64_t serial = 0;
        const HydroLattice* lat = nullptr;
        int64_t ri = 0, rj = 0;
        std::shared_ptr<const HydroRegion> reg;
    };
    thread_local Last last;
    if (last.reg && last.serial == g.serial && last.lat == &L && last.ri == ri && last.rj == rj) return last.reg;
    auto r = L.get(g, ri, rj);
    if (r) last = Last{g.serial, &L, ri, rj, r};
    return r;
}

/* Shape probes at the centres of an N x N window of `cellBlocks`-block cells from cell (w0i, w0j): store(o, probe)
 * for slot o = j * N + i. Pure; rows split over up to 8 helper threads, probes made in 32-row chunks (the 40-byte
 * probes never exist for the whole window), every slot written once. */
template <class Store>
void probeWindow(const Generator& g, int64_t w0i, int64_t w0j, int64_t N, int64_t cellBlocks, Store&& store) {
    auto probeRows = [&](int64_t r0, int64_t r1) {
        constexpr int64_t CH = 32;   /* rows per chunk */
        std::vector<int64_t> xs(static_cast<size_t>(CH * N)), zs(static_cast<size_t>(CH * N));
        std::vector<StandardShapeProbe> pr(static_cast<size_t>(CH * N));
        for (int64_t c0 = r0; c0 < r1; c0 += CH) {
            const int64_t rows = std::min(CH, r1 - c0);
            for (int64_t j = 0; j < rows; j++) {
                for (int64_t i = 0; i < N; i++) {
                    const auto k = static_cast<size_t>(j * N + i);
                    xs[k] = (w0i + i) * cellBlocks + cellBlocks / 2;
                    zs[k] = (w0j + c0 + j) * cellBlocks + cellBlocks / 2;
                }
            }
            standardShapeProbes(g, xs.data(), zs.data(), static_cast<int32_t>(rows * N), pr.data());
            for (int64_t k = 0; k < rows * N; k++) store(static_cast<size_t>(c0 * N + k), pr[static_cast<size_t>(k)]);
        }
    };
    const unsigned hc = std::max(1u, std::thread::hardware_concurrency());
    const int threads = static_cast<int>(std::min<unsigned>(hc, 8u));
    const int64_t rowsPer = (N + threads - 1) / threads;
    std::vector<std::thread> pool;
    for (int t = 1; t < threads; t++) {
        const int64_t r0 = t * rowsPer, r1 = std::min(N, r0 + rowsPer);
        if (r0 >= r1) break;
        pool.emplace_back([&, r0, r1] { probeRows(r0, r1); });
    }
    probeRows(0, std::min(N, rowsPer));
    for (auto& th : pool) th.join();
}

/* The sea mask: BFS from the open-sea seeds through 4-connected sub-sea cells (4-connected: never across a diagonal
 * land gap), at most G steps. grow[k] = steps from the nearest seed, -1 = not reached (a lake if sub-sea). */
std::vector<int16_t> growSea(const std::vector<uint8_t>& seedSea, const std::vector<uint8_t>& sub, int64_t N, int G) {
    const auto NN = static_cast<size_t>(N * N);
    std::vector<int16_t> grow(NN, -1);
    std::vector<int32_t> q;
    q.reserve(NN / 4);
    for (size_t k = 0; k < NN; k++) {
        if (seedSea[k]) {
            grow[k] = 0;
            q.push_back(static_cast<int32_t>(k));
        }
    }
    for (size_t h = 0; h < q.size(); h++) {
        const auto k = static_cast<size_t>(q[h]);
        if (grow[k] >= G) continue;
        const int64_t i = static_cast<int64_t>(k) % N, j = static_cast<int64_t>(k) / N;
        for (int o = 0; o < 8; o += 2) {
            const int64_t a = i + OCT_DX[o], b = j + OCT_DZ[o];
            if (a < 0 || b < 0 || a >= N || b >= N) continue;
            const auto n = static_cast<size_t>(b * N + a);
            if (!sub[n] || grow[n] >= 0) continue;
            grow[n] = static_cast<int16_t>(grow[k] + 1);
            q.push_back(static_cast<int32_t>(n));
        }
    }
    return grow;
}

/* Lake shore distance: chamfer 3-4 (units of 1/3 cell) from the cells that are not sub-sea. */
std::vector<int32_t> shoreChamfer(const std::vector<uint8_t>& sub, int64_t N) {
    const auto NN = static_cast<size_t>(N * N);
    auto at = [&](int64_t i, int64_t j) { return static_cast<size_t>(j * N + i); };
    std::vector<int32_t> cham(NN);
    constexpr int32_t BIG = INT32_MAX / 4;
    for (size_t k = 0; k < NN; k++) cham[k] = sub[k] ? BIG : 0;
    for (int64_t j = 0; j < N; j++)
        for (int64_t i = 0; i < N; i++) {
            int32_t& v = cham[at(i, j)];
            if (v == 0) continue;
            if (i > 0) v = std::min(v, cham[at(i - 1, j)] + 3);
            if (j > 0) {
                v = std::min(v, cham[at(i, j - 1)] + 3);
                if (i > 0) v = std::min(v, cham[at(i - 1, j - 1)] + 4);
                if (i < N - 1) v = std::min(v, cham[at(i + 1, j - 1)] + 4);
            }
        }
    for (int64_t j = N - 1; j >= 0; j--)
        for (int64_t i = N - 1; i >= 0; i--) {
            int32_t& v = cham[at(i, j)];
            if (v == 0) continue;
            if (i < N - 1) v = std::min(v, cham[at(i + 1, j)] + 3);
            if (j < N - 1) {
                v = std::min(v, cham[at(i, j + 1)] + 3);
                if (i < N - 1) v = std::min(v, cham[at(i + 1, j + 1)] + 4);
                if (i > 0) v = std::min(v, cham[at(i - 1, j + 1)] + 4);
            }
        }
    return cham;
}

} // namespace

/* ------------------------------------------------------------------------------------------------ region build */
std::shared_ptr<HydroRegion> buildRegion(Generator& g, const HydroLattice& L, int64_t ri, int64_t rj) {
    using clock = std::chrono::steady_clock;
    const auto t0 = clock::now();
    const HydroParams& P = L.P;
    const int64_t MARGIN = L.M;
    const int64_t N = REGION + 2 * MARGIN;
    const int64_t w0i = ri * REGION - REGION / 2 - MARGIN, w0j = rj * REGION - REGION / 2 - MARGIN;
    const auto NN = static_cast<size_t>(N * N);
    const int32_t sea = g.cfg.sea;
    const int64_t seed = g.cfg.seed;
    const double seedLand = std::min(standardLakeLand(g), SEA_SEED_LAND);

    /* 1. shape probes at the cell centres: block height, routing elevation (1/16 m), the open-sea seed, the runoff
     * weight */
    std::vector<int16_t> hS(NN);
    std::vector<int32_t> eF(NN);
    std::vector<uint8_t> seedSea(NN);
    std::vector<int32_t> runoff(NN);
    probeWindow(g, w0i, w0j, N, L.C, [&](size_t o, const StandardShapeProbe& q) {
        hS[o] = static_cast<int16_t>(std::clamp<int32_t>(q.h, INT16_MIN, INT16_MAX));
        eF[o] = static_cast<int32_t>(std::llround(std::max(0.0, std::min(1.0e8, q.e * 16.0))));
        seedSea[o] = q.h < sea && q.land < seedLand ? 1 : 0;   /* the open sea */
        const double w = std::max(0.0, P.runoffBase + P.runoffMoist * static_cast<double>(q.moist));
        runoff[o] = static_cast<int32_t>(std::llround(256.0 * std::min(w, 1.0e6)));
    });
    const auto tProbe = clock::now();

    auto at = [&](int64_t i, int64_t j) { return static_cast<size_t>(j * N + i); };
    std::vector<uint8_t> sub(NN);
    for (size_t k = 0; k < NN; k++) sub[k] = hS[k] < sea ? 1 : 0;

    /* 2. sea vs lake: open-sea seeds grown oceanGrow cells through 4-connected sub-sea cells (connectivity decides;
     * the column rule turns unconnected pointwise sea into lakes and connected pointwise lakes into sea) */
    const std::vector<int16_t> grow =
        growSea(seedSea, sub, N, static_cast<int>(std::max(0.0, std::min(1000.0, P.oceanGrow))));

    /* 3. lake shore distance (chamfer 3-4, units of 1/3 cell) from land cells */
    const std::vector<int32_t> cham = shoreChamfer(sub, N);

    /* 4. routing surface: epsilon priority flood from the sub-sea cells (F = -1), window-edge land seeded at its own
     * elevation and marked (certificate). F(c) = min over paths of max(e, F(prev) + eps): unique, order-free. */
    std::vector<int32_t> F(NN, INT32_MAX);
    std::vector<uint8_t> src(NN, 0);   /* 1 outlet-sourced, 2 window-edge-sourced */
    using Item = uint64_t;   /* (F + 1) << 32 | index */
    std::priority_queue<Item, std::vector<Item>, std::greater<Item>> pq;
    auto push = [&](size_t k) {
        pq.push((static_cast<uint64_t>(static_cast<uint32_t>(F[k] + 1)) << 32) | static_cast<uint64_t>(k));
    };
    for (int64_t j = 0; j < N; j++) {
        for (int64_t i = 0; i < N; i++) {
            const size_t k = at(i, j);
            if (sub[k]) {
                F[k] = -1;
                src[k] = 1;
                push(k);
            } else if (i == 0 || j == 0 || i == N - 1 || j == N - 1) {
                F[k] = eF[k];
                src[k] = 2;
                push(k);
            }
        }
    }
    std::vector<int32_t> order;
    order.reserve(NN);
    std::vector<uint8_t> done(NN, 0);
    while (!pq.empty()) {
        const Item it = pq.top();
        pq.pop();
        const auto k = static_cast<size_t>(it & 0xFFFFFFFFu);
        if (done[k]) continue;
        done[k] = 1;
        order.push_back(static_cast<int32_t>(k));
        const int64_t i = static_cast<int64_t>(k) % N, j = static_cast<int64_t>(k) / N;
        for (int o = 0; o < 8; o++) {
            const int64_t a = i + OCT_DX[o], b = j + OCT_DZ[o];
            if (a < 0 || b < 0 || a >= N || b >= N) continue;
            const size_t n = at(a, b);
            if (done[n] || sub[n]) continue;
            const auto eps = static_cast<int32_t>(1 + cellHash(seed, w0i + a, w0j + b, SALT_EPS) % 3);
            const int32_t nf = std::max(eF[n], F[k] + eps);
            if (nf < F[n] || (nf == F[n] && src[k] == 1 && src[n] == 2)) {
                F[n] = nf;
                src[n] = src[k];
                push(n);
            }
        }
    }

    /* 5. steepest-descent receivers on F (integer slope compare, global-id tie-break) */
    std::vector<uint8_t> recv(NN, NONE);
    for (int64_t j = 0; j < N; j++) {
        for (int64_t i = 0; i < N; i++) {
            const size_t k = at(i, j);
            if (sub[k]) continue;
            int best = -1;
            int64_t bd = 0, bl = 1;
            for (int o = 0; o < 8; o++) {
                const int64_t a = i + OCT_DX[o], b = j + OCT_DZ[o];
                if (a < 0 || b < 0 || a >= N || b >= N) continue;
                const int64_t d = static_cast<int64_t>(F[k]) - F[at(a, b)];
                if (d <= 0) continue;
                const int64_t len = (o & 1) ? 1414 : 1000;
                bool take = best < 0 || d * bl > bd * len;
                if (!take && d * bl == bd * len) {   /* tie: the lower global cell (z, then x) */
                    const int64_t bb = j + OCT_DZ[best], ba = i + OCT_DX[best];
                    take = b < bb || (b == bb && a < ba);
                }
                if (take) {
                    best = o;
                    bd = d;
                    bl = len;
                }
            }
            if (best >= 0) recv[k] = static_cast<uint8_t>(best);
        }
    }
    auto recvIdx = [&](size_t k) -> int64_t {
        if (recv[k] == NONE) return -1;
        const int64_t i = static_cast<int64_t>(k) % N + OCT_DX[recv[k]], j = static_cast<int64_t>(k) / N + OCT_DZ[recv[k]];
        return static_cast<int64_t>(at(i, j));
    };

    /* 6. runoff-weighted accumulation, upstream first (reverse flood order: receivers have strictly lower F) */
    std::vector<int64_t> A(NN, 0);
    for (size_t k = 0; k < NN; k++) {
        if (!sub[k]) A[k] = runoff[k];
    }
    for (auto it = order.rbegin(); it != order.rend(); ++it) {
        const auto k = static_cast<size_t>(*it);
        if (sub[k]) continue;
        const int64_t r = recvIdx(k);
        if (r >= 0) A[static_cast<size_t>(r)] += A[k];
    }
    std::vector<uint8_t> river(NN, 0);
    for (size_t k = 0; k < NN; k++) river[k] = (!sub[k] && A[k] >= L.T256) ? 1 : 0;

    /* 7. the river water surface: min over the river path upstream of (node ground - bankDrop), never below the sea:
     * non-increasing downstream by construction (breaching, as EXP-2's monotone beds; no above-sea lakes) */
    std::vector<int32_t> W(NN, 0);
    for (size_t k = 0; k < NN; k++) {
        if (river[k]) W[k] = static_cast<int32_t>(std::llround(8.0 * (static_cast<double>(hS[k]) - P.bankDrop)));
    }
    for (auto it = order.rbegin(); it != order.rend(); ++it) {
        const auto k = static_cast<size_t>(*it);
        if (!river[k]) continue;
        const int64_t r = recvIdx(k);
        if (r >= 0 && river[static_cast<size_t>(r)]) {
            W[static_cast<size_t>(r)] = std::min(W[static_cast<size_t>(r)], W[k]);
        }
    }
    for (size_t k = 0; k < NN; k++) {
        if (river[k]) W[k] = std::max(W[k], 8 * sea);
    }

    /* 8. the stored region: owned cells + halo */
    auto reg = std::make_shared<HydroRegion>();
    const int64_t S = REGION + 2 * L.K;
    reg->ri = ri;
    reg->rj = rj;
    reg->c0i = ri * REGION - REGION / 2 - L.K;
    reg->c0j = rj * REGION - REGION / 2 - L.K;
    reg->side = static_cast<int32_t>(S);
    const auto SS = static_cast<size_t>(S * S);
    reg->flags.assign(SS, 0);
    reg->dirs.assign(SS, static_cast<uint8_t>(NONE | (NONE << 4)));
    reg->water.assign(SS, 0);
    reg->halfWidth.assign(SS, 0);
    reg->depth.assign(SS, 0);
    reg->lakeDist.assign(SS, 0);
    reg->riverNear.assign(SS, 255);
    reg->accLog.assign(SS, 0);
    reg->nodeH.assign(SS, 0);
    const int64_t off = MARGIN - L.K;   /* window index of stored (0, 0) */
    for (int64_t sj = 0; sj < S; sj++) {
        for (int64_t si = 0; si < S; si++) {
            const size_t k = at(si + off, sj + off);
            const auto o = static_cast<size_t>(sj * S + si);
            uint8_t f = 0;
            if (sub[k]) {
                f |= HF_SUB;
                if (grow[k] >= 0) f |= HF_OCEAN;
                else f |= HF_LAKE;
            }
            if (src[k] == 2) {
                f |= HF_BOUNDARY;
                reg->boundaryCells++;
            }
            reg->nodeH[o] = hS[k];
            reg->accLog[o] = static_cast<uint16_t>(
                std::min<long long>(65535, std::llround(2048.0 * std::log2(1.0 + static_cast<double>(A[k]) / 256.0))));
            uint8_t donor = NONE;
            if (river[k]) {
                f |= HF_RIVER;
                const int64_t i = si + off, j = sj + off;
                int64_t bestA = -1;
                for (int d = 0; d < 8; d++) {
                    const int64_t a = i + OCT_DX[d], b = j + OCT_DZ[d];
                    if (a < 0 || b < 0 || a >= N || b >= N) continue;
                    const size_t n = at(a, b);
                    if (!river[n] || recvIdx(n) != static_cast<int64_t>(k)) continue;
                    if (A[n] > bestA) {   /* octants in fixed order: ties keep the first */
                        bestA = A[n];
                        donor = static_cast<uint8_t>(d);
                    }
                }
                if (donor == NONE) f |= HF_SOURCE;
                reg->water[o] = static_cast<int16_t>(std::clamp<int32_t>(W[k], INT16_MIN, INT16_MAX));
                const double lg = std::log2(std::max(1.0, static_cast<double>(A[k]) / static_cast<double>(L.T256)));
                const double hw = std::clamp(P.hwBase + P.hwLog * lg, P.hwMin, P.hwMax);
                const double dp = std::clamp(P.depthBase + P.depthLog * lg, P.depthMin, P.depthMax);
                reg->halfWidth[o] = static_cast<uint8_t>(std::clamp<long long>(std::llround(hw * 16.0), 1, 255));
                reg->depth[o] = static_cast<uint8_t>(std::clamp<long long>(std::llround(dp * 16.0), 16, 255));
            }
            reg->flags[o] = f;
            reg->dirs[o] = static_cast<uint8_t>((recv[k] & 15) | (donor << 4));
            if (f & HF_LAKE) {
                reg->lakeDist[o] = static_cast<uint8_t>(std::min<int64_t>(255, (static_cast<int64_t>(cham[k]) * 4) / 3));
            }
        }
    }
    /* chessboard distance to the nearest river cell (stored area; rivers outside it are beyond any column's reach) */
    {
        auto& rn = reg->riverNear;
        for (size_t o = 0; o < SS; o++) rn[o] = (reg->flags[o] & HF_RIVER) ? 0 : 255;
        auto relax = [&](int64_t si, int64_t sj, int64_t a, int64_t b) {
            if (a < 0 || b < 0 || a >= S || b >= S) return;
            uint8_t& v = rn[static_cast<size_t>(sj * S + si)];
            const uint8_t n = rn[static_cast<size_t>(b * S + a)];
            if (n < 254 && n + 1 < v) v = static_cast<uint8_t>(n + 1);
        };
        for (int64_t sj = 0; sj < S; sj++)
            for (int64_t si = 0; si < S; si++) {
                relax(si, sj, si - 1, sj);
                relax(si, sj, si - 1, sj - 1);
                relax(si, sj, si, sj - 1);
                relax(si, sj, si + 1, sj - 1);
            }
        for (int64_t sj = S - 1; sj >= 0; sj--)
            for (int64_t si = S - 1; si >= 0; si--) {
                relax(si, sj, si + 1, sj);
                relax(si, sj, si + 1, sj + 1);
                relax(si, sj, si, sj + 1);
                relax(si, sj, si - 1, sj + 1);
            }
    }
    const auto t1 = clock::now();
    reg->probeMs = std::chrono::duration<double, std::milli>(tProbe - t0).count();
    reg->buildMs = std::chrono::duration<double, std::milli>(t1 - t0).count();
    return reg;
}

/* A sea-only region (far samples): the full region's sea / lake flags and lake shore distance, cell for cell - no
 * rivers. Window = FAR_REGION + FM cells of margin, stored = the region + FAR_HALO cells (the sea test reads the 8
 * neighbours, the beach test 2 cells around). Pure, like the full region. */
std::shared_ptr<HydroRegion> buildFarRegion(Generator& g, const HydroLattice& L, int64_t ri, int64_t rj) {
    using clock = std::chrono::steady_clock;
    const auto t0 = clock::now();
    const int64_t MARGIN = L.FM;
    const int64_t N = FAR_REGION + 2 * MARGIN;
    const int64_t w0i = ri * FAR_REGION - FAR_REGION / 2 - MARGIN, w0j = rj * FAR_REGION - FAR_REGION / 2 - MARGIN;
    const auto NN = static_cast<size_t>(N * N);
    const int32_t sea = g.cfg.sea;
    const double seedLand = std::min(standardLakeLand(g), SEA_SEED_LAND);
    std::vector<uint8_t> sub(NN), seedSea(NN);
    probeWindow(g, w0i, w0j, N, L.FC, [&](size_t o, const StandardShapeProbe& q) {
        sub[o] = q.h < sea ? 1 : 0;
        seedSea[o] = q.h < sea && q.land < seedLand ? 1 : 0;
    });
    const auto tProbe = clock::now();
    const std::vector<int16_t> grow = growSea(seedSea, sub, N, L.FG);
    const std::vector<int32_t> cham = shoreChamfer(sub, N);

    auto reg = std::make_shared<HydroRegion>();
    reg->ri = ri;
    reg->rj = rj;
    reg->c0i = ri * FAR_REGION - FAR_REGION / 2 - FAR_HALO;
    reg->c0j = rj * FAR_REGION - FAR_REGION / 2 - FAR_HALO;
    const int64_t S = FAR_REGION + 2 * FAR_HALO;
    reg->side = static_cast<int32_t>(S);
    reg->flags.assign(static_cast<size_t>(S * S), 0);
    reg->lakeDist.assign(static_cast<size_t>(S * S), 0);
    const int64_t off = MARGIN - FAR_HALO;   /* window index of stored (0, 0) */
    for (int64_t sj = 0; sj < S; sj++) {
        for (int64_t si = 0; si < S; si++) {
            const auto k = static_cast<size_t>((sj + off) * N + (si + off));
            const auto o = static_cast<size_t>(sj * S + si);
            if (!sub[k]) continue;
            reg->flags[o] = static_cast<uint8_t>(HF_SUB | (grow[k] >= 0 ? HF_OCEAN : HF_LAKE));
            if (grow[k] < 0) {
                reg->lakeDist[o] = static_cast<uint8_t>(std::min<int64_t>(255, (static_cast<int64_t>(cham[k]) * 4) / 3));
            }
        }
    }
    const auto t1 = clock::now();
    reg->probeMs = std::chrono::duration<double, std::milli>(tProbe - t0).count();
    reg->buildMs = std::chrono::duration<double, std::milli>(t1 - t0).count();
    return reg;
}

/* ------------------------------------------------------------------------------------------------ river curves */
namespace {

/* One river cell's curve: cubic Hermite from its node to its receiver's node, 8 chords. */
struct Piece {
    double px[9], pz[9];
    double w0, w1, hw0, hw1, d0, d1;
    double minX, maxX, minZ, maxZ;
};

struct Nearest {
    double d2 = 1e300;
    double t = 0.0;
    int seg = 0;
    const Piece* p = nullptr;
};

/* the curve of river cell (ci, cj) (must be stored with its 2-cell neighbourhood) */
void makePiece(const Generator& g, const HydroLattice& L, const HydroRegion& R, int64_t ci, int64_t cj, Piece& out) {
    const int64_t seed = g.cfg.seed;
    const auto k = static_cast<size_t>(R.index(ci, cj));
    const int ro = R.dirs[k] & 15, uo = R.dirs[k] >> 4;
    const int64_t ri = ci + OCT_DX[ro], rj = cj + OCT_DZ[ro];
    const auto rk = static_cast<size_t>(R.index(ri, rj));
    double x0, z0, x1, z1;
    L.nodeOf(seed, ci, cj, x0, z0);
    L.nodeOf(seed, ri, rj, x1, z1);
    /* tangent at the cell: (receiver - main donor) / 2, the donor = the cell itself at a source */
    double ux = x0, uz = z0;
    if (uo != NONE) L.nodeOf(seed, ci + OCT_DX[uo], cj + OCT_DZ[uo], ux, uz);
    const double m0x = (x1 - ux) * 0.5, m0z = (z1 - uz) * 0.5;
    /* tangent at the receiver: its own (the main stem's: tributaries join tangentially at its node) */
    double m1x = x1 - x0, m1z = z1 - z0;
    const bool rRiver = (R.flags[rk] & HF_RIVER) != 0;
    if (rRiver) {
        const int rro = R.dirs[rk] & 15, ruo = R.dirs[rk] >> 4;
        double ax = x1, az = z1, bx = x1, bz = z1;
        if (rro != NONE) L.nodeOf(seed, ri + OCT_DX[rro], rj + OCT_DZ[rro], bx, bz);
        if (ruo != NONE) L.nodeOf(seed, ri + OCT_DX[ruo], rj + OCT_DZ[ruo], ax, az);
        m1x = (bx - ax) * 0.5;
        m1z = (bz - az) * 0.5;
    }
    for (int s = 0; s <= 8; s++) {
        const double t = s / 8.0, t2 = t * t, t3 = t2 * t;
        const double h00 = 2.0 * t3 - 3.0 * t2 + 1.0, h10 = t3 - 2.0 * t2 + t, h01 = -2.0 * t3 + 3.0 * t2,
                     h11 = t3 - t2;
        out.px[s] = h00 * x0 + h10 * m0x + h01 * x1 + h11 * m1x;
        out.pz[s] = h00 * z0 + h10 * m0z + h01 * z1 + h11 * m1z;
    }
    out.w0 = R.water[k] / 8.0;
    out.w1 = rRiver ? R.water[rk] / 8.0 : static_cast<double>(g.cfg.sea);
    out.hw0 = R.halfWidth[k] / 16.0;
    out.hw1 = rRiver ? R.halfWidth[rk] / 16.0 : out.hw0;
    out.d0 = R.depth[k] / 16.0;
    out.d1 = rRiver ? R.depth[rk] / 16.0 : out.d0;
    out.minX = out.maxX = out.px[0];
    out.minZ = out.maxZ = out.pz[0];
    for (int s = 1; s <= 8; s++) {
        out.minX = std::min(out.minX, out.px[s]);
        out.maxX = std::max(out.maxX, out.px[s]);
        out.minZ = std::min(out.minZ, out.pz[s]);
        out.maxZ = std::max(out.maxZ, out.pz[s]);
    }
}

/* the river cells' curves of cells [ci0, ci1] x [cj0, cj1] (row-major: the canonical order every caller uses) */
void gatherPieces(const Generator& g, const HydroLattice& L, const HydroRegion& R, int64_t ci0, int64_t cj0,
                  int64_t ci1, int64_t cj1, std::vector<Piece>& out) {
    for (int64_t cj = cj0; cj <= cj1; cj++) {
        for (int64_t ci = ci0; ci <= ci1; ci++) {
            if (!(R.flags[static_cast<size_t>(R.index(ci, cj))] & HF_RIVER)) continue;
            out.emplace_back();
            makePiece(g, L, R, ci, cj, out.back());
        }
    }
}

void nearestOn(const Piece& p, double qx, double qz, double reach, Nearest& best) {
    if (qx < p.minX - reach || qx > p.maxX + reach || qz < p.minZ - reach || qz > p.maxZ + reach) return;
    for (int s = 0; s < 8; s++) {
        const double ax = p.px[s], az = p.pz[s];
        const double dx = p.px[s + 1] - ax, dz = p.pz[s + 1] - az;
        const double len2 = dx * dx + dz * dz;
        double u = len2 > 0.0 ? ((qx - ax) * dx + (qz - az) * dz) / len2 : 0.0;
        u = std::max(0.0, std::min(1.0, u));
        const double ex = ax + u * dx - qx, ez = az + u * dz - qz;
        const double d2 = ex * ex + ez * ez;
        if (d2 < best.d2) {
            best.d2 = d2;
            best.t = (s + u) / 8.0;
            best.seg = s;
            best.p = &p;
        }
    }
}

int octantOf(double dx, double dz) {
    const double a = std::atan2(dz, dx) / (3.14159265358979323846 / 4.0);
    return static_cast<int>(((std::lround(a) % 8) + 8) % 8);
}

struct ColumnIO {
    int32_t h, water;
    int biome;
    uint16_t surface;
    float temp;
    int inlandBiome;   /* BaseTile::inlandBiome: the biome where the lattice finds no sea (NO_INLAND_BIOME: none) */
    int8_t flow = -1;
};

/* Is the water of a sub-sea column in cell (ci, cj) the sea? Its cell grew from the sea; a cell whose centre stands
 * above the sea (the column is a pocket at its edge) follows its 8 neighbours: the sea if any of them grew from it. */
bool seaCell(const HydroRegion& R, int64_t ci, int64_t cj, uint8_t cf) {
    if (cf & HF_SUB) return (cf & HF_OCEAN) != 0;
    for (int o = 0; o < 8; o++) {
        const int64_t a = ci + OCT_DX[o], b = cj + OCT_DZ[o];
        if (R.holds(a, b) && (R.flags[static_cast<size_t>(R.index(a, b))] & HF_OCEAN) != 0) return true;
    }
    return false;
}

/* The sub-sea part of the column rule, on a region of `cellBlocks`-block cells (the fine lattice or the sea-only
 * lattice): the lattice decides sea vs lake by connectivity. Water connected to the open sea is ocean (pointwise lakes
 * turn ocean); the rest are lakes (pointwise sea pits take their land's biome, one-block puddles fill in as the
 * pointwise lake rule's do) with EXP-2's bed cap. True = the column is done (still under water). */
bool subSeaRule(const Generator& g, const HydroParams& P, const HydroRegion& R, int64_t cellBlocks, int64_t x,
                int64_t z, ColumnIO& io) {
    const int32_t sea = g.cfg.sea;
    if (io.h >= sea) return false;
    const int64_t ci = floorDiv64(x, cellBlocks), cj = floorDiv64(z, cellBlocks);
    const uint8_t cf = R.flags[static_cast<size_t>(R.index(ci, cj))];
    const bool pointSea = io.inlandBiome != NO_INLAND_BIOME;
    if (seaCell(R, ci, cj, cf)) {
        if (pointSea) return true;
        io.biome = io.temp < T_FREEZING ? SBW_ICE_FIELDS : SBW_OCEAN;
        io.surface = g.surfaceAt(io.biome, x, z, (io.water == NO_WATER ? sea : io.water) - io.h);
        return true;
    }
    if (pointSea) {
        io.biome = io.inlandBiome;
        if (io.h == sea - 1) {   /* a one-block puddle fills in: dry ground at sea level */
            io.h = sea;
            io.water = NO_WATER;
            io.surface = g.surfaceAt(io.biome, x, z, 0);
            return false;
        }
        io.surface = g.surfaceAt(io.biome, x, z, sea - io.h);
    }
    /* shore distance: bilinear over the cell centres (non-lake cells 0) */
    const double cs = static_cast<double>(cellBlocks);
    const double fx = (static_cast<double>(x) + 0.5 - cs * 0.5) / cs;
    const double fz = (static_cast<double>(z) + 0.5 - cs * 0.5) / cs;
    const auto i0 = static_cast<int64_t>(std::floor(fx)), j0 = static_cast<int64_t>(std::floor(fz));
    const double tx = fx - static_cast<double>(i0), tz = fz - static_cast<double>(j0);
    auto ld = [&](int64_t a, int64_t b) {
        return R.holds(a, b) ? R.lakeDist[static_cast<size_t>(R.index(a, b))] / 4.0 : 0.0;
    };
    const double dc = (ld(i0, j0) * (1.0 - tx) + ld(i0 + 1, j0) * tx) * (1.0 - tz)
                      + (ld(i0, j0 + 1) * (1.0 - tx) + ld(i0 + 1, j0 + 1) * tx) * tz;
    const double distM = dc * cs * g.cfg.hmPerBlock;
    const double capM = P.lakeDepthM0 + P.lakeDepthSlope * distM;
    const auto capH = static_cast<int32_t>(std::floor(g.curve.blocks(-capM)));
    if (io.h < capH) {
        io.h = std::min(capH, sea - 1);
        io.surface = g.surfaceAt(io.biome, x, z, sea - io.h);
    }
    return true;
}

/* Beaches stand by the sea only: a dry column of the pointwise beach / frozen-shore band keeps it where a sea cell is
 * within SHORE_REACH cells of its own; elsewhere (lake shores, low land inland) it takes its land's biome. */
constexpr int SHORE_REACH = 2;
void shoreRule(const Generator& g, const HydroRegion& R, int64_t cellBlocks, int64_t x, int64_t z, ColumnIO& io) {
    if (io.h < g.cfg.sea || io.inlandBiome == NO_INLAND_BIOME || io.biome == io.inlandBiome) return;
    const int64_t ci = floorDiv64(x, cellBlocks), cj = floorDiv64(z, cellBlocks);
    for (int64_t b = cj - SHORE_REACH; b <= cj + SHORE_REACH; b++)
        for (int64_t a = ci - SHORE_REACH; a <= ci + SHORE_REACH; a++)
            if (R.holds(a, b) && (R.flags[static_cast<size_t>(R.index(a, b))] & HF_OCEAN) != 0) return;
    io.biome = io.inlandBiome;
    io.surface = g.surfaceAt(io.biome, x, z, (io.water == NO_WATER || io.water <= io.h) ? 0 : io.water - io.h);
}

/* The per-column rule. `pieces`: the curves of every river cell within K1 cells of the column's cell, in canonical
 * order (a superset is fine: curves farther than the reach never win). */
void columnRule(const Generator& g, const HydroLattice& L, const HydroRegion& R, int64_t x, int64_t z,
                const std::vector<Piece>& pieces, ColumnIO& io) {
    const HydroParams& P = L.P;
    if (subSeaRule(g, P, R, L.C, x, z, io)) return;
    shoreRule(g, R, L.C, x, z, io);
    if (pieces.empty()) return;
    /* every curve within reach, each at its own nearest point. Channel = covered by at least one curve: the water is
     * the LOWEST covering curve's surface (a confluence or a crossing never steps the water up), the bed the lowest
     * covering bed. Off the channel: the nearest curve's valley; then the bank rule against the HIGHEST water within
     * levee reach, so a dry column never stands below the water beside it. */
    const double qx = static_cast<double>(x) + 0.5, qz = static_cast<double>(z) + 0.5;
    bool covered = false;
    int32_t water = INT32_MAX, bed = INT32_MAX, bankLevel = INT32_MIN;
    int flow = -1;
    double nearD = 1e300, nearW = 0.0, nearHw = 0.0;
    for (const Piece& p : pieces) {
        Nearest n;
        nearestOn(p, qx, qz, L.reach, n);
        if (n.p == nullptr) continue;
        const double d = std::sqrt(n.d2);
        if (d > L.reach) continue;
        const double t = n.t;
        const double ws = p.w0 + (p.w1 - p.w0) * t;
        const double hw = p.hw0 + (p.hw1 - p.hw0) * t;
        const auto wy = static_cast<int32_t>(std::floor(ws));
        if (d <= hw) {
            const double dp = p.d0 + (p.d1 - p.d0) * t;
            const double f = 1.0 - (d / hw) * (d / hw);
            const auto dc = static_cast<int32_t>(std::max(1.0, std::floor(dp * std::sqrt(std::max(0.0, f)) + 0.5)));
            if (!covered || wy < water) {
                flow = octantOf(p.px[n.seg + 1] - p.px[n.seg], p.pz[n.seg + 1] - p.pz[n.seg]);
            }
            covered = true;
            water = std::min(water, wy);
            bed = std::min(bed, wy - dc);
        } else if (d - hw <= P.levee) {
            bankLevel = std::max(bankLevel, wy);
        }
        if (d < nearD) {
            nearD = d;
            nearW = ws;
            nearHw = hw;
        }
    }
    if (covered) {
        io.h = std::min(io.h, bed);
        io.water = water;
        io.flow = static_cast<int8_t>(flow);
        io.surface = g.surfaceAt(io.biome, x, z, io.water - io.h);
        return;
    }
    if (nearD > L.reach) return;
    const double off = nearD - nearHw;   /* distance beyond the nearest bank */
    if (P.valleyStrength > 0.0 && off <= P.valleyReach * L.inv) {
        const double u = off / L.inv;   /* 1:4 blocks */
        double v;
        if (u <= 8.0) v = P.valley0 + (P.valley8 - P.valley0) * (u / 8.0);
        else if (u <= 32.0) v = P.valley8 + (P.valley32 - P.valley8) * ((u - 8.0) / 24.0);
        else v = P.valley32 + (P.valley128 - P.valley32) * ((u - 32.0) / 96.0);
        const double target = std::floor(nearW) + v * L.inv;
        const double excess = static_cast<double>(io.h) - target;
        if (excess > 0.0) {
            const double fade = P.valleyStrength * (1.0 - smooth01(off / (P.valleyReach * L.inv)));
            io.h -= static_cast<int32_t>(std::floor(std::min(excess * fade, P.valleyMaxCut * L.inv)));
        }
    }
    if (bankLevel != INT32_MIN && io.h < bankLevel) io.h = bankLevel;   /* bank: flush with the water (no walls) */
}

/* cached pieces of the column's neighbourhood for point queries (empty when no river cell is within K1) */
void pointPieces(const Generator& g, const HydroLattice& L, const HydroRegion& R, int64_t ci, int64_t cj,
                 std::vector<Piece>& out) {
    out.clear();
    if (R.riverNear[static_cast<size_t>(R.index(ci, cj))] > L.K1) return;
    gatherPieces(g, L, R, ci - L.K1, cj - L.K1, ci + L.K1, cj + L.K1, out);
}

} // namespace

/* ------------------------------------------------------------------------------------------------ hooks */
void hydroApplyTile(Generator& g, BaseTile& t) {
    if (!hydroOn(g)) return;
    HydroLattice& L = latticeOf(g);
    const int64_t X0 = t.cx * CE, Z0 = t.cz * CE;
    const int64_t ci0 = floorDiv64(X0, L.C), cj0 = floorDiv64(Z0, L.C);
    const int64_t ci1 = floorDiv64(X0 + CE - 1, L.C), cj1 = floorDiv64(Z0 + CE - 1, L.C);
    auto R = regionFor(g, L, regionOfCell(ci0), regionOfCell(cj0));
    if (!R) throw std::runtime_error("hydro region unavailable");
    std::vector<Piece> pieces;
    bool near = false;
    for (int64_t cj = cj0; cj <= cj1 && !near; cj++)
        for (int64_t ci = ci0; ci <= ci1 && !near; ci++) near = R->riverNear[static_cast<size_t>(R->index(ci, cj))] <= L.K1;
    if (near) gatherPieces(g, L, *R, ci0 - L.K1, cj0 - L.K1, ci1 + L.K1, cj1 + L.K1, pieces);
    bool anyRiver = false;
    t.minH = INT32_MAX;
    t.maxH = INT32_MIN;
    t.maxTop = INT32_MIN;
    for (int c = 0; c < COLS; c++) {
        ColumnIO io{t.h[c], t.water[c], t.biome[c], t.surface[c], t.temp[c], t.inlandBiome[c]};
        columnRule(g, L, *R, X0 + (c & 31), Z0 + (c >> 5), pieces, io);
        t.h[c] = io.h;
        t.water[c] = io.water;
        t.biome[c] = static_cast<uint8_t>(io.biome);
        t.surface[c] = io.surface;
        t.riverFlow[c] = io.flow;
        anyRiver = anyRiver || io.flow >= 0;
        t.minH = std::min(t.minH, io.h);
        t.maxH = std::max(t.maxH, io.h);
        t.maxTop = std::max(t.maxTop, std::max(io.h, io.water == NO_WATER ? io.h : io.water));
    }
    if (anyRiver) {   /* river columns carry their flow octant (water layer); no river voids */
        t.rivers = true;
        std::fill_n(t.riverFloor, COLS, INT32_MIN);
        std::fill_n(t.riverRoof, COLS, INT32_MIN);
    }
}

HydroSampleScope::HydroSampleScope(int32_t count, int32_t stride) : prev_(t_mode) {
    if (stride > HYDRO_SEA_MAX_STRIDE) t_mode = MODE_NONE;   /* sparse scans: a region per sample would cost ~0.2 s */
    else t_mode = stride >= HYDRO_FAR_STRIDE || (count == 1 && stride > 1) ? MODE_COARSE : MODE_FULL;
}
HydroSampleScope::~HydroSampleScope() { t_mode = prev_; }
int hydroLastFlow() { return t_lastFlow; }
HydroBypass::HydroBypass() : prev_(t_mode) { t_mode = MODE_NONE; }
HydroBypass::~HydroBypass() { t_mode = prev_; }
HydroCoarseScope::HydroCoarseScope() : prev_(t_mode) { t_mode = MODE_COARSE; }
HydroCoarseScope::~HydroCoarseScope() { t_mode = prev_; }
HydroTileScope::HydroTileScope() : prev_(t_mode) { t_mode = MODE_FULL; }
HydroTileScope::~HydroTileScope() { t_mode = prev_; }

void hydroApplyColumn(Generator& g, int64_t x, int64_t z, int32_t& h, int32_t& water, int& biome, uint16_t& surface,
                      float temp, int inlandBiome) {
    t_lastFlow = -1;
    if (!hydroOn(g) || t_mode == MODE_NONE) return;
    HydroLattice& L = latticeOf(g);
    if (t_mode == MODE_COARSE) {   /* sea vs lake on the sea-only lattice; rivers are invisible at these spacings */
        if (h >= g.cfg.sea && inlandBiome == NO_INLAND_BIOME) return;   /* dry, no sea-dependent biome */
        const int64_t fi = floorDiv64(x, L.FC), fj = floorDiv64(z, L.FC);
        auto F = L.getFar(g, farRegionOfCell(fi), farRegionOfCell(fj));
        if (!F) throw std::runtime_error("hydro sea-only region unavailable");
        ColumnIO io{h, water, biome, surface, temp, inlandBiome};
        if (!subSeaRule(g, L.P, *F, L.FC, x, z, io)) shoreRule(g, *F, L.FC, x, z, io);
        h = io.h;
        water = io.water;
        biome = io.biome;
        surface = io.surface;
        return;
    }
    const int64_t ci = floorDiv64(x, L.C), cj = floorDiv64(z, L.C);
    auto R = regionFor(g, L, regionOfCell(ci), regionOfCell(cj));
    if (!R) throw std::runtime_error("hydro region unavailable");
    thread_local std::vector<Piece> pieces;
    pointPieces(g, L, *R, ci, cj, pieces);
    ColumnIO io{h, water, biome, surface, temp, inlandBiome};
    columnRule(g, L, *R, x, z, pieces, io);
    h = io.h;
    water = io.water;
    biome = io.biome;
    surface = io.surface;
    t_lastFlow = io.flow;
}

HydroColumnInfo hydroColumnInfo(Generator& g, int64_t x, int64_t z) {
    HydroColumnInfo out;
    if (!hydroOn(g)) return out;
    HydroLattice& L = latticeOf(g);
    const int64_t ci = floorDiv64(x, L.C), cj = floorDiv64(z, L.C);
    auto R = regionFor(g, L, regionOfCell(ci), regionOfCell(cj));
    if (!R) return out;
    out.cellX = ci;
    out.cellZ = cj;
    out.cellFlags = R->flags[static_cast<size_t>(R->index(ci, cj))];
    std::vector<Piece> pieces;
    pointPieces(g, L, *R, ci, cj, pieces);
    Nearest best;
    for (const Piece& p : pieces) nearestOn(p, static_cast<double>(x) + 0.5, static_cast<double>(z) + 0.5, L.reach, best);
    if (best.p == nullptr || std::sqrt(best.d2) > L.reach) return out;
    const Piece& p = *best.p;
    out.dist = std::sqrt(best.d2);
    out.waterY = p.w0 + (p.w1 - p.w0) * best.t;
    out.halfWidth = p.hw0 + (p.hw1 - p.hw0) * best.t;
    out.flow = octantOf(p.px[best.seg + 1] - p.px[best.seg], p.pz[best.seg + 1] - p.pz[best.seg]);
    return out;
}

bool hydroCurve(Generator& g, int64_t ci, int64_t cj, double px[9], double pz[9], double& w0, double& w1) {
    if (!hydroOn(g)) return false;
    HydroLattice& L = latticeOf(g);
    auto R = regionFor(g, L, regionOfCell(ci), regionOfCell(cj));
    if (!R || !(R->flags[static_cast<size_t>(R->index(ci, cj))] & HF_RIVER)) return false;
    Piece p;
    makePiece(g, L, *R, ci, cj, p);
    std::copy(p.px, p.px + 9, px);
    std::copy(p.pz, p.pz + 9, pz);
    w0 = p.w0;
    w1 = p.w1;
    return true;
}

void hydroSetEnabledForTests(bool on) { g_enabled.store(on); }

int64_t hydroCellBlocks(const Generator& g) {
    return latticeOf(const_cast<Generator&>(g)).C;
}
int64_t hydroRegionOf(int64_t cell) { return regionOfCell(cell); }
std::shared_ptr<const HydroRegion> hydroRegion(Generator& g, int64_t ri, int64_t rj) {
    if (!hydroOn(g)) return nullptr;
    return latticeOf(g).get(g, ri, rj);
}

} // namespace sbw

/* ------------------------------------------------------------------------------------------------ dev ABI */
/* Distillation / measurement tooling only (terrain_slm.eval.hydro_*): the game never calls these. */
using namespace sbw;

extern "C" {

/* Knobs (HYDRO_PARAM_COUNT doubles, HydroParams order) for lattices made afterwards (a generator makes its lattice on
 * first use); NULL / 0 restores the compiled ones. 0 ok, -1 bad count. */
SBW_API int32_t sbw_dev_hydro_params(const double* values, int32_t count) {
    std::lock_guard<std::mutex> lock(g_devMutex);
    if (values == nullptr || count == 0) {
        g_devParams.reset();
        return 0;
    }
    if (count != HYDRO_PARAM_COUNT) return -1;
    auto p = std::make_shared<HydroParams>();
    std::memcpy(static_cast<void*>(p.get()), values, sizeof(HydroParams));
    g_devParams = std::move(p);
    return 0;
}

/* Make the generator's lattice now, with the knobs set at this moment (sbw_dev_hydro_params), so a tool can set
 * knobs, bind one generator and restore them. 0 ok, -1 not a shape-3 Standard generator. */
SBW_API int32_t sbw_dev_hydro_bind(const cv_generator* gp) {
    if (gp == nullptr || gp->user == nullptr) return -1;
    Generator& g = *static_cast<Generator*>(gp->user);
    if (!hydroOn(g)) return -1;
    (void)latticeOf(g);
    return 0;
}

/* Switch the hydro hooks off (0) / on (1) process-wide (default on; env STONEBREAK_HYDRO=off starts off): for
 * measuring the pure shape. Tiles a generator built before keep what they were built with - switch before creating
 * the generators you measure. Returns the previous state. */
SBW_API int32_t sbw_dev_hydro_enable(int32_t on) {
    return g_enabled.exchange(on != 0) ? 1 : 0;
}

/* The compiled knobs (out: HYDRO_PARAM_COUNT doubles). Returns the count. */
SBW_API int32_t sbw_dev_hydro_defaults(double* out) {
    if (out != nullptr) std::memcpy(out, static_cast<const void*>(&HYDRO_P), sizeof(HydroParams));
    return HYDRO_PARAM_COUNT;
}

/* Point samples [ix * count + iz] at (x0 + ix * stride, z0 + iz * stride): the hooked column (height, water, biome)
 * plus the lattice's view: flow octant (-1 = no river column), distance to the nearest river curve (-1 = none within
 * reach) and the cell's flags. Any output may be NULL. 0 ok, -1 error. */
SBW_API int32_t sbw_dev_hydro_sample(const cv_generator* gp, int64_t x0, int64_t z0, int32_t count, int32_t stride,
                                     int32_t hydro, int32_t* outH, int32_t* outWater, int32_t* outBiome,
                                     int32_t* outFlow, float* outDist, uint8_t* outFlags) {
    if (gp == nullptr || gp->user == nullptr || count <= 0 || stride <= 0) return -1;
    Generator& g = *static_cast<Generator*>(gp->user);
    struct Far {
        int prev;
        explicit Far(bool on) : prev(t_mode) { t_mode = on ? MODE_NONE : MODE_FULL; }
        ~Far() { t_mode = prev; }
    } far(hydro == 0);
    try {
        for (int ix = 0; ix < count; ix++) {
            for (int iz = 0; iz < count; iz++) {
                const auto i = static_cast<size_t>(ix) * static_cast<size_t>(count) + static_cast<size_t>(iz);
                const int64_t x = x0 + static_cast<int64_t>(ix) * stride, z = z0 + static_cast<int64_t>(iz) * stride;
                int32_t h, w;
                int b;
                uint16_t s;
                t_lastFlow = -1;
                standardColumnPoint(g, x, z, h, w, b, s, nullptr, false);
                const int flow = t_lastFlow;
                if (outH) outH[i] = h;
                if (outWater) outWater[i] = w;
                if (outBiome) outBiome[i] = b;
                if (outFlow) outFlow[i] = flow;
                if ((outDist || outFlags) && hydro != 0) {
                    const HydroColumnInfo info = hydroColumnInfo(g, x, z);
                    if (outDist) outDist[i] = static_cast<float>(info.dist);
                    if (outFlags) outFlags[i] = info.cellFlags;
                }
            }
        }
    } catch (const std::exception& e) {
        setError(e.what());
        return -1;
    }
    return 0;
}

/* One region's stored cells (side^2 each, row-major z then x, any NULL): flags, accumulation, water x 8, node height;
 * info[8] = {side, c0i, c0j, cell blocks, boundary cells, build ms, probe ms, bytes}. 0 ok, -1 error. */
SBW_API int32_t sbw_dev_hydro_region(const cv_generator* gp, int64_t ri, int64_t rj, double* info, uint8_t* flags,
                                     float* acc, int32_t* water, int32_t* nodeH) {
    if (gp == nullptr || gp->user == nullptr) return -1;
    Generator& g = *static_cast<Generator*>(gp->user);
    auto R = hydroRegion(g, ri, rj);
    if (!R) return -1;
    if (info) {
        info[0] = R->side;
        info[1] = static_cast<double>(R->c0i);
        info[2] = static_cast<double>(R->c0j);
        info[3] = static_cast<double>(hydroCellBlocks(g));
        info[4] = static_cast<double>(R->boundaryCells);
        info[5] = R->buildMs;
        info[6] = R->probeMs;
        info[7] = static_cast<double>(R->bytes());
    }
    const size_t n = R->flags.size();
    if (flags) std::memcpy(flags, R->flags.data(), n);
    for (size_t i = 0; i < n; i++) {
        if (acc) acc[i] = static_cast<float>(std::exp2(R->accLog[i] / 2048.0) - 1.0);
        if (water) water[i] = R->water[i];
        if (nodeH) nodeH[i] = R->nodeH[i];
    }
    return 0;
}

} // extern "C"
