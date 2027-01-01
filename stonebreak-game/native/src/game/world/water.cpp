#include "game/world/water.hpp"

#include "game/world/plants.hpp"
#include "game/world/world.hpp"

#include <algorithm>
#include <limits>

namespace stonebreak {

namespace {

constexpr int32_t kUpdates = 256;              // in a tick, at most
constexpr int64_t kScanNanos = 3'000'000;      // for looking through new cubes, in a tick
constexpr int32_t kHoleRange = 4;
constexpr int32_t kFar = std::numeric_limits<int32_t>::max();
constexpr int32_t kAround[4][2] = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

int32_t strength(int32_t water) { return water == SBG_WATER_FALLING ? 0 : water; }

}  // namespace

void Water::advance(int32_t ticks) {
    for (int32_t i = 0; i < ticks; i++) {
        now_++;
        scans_.run(kScanNanos, [&] { return world_.nanos(); }, [&](const CubePos& c) { look_through(c); });
        for (int32_t n = 0; n < kUpdates; n++) {
            const auto next = schedule_.take(now_);
            if (!next) break;
            update(*next);
        }
    }
}

int32_t Water::block(const Pos& p) const {
    const int32_t b = world_.block(p);
    return (world_.rules(b) & SBG_GROWS_IN_WATER) != 0 ? world_.blocks().WATER : b;
}

int32_t Water::at(const Pos& p) const {
    if (!world_.inside(p.y) || block(p) != world_.blocks().WATER) return kEmpty;
    return World::level(std::max(0, world_.water(p)));
}

void Water::add(const Pos& p, int32_t delay) {
    if (world_.inside(p.y)) schedule_.add(p, now_ + delay);
}

void Water::add_if_water(const Pos& p) {
    if (world_.inside(p.y) && block(p) == world_.blocks().WATER) add(p);
}

void Water::add_neighbours(const Pos& p) {
    for (const auto& d : kAround) add_if_water(p.moved(d[0], 0, d[1]));
    add_if_water(p.moved(0, 1, 0));
    add_if_water(p.moved(0, -1, 0));
}

void Water::changed(const Pos& p, int32_t now) {
    if (!world_.inside(p.y)) return;
    if ((world_.rules(now) & SBG_HOLDS_WATER) != 0) add(p);
    add_neighbours(p);
}

void Water::gone(const CubePos& c) {
    scans_.forget(c);
    schedule_.forget(c);
}

// Water that came with a cube: what flows, and what has room to. Inside an ocean nothing waits. Water beyond the cube's sides that stood still for
// want of it goes on.
void Water::look_through(const CubePos& c) {
    const BlockNumbers& b = world_.blocks();
    cv_world* voxels = world_.voxels();
    ids_.resize(size_t{2} * CV_CUBE_CELLS);
    const int64_t n = cv_layer_scan(voxels, SBG_LAYER_WATER, c.x, c.y, c.z, ids_.data(), ids_.data() + CV_CUBE_CELLS, CV_CUBE_CELLS);
    for (int64_t i = 0; i < n; i++) {
        if (water_of(ids_[static_cast<size_t>(CV_CUBE_CELLS + i)]) != SBG_WATER_SOURCE) add(Pos::in(c, ids_[static_cast<size_t>(i)]));
    }
    if (cv_cube_read_ids(voxels, c.x, c.y, c.z, ids_.data()) != CV_OK) return;
    const auto water = [&](uint16_t id) { return id == b.WATER || id == b.SEAWEED || id == b.KELP; };
    const auto air = [&](uint32_t cell) { return ids_[cell] == b.AIR; };
    if (std::none_of(ids_.begin(), ids_.begin() + CV_CUBE_CELLS, water)) return;
    constexpr uint32_t kX = 1, kZ = 32, kY = 1024, kLast = 31;
    for (uint32_t cell = 0; cell < CV_CUBE_CELLS; cell++) {
        if (!water(ids_[cell])) continue;
        const uint32_t lx = cell & 31, lz = (cell >> 5) & 31, ly = cell >> 10;
        const Pos p = Pos::in(c, cell);
        const Pos below = p.moved(0, -1, 0);
        const bool air_below = ly > 0 ? air(cell - kY) : world_.loaded(below) && block(below) == b.AIR;
        if (air_below || (lx > 0 && air(cell - kX)) || (lx < kLast && air(cell + kX)) || (lz > 0 && air(cell - kZ)) || (lz < kLast && air(cell + kZ))) add(p);
        if (lx == 0) add_if_water(p.moved(-1, 0, 0));
        if (lx == kLast) add_if_water(p.moved(1, 0, 0));
        if (lz == 0) add_if_water(p.moved(0, 0, -1));
        if (lz == kLast) add_if_water(p.moved(0, 0, 1));
        if (ly == 0) add_if_water(below);
        if (ly == kLast) add_if_water(p.moved(0, 1, 0));
    }
}

void Water::write(const Pos& p, int32_t block) {
    if (!world_.set_raw(p, block)) return;
    world_.happened(SBG_HAPPENED_BLOCK, p, block);
    plants::let_go(world_, p);  // water that drained from over a plant
}

void Water::update(const Pos& p) {
    if (block(p) != world_.blocks().WATER) return;
    int32_t water = at(p);
    if (water != SBG_WATER_SOURCE) {
        const int32_t should = work_out(p);
        if (should == kEmpty) {
            write(p, world_.blocks().AIR);
            world_.happened(SBG_HAPPENED_WATER, p, SBG_WATER_SOURCE);
            add_neighbours(p);
            return;
        }
        if (should != water) {
            world_.set_water(p, should);
            world_.happened(SBG_HAPPENED_WATER, p, should);
            add_neighbours(p);
            add(p);  // it is not done: a column that landed begins to spread
            water = should;
        }
    }
    const Pos below = p.moved(0, -1, 0);
    if (can_enter(below)) {
        fill(below, SBG_WATER_FALLING);
        return;  // what pours down does not spread
    }
    const int32_t next = strength(water) + 1;
    if (next > SBG_WATER_LAST) return;
    const uint32_t where = directions(p);
    for (uint32_t i = 0; i < 4; i++) {
        if ((where & (1U << i)) != 0) fill(p.moved(kAround[i][0], 0, kAround[i][1]), next);
    }
}

// Falling water beside a cell feeds it at full strength but is no source, and two sources need ground or a source below: so the foot of a
// waterfall makes no sources.
int32_t Water::work_out(const Pos& p) const {
    int32_t sources = 0, least = kFar;
    for (const auto& d : kAround) {
        const int32_t beside = at(p.moved(d[0], 0, d[1]));
        if (beside == kEmpty) continue;
        if (beside == SBG_WATER_SOURCE) sources++;
        least = std::min(least, strength(beside));
    }
    const Pos below = p.moved(0, -1, 0);
    if (sources >= 2 && ((world_.inside(below.y) && world_.solid(block(below))) || at(below) == SBG_WATER_SOURCE)) return SBG_WATER_SOURCE;
    if (at(p.moved(0, 1, 0)) != kEmpty) return SBG_WATER_FALLING;
    return least == kFar || least + 1 > SBG_WATER_LAST ? kEmpty : least + 1;
}

void Water::fill(const Pos& p, int32_t water) {
    if (!can_enter(p)) return;
    const int32_t b = block(p);
    const int32_t wet = world_.blocks().WATER;
    if (b == wet && strength(water) >= strength(at(p))) return;
    if (washes_away(world_.content(), b)) {
        // As broken by hand. Its state is still there to be read.
        world_.broken(static_cast<double>(p.x) + 0.5, static_cast<double>(p.y) + 0.1, static_cast<double>(p.z) + 0.5, b, world_.own_state(p));
    }
    if (b != wet) write(p, wet);
    world_.set_water(p, water);
    world_.happened(SBG_HAPPENED_WATER, p, water);
    add(p);
}

bool Water::can_enter(const Pos& p) const {
    if (!world_.loaded(p)) return false;
    const BlockNumbers& n = world_.blocks();
    const int32_t b = block(p);
    if (b == n.WATER) return at(p) != SBG_WATER_SOURCE;
    return b == n.AIR || b == n.SNOW || washes_away(world_.content(), b);
}

// Towards the nearest hole, or to all sides when there is none near.
uint32_t Water::directions(const Pos& p) const {
    int32_t best = kFar;
    uint32_t out = 0;
    for (int32_t i = 0; i < 4; i++) {
        const Pos beside = p.moved(kAround[i][0], 0, kAround[i][1]);
        if (!can_enter(beside)) continue;
        const int32_t distance = hole(beside) ? 0 : to_hole(beside, 1, i);
        if (distance < best) {
            best = distance;
            out = 1U << i;
        } else if (distance == best) {
            out |= 1U << i;
        }
    }
    return out;
}

int32_t Water::to_hole(const Pos& p, int32_t distance, int32_t from) const {
    if (distance >= kHoleRange) return kFar;
    int32_t best = kFar;
    for (int32_t i = 0; i < 4; i++) {
        if ((i ^ 1) == from) continue;  // back
        const Pos next = p.moved(kAround[i][0], 0, kAround[i][1]);
        if (!can_enter(next)) continue;
        if (hole(next)) return distance;
        best = std::min(best, to_hole(next, distance + 1, i));
    }
    return best;
}

}  // namespace stonebreak
