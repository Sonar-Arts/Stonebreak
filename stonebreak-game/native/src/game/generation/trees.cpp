#include "game/generation/trees.hpp"

#include "game/java.hpp"
#include "java_compat.hpp"

#include <algorithm>
#include <cmath>
#include <cstdlib>
#include <numbers>

namespace stonebreak::trees {

namespace {

constexpr int32_t WORLD_TOP = 640;  // WorldConfiguration.MAX_Y

constexpr int32_t DX[4] = {1, -1, 0, 0};
constexpr int32_t DZ[4] = {0, 0, 1, -1};

int32_t sign(int32_t v) { return (v > 0) - (v < 0); }

int32_t round(double v) {  // Math.round of a double
    const double below = std::floor(v);
    return static_cast<int32_t>(v - below >= 0.5 ? below + 1 : below);
}

// The rolls of the tree at a place. `tag` keeps two species from rolling alike.
JavaRandom random_at(int32_t x, int32_t y, int32_t z, uint64_t tag) {
    const auto wide = [](int32_t v) { return static_cast<uint64_t>(static_cast<int64_t>(v)); };
    return JavaRandom(static_cast<int64_t>((wide(x) * UINT64_C(341873128712)) ^ (wide(z) * UINT64_C(132897987541)) ^
                                           (wide(y) * UINT64_C(2685821657736338717)) ^ tag ^ UINT64_C(0x9E3779B97F4A7C15)));
}

// `count` different sides, in the order they are rolled.
template <class Body>
void sides(JavaRandom& rng, int32_t count, Body&& body) {
    bool used[4] = {};
    for (int32_t n = 0; n < count;) {
        const int32_t side = rng.nextInt(4);
        if (used[side]) continue;
        used[side] = true;
        body(side);
        n++;
    }
}

// ---- Oak --------------------------------------------------------------------------------------------------------------------------------------

class Oak {
public:
    Oak(Shape& out, const BlockNumbers& b, JavaRandom rng) : out_(out), b_(b), rng_(rng) {}

    void make() {
        kind_ = static_cast<Kind>(rng_.nextInt(4));
        switch (kind_) {
            case ROUND: trunk_ = 5, bottom_ = 3, top_ = 6; break;
            case TALL: trunk_ = 6 + rng_.nextInt(2), bottom_ = 4, top_ = 9; break;
            case COMPACT: trunk_ = 3 + rng_.nextInt(2), bottom_ = 2, top_ = 5; break;
            case BIG_BRANCHED: trunk_ = 6 + rng_.nextInt(2), bottom_ = 3, top_ = 8; break;
        }
        for (int32_t y = 0; y < trunk_; y++) out_.put({0, y, 0}, b_.WOOD);
        // A tall one's crown sits a little to one side.
        const int32_t lean_x = kind_ == TALL ? rng_.nextInt(3) - 1 : 0;
        const int32_t lean_z = kind_ == TALL ? rng_.nextInt(3) - 1 : 0;
        canopy(lean_x, lean_z);
        branches();  // after the leaves, so that some of it shows between them
    }

private:
    enum Kind { ROUND, TALL, COMPACT, BIG_BRANCHED };

    void canopy(int32_t cx, int32_t cz) {
        for (int32_t dy = bottom_; dy <= top_; dy++) {
            const float t = static_cast<float>(dy - bottom_) / static_cast<float>(top_ - bottom_);
            const int32_t r = radius(t);
            for (int32_t dx = -r; dx <= r; dx++) {
                for (int32_t dz = -r; dz <= r; dz++) {
                    const int32_t ax = std::abs(dx);
                    const int32_t az = std::abs(dz);
                    if (ax == r && az == r) continue;
                    if (r >= 3 && ax + az >= r + 2) continue;
                    if (cx + dx == 0 && cz + dz == 0 && dy < trunk_) continue;
                    const float gap = ax == r || az == r ? rim_gap() : 0.0f;
                    if (gap > 0 && rng_.nextFloat() < gap) continue;
                    out_.put({cx + dx, dy, cz + dz}, b_.LEAVES);
                }
            }
            if (kind_ == COMPACT && dy == top_) out_.put({cx, dy + 1, cz}, b_.LEAVES);
        }
    }

