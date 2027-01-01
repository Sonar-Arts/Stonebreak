#include "game/world/leaves.hpp"

#include "game/java.hpp"
#include "game/world/world.hpp"

#include <algorithm>
#include <array>
#include <cstdlib>
#include <unordered_set>

namespace stonebreak {

namespace {

constexpr int32_t kReach = 6;
constexpr int32_t kMostCells = 8192;     // of one walk; a crown of radius 12 has about 2500
constexpr int32_t kLookDelay = 3;        // ticks from a change to a look
constexpr int32_t kFallDelay = 8;
constexpr int32_t kFallSpread = 24;      // and up to so many more, by the leaf's place
constexpr int32_t kLooks = 4;            // in a tick
constexpr int32_t kFalls = 12;
constexpr size_t kMostLogs = 24;         // from each of which a walk begins; with more, distance has to do
constexpr int64_t kScanNanos = 2'000'000;

}  // namespace

void Leaves::advance(int32_t ticks) {
    for (int32_t i = 0; i < ticks; i++) {
        now_++;
        scans_.run(kScanNanos, [&] { return world_.nanos(); }, [&](const CubePos& c) { look_through(c); });
        for (int32_t n = 0; n < kLooks; n++) {
            const auto next = looks_.take(now_);
            if (!next) break;
            look(*next);
        }
        for (int32_t n = 0; n < kFalls; n++) {
            const auto next = falls_.take(now_);
            if (!next) break;
            fall(*next);
        }
    }
}

void Leaves::changed(const Pos& p, int32_t before, int32_t now) {
    const uint32_t was = world_.rules(before), is = world_.rules(now);
    // A log for a log and a leaf for a leaf hold as much as before.
    if ((was & SBG_LOG) != 0) {
        if ((is & SBG_LOG) == 0) looks_.add(p, now_ + kLookDelay);
    } else if ((was & SBG_LEAVES) != 0) {
        if ((is & SBG_LEAVES) == 0) looks_.add(p, now_ + kLookDelay);
    } else if ((is & SBG_LEAVES) != 0) {
        looks_.add(p, now_ + kLookDelay);
    }
}

void Leaves::gone(const CubePos& c) {
    scans_.forget(c);
    looks_.forget(c);
    falls_.forget(c);
}

bool Leaves::placed(const Pos& p) const { return world_.own_state(p) == Text(kPlacedLeaf); }

// Leaves that reach no log inside the cube are looked at; most of those have their trunk in the next one, which the look finds.
void Leaves::look_through(const CubePos& c) {
    cv_world* voxels = world_.voxels();
    uint16_t only = 0;
    const int32_t uniform = cv_cube_uniform(voxels, c.x, c.y, c.z, &only);
    if (uniform < 0 || (uniform == 1 && (world_.rules(only) & (SBG_LEAVES | SBG_LOG)) == 0)) return;
    ids_.resize(CV_CUBE_CELLS);
    if (cv_cube_read_ids(voxels, c.x, c.y, c.z, ids_.data()) != CV_OK) return;
    enum : char { kOther = 0, kTree = 1, kHeld = 2 };
    std::array<char, CV_CUBE_CELLS> what{};
    std::vector<uint32_t> crown, edge, next;
    uint16_t last = ids_[0];
    uint32_t rules = world_.rules(last);
    for (uint32_t cell = 0; cell < CV_CUBE_CELLS; cell++) {
        if (ids_[cell] != last) rules = world_.rules(last = ids_[cell]);
        if ((rules & SBG_LEAVES) != 0) {
            what[cell] = kTree;
            crown.push_back(cell);
        } else if ((rules & SBG_LOG) != 0) {
            what[cell] = kHeld;
            edge.push_back(cell);
        }
    }
    if (crown.empty()) return;
    for (int32_t step = 0; step < kReach && !edge.empty(); step++) {
        next.clear();
        const auto enter = [&](uint32_t cell) {
            if (what[cell] != kTree) return;
            what[cell] = kHeld;
            next.push_back(cell);
        };
        for (const uint32_t cell : edge) {
            const uint32_t x = cell & 31, z = (cell >> 5) & 31, y = cell >> 10;
            if (x < 31) enter(cell + 1);
            if (x > 0) enter(cell - 1);
            if (y < 31) enter(cell + 1024);
            if (y > 0) enter(cell - 1024);
            if (z < 31) enter(cell + 32);
            if (z > 0) enter(cell - 32);
        }
        edge.swap(next);
    }
    for (const uint32_t cell : crown) {
        if (what[cell] == kTree) looks_.add(Pos::in(c, cell), now_ + kLookDelay);
    }
}

std::span<const cn_flood_cell> Leaves::flood(const Pos& from, int32_t steps) {
    cp_world* physics = world_.physics();
    if (physics == nullptr) return {};
    cells_.resize(kMostCells);
    const cn_flood_query q{from.x, from.y, from.z, steps, kMostCells, SBG_BODY_LEAVES | SBG_BODY_LOG, 0, world_.min_y(), world_.max_y()};
    const int32_t n = cn_flood(physics, &q, cells_.data(), kMostCells);
    if (n < 0) throw Error(std::string("cn_flood: ") + cn_last_error());
    return std::span(cells_).first(static_cast<size_t>(std::min(n, kMostCells)));
}

void Leaves::let_fall(const Pos& p) {
    if (placed(p)) return;
    const uint64_t h = position_hash(p.x, p.y, p.z);
    falls_.add(p, now_ + kFallDelay + java::floor_mod(static_cast<int32_t>(static_cast<uint32_t>(h ^ (h >> 32))), kFallSpread + 1));
}

// The leaves a changed cell reaches may have hung by it. Whatever log still holds one of them is at most twice as far away as they are.
void Leaves::look(const Pos& p) {
    const auto pick = [&](const Pos& from, int32_t steps, uint32_t category) {
        std::vector<Pos> out;
        for (const cn_flood_cell& c : flood(from, steps)) {
            if ((c.category & category) != 0) out.push_back({c.x, c.y, c.z});
        }
        return out;
    };
    const std::vector<Pos> leaves = pick(p, kReach, SBG_BODY_LEAVES);
    if (leaves.empty()) return;
    const std::vector<Pos> logs = pick(p, 2 * kReach, SBG_BODY_LOG);
    std::unordered_set<Pos, PositionHash> held;
    if (logs.size() <= kMostLogs) {
        for (const Pos& log : logs) {
            for (const Pos& leaf : pick(log, kReach, SBG_BODY_LEAVES)) held.insert(leaf);
        }
    } else {
        // In a thick wood that would be too many walks. Distance alone may keep a leaf too long, but never drops one that is held.
        for (const Pos& leaf : leaves) {
            const auto near = [&](const Pos& log) { return std::abs(leaf.x - log.x) + std::abs(leaf.y - log.y) + std::abs(leaf.z - log.z) <= kReach; };
            if (std::ranges::any_of(logs, near)) held.insert(leaf);
        }
    }
    for (const Pos& leaf : leaves) {
        if (!held.contains(leaf)) let_fall(leaf);
    }
}

// Its time has come, unless something holds it again. What is not loaded reads as air, so nothing falls until all that could hold it is known; when
// the rest comes, that cube is looked through.
void Leaves::fall(const Pos& p) {
    if (!world_.known(p)) return;
    const Pos low{p.x - kReach, std::max(world_.min_y(), p.y - kReach), p.z - kReach};
    const Pos high{p.x + kReach, std::min(world_.max_y() - 1, p.y + kReach), p.z + kReach};
    if (!world_.known(low, high)) return;
    if ((world_.rules(world_.block(p)) & SBG_LEAVES) == 0 || placed(p)) return;
    if (std::ranges::any_of(flood(p, kReach), [](const cn_flood_cell& c) { return (c.category & SBG_BODY_LOG) != 0; })) return;
    if (world_.loaded(p)) world_.set_simulated(p, world_.blocks().AIR);
    looks_.add(p, now_ + kLookDelay);
}

}  // namespace stonebreak
