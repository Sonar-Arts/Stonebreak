// Water that flows, by the rules of Minecraft's: a source spreads level 1, each block to the side costs a level, 7 is the last. Over a cell it can
// flow into it falls as a full column, and spreads at full strength where it lands. What flows works itself out again from its neighbours each time,
// which is also how it dries up. It looks for holes up to 4 blocks away and goes there first. Two sources beside a flowing cell on solid ground make
// it a source.
//
// A river's surface is a source that knows which way it runs: to every rule here it is a source, so it never changes.
#pragma once

#include "game/world/schedule.hpp"
#include "game/world/ticks.hpp"

#include <vector>

namespace stonebreak {

class World;

class Water {
public:
    explicit Water(World& world) : world_(world) {}

    void tick(float seconds) { advance(ticks_.take(seconds)); }
    void advance(int32_t ticks);
    int32_t waiting() const { return schedule_.size(); }

    void changed(const Pos& p, int32_t now);
    void installed(const CubePos& c) { scans_.add(c); }  // its water is looked through on a later tick
    void gone(const CubePos& c);

private:
    int32_t block(const Pos& p) const;  // a plant reads as the source it stands in
    int32_t at(const Pos& p) const;     // 0 .. 8, or kEmpty
    void add(const Pos& p) { add(p, kDelay); }
    void add(const Pos& p, int32_t delay);
    void add_if_water(const Pos& p);
    void add_neighbours(const Pos& p);
    void look_through(const CubePos& c);
    void update(const Pos& p);
    int32_t work_out(const Pos& p) const;
    void fill(const Pos& p, int32_t water);
    void write(const Pos& p, int32_t block);
    bool can_enter(const Pos& p) const;
    bool hole(const Pos& p) const { return can_enter(p.moved(0, -1, 0)); }
    uint32_t directions(const Pos& p) const;
    int32_t to_hole(const Pos& p, int32_t distance, int32_t from) const;

    static constexpr int32_t kDelay = 5;
    static constexpr int32_t kEmpty = -1;

    World& world_;
    Ticks ticks_;
    Schedule schedule_;
    CubeScans scans_;
    std::vector<uint16_t> ids_;
    int64_t now_ = 0;
};

}  // namespace stonebreak