    int32_t radius(float t) const {
        switch (kind_) {
            case ROUND: return t < 0.85f ? 2 : 1;
            case TALL: return t < 0.5f ? 2 : 1;
            case COMPACT: return t < 0.6f ? 2 : 1;
            case BIG_BRANCHED: return t < 0.25f ? 2 : t < 0.75f ? 3 : t < 0.95f ? 2 : 1;
        }
        return 0;
    }

    float rim_gap() const {
        switch (kind_) {
            case ROUND: return 0.0f;
            case TALL: return 0.20f;
            case COMPACT: return 0.10f;
            case BIG_BRANCHED: return 0.18f;
        }
        return 0.0f;
    }

    void branches() {
        if (kind_ == BIG_BRANCHED) {
            for (int d = 0; d < 4; d++) {
                out_.put({DX[d], trunk_ - 3, DZ[d]}, b_.WOOD);
                out_.put({2 * DX[d], trunk_ - 2, 2 * DZ[d]}, b_.WOOD);
            }
            return;
        }
        sides(rng_, kind_ == TALL ? 3 : 2, [&](int32_t d) { out_.put({DX[d], trunk_ - 2, DZ[d]}, b_.WOOD); });
    }

    Shape& out_;
    const BlockNumbers& b_;
    JavaRandom rng_;
    Kind kind_ = ROUND;
    int32_t trunk_ = 0;
    int32_t bottom_ = 0;  // the lowest and the highest layer of leaves
    int32_t top_ = 0;
};

// ---- Elm --------------------------------------------------------------------------------------------------------------------------------------

class Elm {
public:
    Elm(Shape& out, const BlockNumbers& b, JavaRandom rng) : out_(out), b_(b), rng_(rng) {}

    void make() {
        kind_ = static_cast<Kind>(rng_.nextInt(4));
        switch (kind_) {
            case CLASSIC: trunk_ = 7 + rng_.nextInt(4); break;
            case ASYMMETRIC: trunk_ = 7 + rng_.nextInt(4), lean_ = rng_.nextInt(4); break;
            case CROWN: trunk_ = 9 + rng_.nextInt(3); break;
            case WINDSWEPT: trunk_ = 8 + rng_.nextInt(3), lower_ = 3, upper_ = 2, lean_ = rng_.nextInt(4); break;
        }
        for (int32_t y = 0; y < trunk_; y++) log(0, y, 0);
        branches(trunk_ - 3);
        lower_canopy();
        upper_canopy();
        // After the leaves, so that some of it shows between them.
        sides(rng_, 1 + rng_.nextInt(2), [&](int32_t d) { log(DX[d], trunk_, DZ[d]); });
        // The trunk goes on inside the crown, where nobody sees it: without it the leaves at the top would be too far from a log to stay.
        for (int32_t y = trunk_; y <= trunk_ + CORE_TOP; y++) log(0, y, 0);
        for (int32_t dx = -1; dx <= 1; dx++) {
            for (int32_t dz = -1; dz <= 1; dz++) {
                if (dx == 0 || dz == 0) leaf(dx, trunk_ + 6, dz);
            }
        }
    }

private:
    enum Kind { CLASSIC, ASYMMETRIC, CROWN, WINDSWEPT };
    static constexpr int32_t CORE_TOP = 3;

    void log(int32_t x, int32_t y, int32_t z) { out_.put({x, y, z}, b_.ELM_WOOD_LOG); }
    void leaf(int32_t x, int32_t y, int32_t z) { out_.put({x, y, z}, b_.ELM_LEAVES); }

    void branches(int32_t level) {
        switch (kind_) {
            case CLASSIC:
                for (int32_t y = level; y < level + 3; y++) {
                    for (int d = 0; d < 4; d++) log(DX[d], y, DZ[d]);
                    if (y != level + 1) continue;
                    log(1, y, 1);
                    log(1, y, -1);
                    log(-1, y, 1);
                    log(-1, y, -1);
                }
                break;
            case ASYMMETRIC: {
                bool has[4] = {};
                sides(rng_, 2 + rng_.nextInt(2), [&](int32_t d) { has[d] = true; });
                for (int32_t y = level; y < level + 3; y++) {
                    for (int d = 0; d < 4; d++) {
                        if (has[d]) log(DX[d], y, DZ[d]);
                    }
                }
                break;
            }
            case CROWN: sides(rng_, 2 + rng_.nextInt(2), [&](int32_t d) { log(DX[d], level + 2, DZ[d]); }); break;
            case WINDSWEPT: {
                const int32_t x = DX[lean_];
                const int32_t z = DZ[lean_];
                log(x, level, z);
                log(2 * x, level + 1, 2 * z);
                log(2 * x, level + 2, 2 * z);
                log(-z, level + 1, x);  // one across, against it
                break;
            }
        }
    }

    void lower_canopy() {
        const int32_t r = lower_;
        for (int32_t dy = trunk_ - 1; dy <= trunk_ + 2; dy++) {
            for (int32_t dx = -r; dx <= r; dx++) {
                for (int32_t dz = -r; dz <= r; dz++) {
                    const float distance = far(dx, dz);
                    if (distance > static_cast<float>(r) * 0.9f) continue;
                    if (dx == 0 && dz == 0 && dy < trunk_ + 1) continue;
                    if (!thinned(dx, dz, distance > static_cast<float>(r) * 0.7f)) leaf(dx, dy, dz);
                }
            }
        }
    }

    void upper_canopy() {
        const int32_t r = upper_;
        for (int32_t dy = trunk_ + 3; dy <= trunk_ + 5; dy++) {
            for (int32_t dx = -r; dx <= r; dx++) {
                for (int32_t dz = -r; dz <= r; dz++) {
                    if (far(dx, dz) > static_cast<float>(r) * 0.8f) continue;
                    // The middle carries the rest and is never thinned, but it is rolled for.
                    const bool thin = rng_.nextFloat() < 0.20f;
                    if (!thin || (dx == 0 && dz == 0)) leaf(dx, dy, dz);
                }
            }
        }
    }

    static float far(int32_t dx, int32_t dz) { return static_cast<float>(std::sqrt(static_cast<double>(dx * dx + dz * dz))); }

    bool thinned(int32_t dx, int32_t dz, bool rim) {
        const int32_t side = kind_ == ASYMMETRIC || kind_ == WINDSWEPT ? sign(dx * DX[lean_] + dz * DZ[lean_]) : 0;
        switch (kind_) {
            case CLASSIC: return rim && rng_.nextFloat() < 0.30f;
            case CROWN: return rim && rng_.nextFloat() < 0.18f;
            case ASYMMETRIC:
                if (side < 0) return rng_.nextFloat() < 0.55f;
                return rim && rng_.nextFloat() < (side > 0 ? 0.20f : 0.30f);
            case WINDSWEPT:
                if (side < 0) return rng_.nextFloat() < 0.65f;
                return rim && rng_.nextFloat() < (side > 0 ? 0.15f : 0.35f);
        }
        return false;
    }

    Shape& out_;
    const BlockNumbers& b_;
    JavaRandom rng_;
    Kind kind_ = CLASSIC;
    int32_t trunk_ = 0;
    int32_t lower_ = 4;  // the radius of the lower and the upper crown
    int32_t upper_ = 3;
    int32_t lean_ = 0;  // a side; only of the two kinds that have one
};

// ---- Pine -------------------------------------------------------------------------------------------------------------------------------------

class Pine {
public:
    Pine(Shape& out, const BlockNumbers& b, JavaRandom rng) : out_(out), b_(b), rng_(rng) {}

    void make() {
        kind_ = static_cast<Kind>(rng_.nextInt(4));
        int32_t trunk = 0;
        int32_t start = 0;  // of the needles
        switch (kind_) {
            case CLASSIC: trunk = 7 + rng_.nextInt(2), start = 2; break;
            case SLENDER: trunk = 9 + rng_.nextInt(3), start = 4; break;
            case BUSHY: trunk = 6 + rng_.nextInt(2), start = 2; break;
            case WISPY: trunk = 8 + rng_.nextInt(3), start = 3; break;
        }
        for (int32_t y = 0; y < trunk; y++) out_.put({0, y, 0}, b_.PINE);
        const int32_t layers = trunk + 2 - start;
        for (int32_t i = 0; i < layers; i++) ring(start + i, radius(i, layers), start + i < trunk);
        out_.put({0, trunk + 2, 0}, b_.PINE_LEAVES);
    }

private:
    enum Kind { CLASSIC, SLENDER, BUSHY, WISPY };

    int32_t radius(int32_t i, int32_t layers) const {
        const float t = static_cast<float>(i) / static_cast<float>(layers - 1);
        int32_t r = 0;
        switch (kind_) {
            case SLENDER: return i >= layers - 2 ? 0 : (i & 1) == 0 ? 1 : 2;
            case BUSHY: return t < 0.75f ? 2 : t < 0.95f ? 1 : 0;
            case WISPY: r = t < 0.35f ? 2 : t < 0.85f ? 1 : 0; break;
            case CLASSIC: r = t < 0.30f ? 2 : t < 0.85f ? 1 : 0; break;
        }
        // Every other wide layer is pinched, which makes the steps.
        return (i & 1) == 1 && r > 1 ? r - 1 : r;
    }

    void ring(int32_t y, int32_t r, bool trunk) {
        for (int32_t dx = -r; dx <= r; dx++) {
            for (int32_t dz = -r; dz <= r; dz++) {
                const int32_t ax = std::abs(dx);
                const int32_t az = std::abs(dz);
                if (r > 0 && ax == r && az == r) continue;
                if (dx == 0 && dz == 0 && trunk) continue;
                const float gap = gap_at(ax, az, r);
                if (gap > 0 && rng_.nextFloat() < gap) continue;
                out_.put({dx, y, dz}, b_.PINE_LEAVES);
            }
        }
    }

    float gap_at(int32_t ax, int32_t az, int32_t r) const {
        if (r == 0) return 0.0f;
        switch (kind_) {
            case WISPY: return ax + az >= r + 1 ? 0.45f : 0.10f;
            case CLASSIC: return ax == r || az == r ? 0.18f : 0.0f;
            case SLENDER: return ax + az >= r + 1 ? 0.30f : 0.0f;
            case BUSHY: return ax == r && az == r - 1 ? 0.15f : 0.0f;
        }
        return 0.0f;
    }

    Shape& out_;
    const BlockNumbers& b_;
    JavaRandom rng_;
    Kind kind_ = CLASSIC;
};

// ---- Cypress ----------------------------------------------------------------------------------------------------------------------------------

class Cypress {
public:
    Cypress(Shape& out, const BlockNumbers& b, JavaRandom rng) : out_(out), b_(b), rng_(rng) {}

    void make() {
        const int32_t roll = rng_.nextInt(100);
        const Size& size = SIZES[roll < 35 ? 0 : roll < 80 ? 1 : 2];
        const bool is_small = &size == &SIZES[0];
        const int32_t trunk = size.trunk + rng_.nextInt(size.trunk_more);
        const int32_t bottom = trunk - round(trunk * 0.65);
        const int32_t top = trunk - 3;
        // No more tiers than stay apart.
        const int32_t tiers = std::min(size.tiers + rng_.nextInt(size.tiers_more), (top - bottom) / TIER_SPACING + 1);

        // Leaves first: no pad ever takes the place of a log.
        double angle = rng_.nextDouble() * std::numbers::pi * 2;
        std::vector<Cell> tips;
        for (int32_t i = 0; i < tiers; i++) {
            const float t = tiers == 1 ? 0.0f : static_cast<float>(i) / static_cast<float>(tiers - 1);
            const int32_t y = bottom + java::round(t * static_cast<float>(top - bottom));
            const int32_t length = std::max(1, java::round(static_cast<float>(size.branch) * (1.0f - 0.5f * t)));
            const int32_t radius = std::max(2, java::round(static_cast<float>(PAD_RADIUS) - t * 2.0f)) - (is_small ? 1 : 0);
            const Cell tip{round(std::cos(angle) * length), y, round(std::sin(angle) * length)};
            tips.push_back(tip);
            const int32_t pad = std::max(2, radius);
            disc(tip.x, tip.y, tip.z, pad);
            disc(tip.x, tip.y + 1, tip.z, pad - 1);
            angle += std::numbers::pi * (0.55 + rng_.nextDouble() * 0.35);
        }
        disc(0, trunk - 1, 0, 2);
        disc(0, trunk, 0, 1);
        out_.put({0, trunk + 1, 0}, b_.CYPRESS_LEAVES);

        for (int32_t y = 0; y < size.flare; y++) {
            for (int d = 0; d < 4; d++) log(DX[d], y, DZ[d]);
        }
        for (int32_t y = 0; y < trunk; y++) log(0, y, 0);
        for (const Cell& tip : tips) branch(tip);
    }

private:
    struct Size {
        int32_t trunk, trunk_more, tiers, tiers_more, flare, branch;
    };
    static constexpr Size SIZES[3] = {{10, 4, 2, 2, 1, 2}, {14, 5, 3, 2, 2, 3}, {19, 6, 4, 2, 3, 3}};
    static constexpr int32_t PAD_RADIUS = 4;
    static constexpr int32_t TIER_SPACING = 3;  // a pad is two thick

    void log(int32_t x, int32_t y, int32_t z) { out_.put({x, y, z}, b_.CYPRESS_LOG); }

    // From the trunk to the tip, side by side.
    void branch(const Cell& tip) {
        int32_t x = 0;
        int32_t z = 0;
        while (x != tip.x || z != tip.z) {
            if (std::abs(tip.x - x) >= std::abs(tip.z - z)) {
                x += sign(tip.x - x);
            } else {
                z += sign(tip.z - z);
            }
            log(x, tip.y, z);
        }
    }

    void disc(int32_t cx, int32_t y, int32_t cz, int32_t r) {
        const double limit = (r + 0.3) * (r + 0.3);
        for (int32_t dx = -r; dx <= r; dx++) {
            for (int32_t dz = -r; dz <= r; dz++) {
                const double d2 = dx * dx + dz * dz;
                if (d2 > limit) continue;
                if (d2 > (r - 0.7) * (r - 0.7) && rng_.nextFloat() < 0.35f) continue;  // a ragged edge
                out_.put({cx + dx, y, cz + dz}, b_.CYPRESS_LEAVES);
            }
        }
    }

    Shape& out_;
    const BlockNumbers& b_;
    JavaRandom rng_;
};

// ---- Dry oak ----------------------------------------------------------------------------------------------------------------------------------

// A kinked trunk over a few roots, crooked limbs from its upper third that rise, run level and hang at the end, leaves along all of it.
class DryOak {
public:
    DryOak(Shape& out, const BlockNumbers& b, JavaRandom rng) : out_(out), b_(b), rng_(rng) {}

    void make() {
        const bool big = rng_.nextInt(3) != 0;
        const int32_t trunk = big ? 6 + rng_.nextInt(2) : 4 + rng_.nextInt(2);
        reach_ = big ? 6 : 4;

        std::vector<Cell> middle(static_cast<size_t>(trunk));  // the trunk's cell at each height
        int32_t x = 0;
        int32_t z = 0;
        int32_t d = rng_.nextInt(4);
        for (int32_t y = 0; y < trunk; y++) {
            log(x, y, z);
            if (y >= 2 && y < trunk - 1 && rng_.nextFloat() < 0.4f) {
                const int32_t nx = x + AROUND_X[d];
                const int32_t nz = z + AROUND_Z[d];
                if (std::abs(nx) <= 1 && std::abs(nz) <= 1) {
                    x = nx;
                    z = nz;
                    log(x, y, z);
                }
                d = (d + (rng_.nextInt(2) == 0 ? 1 : 3)) & 3;
            }
            middle[static_cast<size_t>(y)] = {x, y, z};
        }

        for (int k = 0; k < 4; k++) {
            if (rng_.nextFloat() >= (big ? 0.6f : 0.3f)) continue;
            log(AROUND_X[k], 0, AROUND_Z[k]);
            if (big && rng_.nextFloat() < 0.3f) log(2 * AROUND_X[k], 0, 2 * AROUND_Z[k]);
        }

        const int32_t limbs = big ? 3 + rng_.nextInt(2) : 2 + rng_.nextInt(2);
        const int32_t first = rng_.nextInt(16);
        for (int32_t i = 0; i < limbs; i++) {
            const int32_t dir = (first + i * 16 / limbs + rng_.nextInt(3) - 1) & 15;
            const int32_t y = trunk - 1 - rng_.nextInt(big ? 3 : 2);
            const int32_t length = big ? 4 + rng_.nextInt(2) : 3 + rng_.nextInt(2);
            branch(middle[static_cast<size_t>(y)], dir, length, LIMB);
        }
        const Cell tip = branch(middle.back(), rng_.nextInt(16), big ? 2 : 1, LEADER);

        // Never quite bare.
        if (!out_.has(b_.DRY_OAK_LEAVES)) {
            leaf(tip.x, tip.y + 1, tip.z);
            for (int k = 0; k < 4 && !out_.has(b_.DRY_OAK_LEAVES); k++) leaf(tip.x + AROUND_X[k], tip.y, tip.z + AROUND_Z[k]);
        }
    }

private:
    enum Kind { LIMB, TWIG, LEADER };
    static constexpr int32_t TOP = 12;  // of the leaves; branches stop one below
    static constexpr int32_t AROUND_X[4] = {1, 0, -1, 0};
    static constexpr int32_t AROUND_Z[4] = {0, 1, 0, -1};
    // cos(k * 22.5 deg), and sin(k) is COS[(k + 12) & 15]: written out, so that every library adds the same.
    static constexpr double COS[16] = {1.0, 0.9238795325112867,  0.7071067811865476,  0.3826834323650898,  0.0, -0.3826834323650898, -0.7071067811865476, -0.9238795325112867,
                                       -1.0, -0.9238795325112867, -0.7071067811865476, -0.3826834323650898, 0.0, 0.3826834323650898,  0.7071067811865476,  0.9238795325112867};

    Cell branch(Cell at, int32_t dir, int32_t length, Kind kind) {
        double px = at.x + 0.5;
        double pz = at.z + 0.5;
        bool drooped = false;
        for (int32_t s = 0; s < length; s++) {
            dir = (dir + rng_.nextInt(3) - 1) & 15;
            int32_t rise = 0;
            if (kind == LEADER) {
                rise = 1;
            } else if (s == length - 1) {
                rise = -1;
            } else {
                rise = rng_.nextFloat() < (s < (length + 1) / 2 ? 0.55f : 0.15f) ? 1 : 0;
            }
            Cell next = at;
            if (kind != LEADER || rng_.nextFloat() < 0.4f) {
                px += COS[dir];
                pz += COS[(dir + 12) & 15];
                next.x = static_cast<int32_t>(std::floor(px));
                next.z = static_cast<int32_t>(std::floor(pz));
            }
            if (std::abs(next.x) > reach_ || std::abs(next.z) > reach_) break;
            next.y = std::max(2, std::min(TOP - 1, at.y + rise));
            drooped = next.y < at.y;
            connect(at, next);
            at = next;
            if (kind == LIMB && s == length / 2 && rng_.nextFloat() < 0.4f) {
                const int32_t side = rng_.nextInt(2) == 0 ? 1 : -1;
                branch(at, (dir + side * (2 + rng_.nextInt(2))) & 15, 2, TWIG);
            }
        }
        if (kind != LEADER && !drooped && at.y > 2) {  // cut short: the tip hangs all the same
            at.y--;
            branch_log(at);
        }
        tuft(at);
        return at;
    }

    // Up first when it climbs, else to the side first.
    void connect(Cell at, const Cell& to) {
        while (at.y < to.y) at.y++, branch_log(at);
        while (at.x != to.x) at.x += sign(to.x - at.x), branch_log(at);
        while (at.z != to.z) at.z += sign(to.z - at.z), branch_log(at);
        while (at.y != to.y) at.y += sign(to.y - at.y), branch_log(at);
    }

    void branch_log(const Cell& c) {
        log(c.x, c.y, c.z);
        if (rng_.nextFloat() < 0.75f) leaf(c.x, c.y + 1, c.z);
        for (int k = 0; k < 4; k++) {
            if (rng_.nextFloat() < 0.4f) leaf(c.x + AROUND_X[k], c.y, c.z + AROUND_Z[k]);
        }
        if (rng_.nextFloat() < 0.2f) leaf(c.x, c.y - 1, c.z);
    }

    void tuft(const Cell& c) {
        if (rng_.nextFloat() < 0.9f) leaf(c.x, c.y + 1, c.z);
        bool side[4] = {};
        for (int k = 0; k < 4; k++) {
            side[k] = rng_.nextFloat() < 0.8f;
            if (side[k]) leaf(c.x + AROUND_X[k], c.y, c.z + AROUND_Z[k]);
        }
        for (int k = 0; k < 4; k++) {
            const int n = (k + 1) & 3;
            if (rng_.nextFloat() < 0.55f && side[k]) leaf(c.x + AROUND_X[k] + AROUND_X[n], c.y, c.z + AROUND_Z[k] + AROUND_Z[n]);
        }
        for (int k = 0; k < 4; k++) {
            if (rng_.nextFloat() < 0.55f && side[k]) leaf(c.x + AROUND_X[k], c.y + 1, c.z + AROUND_Z[k]);
        }
    }

    void log(int32_t x, int32_t y, int32_t z) { out_.put({x, y, z}, b_.DRY_OAK_LOG); }
    void leaf(int32_t x, int32_t y, int32_t z) {
        constexpr int32_t reach = extent(Species::DRY_OAK).reach;
        if (y <= TOP && std::abs(x) <= reach && std::abs(z) <= reach) out_.put_if_absent({x, y, z}, b_.DRY_OAK_LEAVES);
    }

    Shape& out_;
    const BlockNumbers& b_;
    JavaRandom rng_;
    int32_t reach_ = 0;
};

}  // namespace

// ---- A shape --------------------------------------------------------------------------------------------------------------------------------

size_t Shape::Hash::operator()(const Cell& c) const {
    const auto part = [](int32_t v) { return static_cast<uint64_t>(static_cast<uint32_t>(v)); };
    return static_cast<size_t>(splitmix64Finalize(part(c.x) | part(c.z) << 32) ^ part(c.y) * UINT64_C(0x9E3779B97F4A7C15));
}

void Shape::put(Cell at, int32_t block) {
    const auto [it, fresh] = index_.try_emplace(at, cells_.size());
    if (fresh) {
        cells_.push_back({at, block});
    } else {
        cells_[it->second].block = block;
    }
}

void Shape::put_if_absent(Cell at, int32_t block) {
    if (index_.try_emplace(at, cells_.size()).second) cells_.push_back({at, block});
}

const int32_t* Shape::find(Cell at) const {
    const auto it = index_.find(at);
    return it == index_.end() ? nullptr : &cells_[it->second].block;
}

bool Shape::has(int32_t block) const {
    return std::ranges::any_of(cells_, [&](const Entry& e) { return e.block == block; });
}

std::vector<char> Shape::anchored(const Content& content) const {
    std::vector<char> reached(cells_.size(), 0);
    std::vector<char> spreads(cells_.size(), 0);  // leaves and logs
    std::vector<size_t> front;
    for (size_t i = 0; i < cells_.size(); i++) {
        const uint32_t rules = content.rules(cells_[i].block);
        spreads[i] = (rules & (SBG_LEAVES | SBG_LOG)) != 0;
        if ((rules & SBG_LOG) != 0) {
            reached[i] = 1;
            front.push_back(i);
        }
    }
    for (int32_t depth = 0; depth < ANCHOR_REACH && !front.empty(); depth++) {
        std::vector<size_t> next;
        for (const size_t i : front) {
            const Cell& c = cells_[i].at;
            for (const Cell& d : BESIDE) {
                const auto it = index_.find({c.x + d.x, c.y + d.y, c.z + d.z});
                if (it == index_.end() || spreads[it->second] == 0 || reached[it->second] != 0) continue;
                reached[it->second] = 1;
                next.push_back(it->second);
            }
        }
        front = std::move(next);
    }
    return reached;
}

Shape grow(const Content& content, Species species, int32_t x, int32_t y, int32_t z) {
    if (y + extent(species).height >= WORLD_TOP) return {};
    const BlockNumbers& b = content.blocks;
    Shape raw;
    switch (species) {
        case Species::OAK: Oak(raw, b, random_at(x, y, z, UINT64_C(0xA5A5A5A5C3C3C3C3))).make(); break;
        case Species::ELM: Elm(raw, b, random_at(x, y, z, UINT64_C(0x5EED1E1F5EED1E1F))).make(); break;
        case Species::PINE: Pine(raw, b, random_at(x, y, z, UINT64_C(0xC0FFEEC0FFEEC0FF))).make(); break;
        case Species::CYPRESS: Cypress(raw, b, random_at(x, y, z, UINT64_C(0xC1A55C1A55C1A55C))).make(); break;
        case Species::DRY_OAK: DryOak(raw, b, random_at(x, y, z, UINT64_C(0xD2A0A4E7B16C0F5E))).make(); break;
        default: throw Error("no tree of that kind");
    }
    Shape out;
    raw.flush_anchored(content, [&](const Cell& c, int32_t block) { out.put(c, block); });
    return out;
}

}  // namespace stonebreak::trees
