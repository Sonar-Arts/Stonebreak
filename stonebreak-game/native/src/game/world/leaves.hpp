// Leaves that no log holds any more fall. A leaf holds on while it is at most 6 steps from a log, side by side through leaves and logs; the widest
// crown of the generator needs all six. Nothing is looked at until something changes: a log or a leaf goes, or a leaf is put where nothing is. Then
// the leaves about it that lost their log are given times to fall, spread over a second or so, and each that falls has its neighbours looked at.
// A cube that comes is looked through once, for what was interrupted when it went.
#pragma once

#include "game/world/schedule.hpp"
#include "game/world/ticks.hpp"

#include "cenda/nav.h"

#include <span>
#include <string_view>
#include <vector>

namespace stonebreak {

class World;

// The state of a leaf that a player placed: it never falls.
inline constexpr std::string_view kPlacedLeaf = "leaf:placed";

class Leaves {
public:
    explicit Leaves(World& world) : world_(world) {}

    void tick(float seconds) { advance(ticks_.take(seconds)); }
    void advance(int32_t ticks);
    int32_t looking() const { return looks_.size(); }
    int32_t falling() const { return falls_.size(); }

    void changed(const Pos& p, int32_t before, int32_t now);
    void installed(const CubePos& c) { scans_.add(c); }
    void gone(const CubePos& c);

private:
    void look_through(const CubePos& c);
    void look(const Pos& p);
    void fall(const Pos& p);
    void let_fall(const Pos& p);
    bool placed(const Pos& p) const;
    std::span<const cn_flood_cell> flood(const Pos& from, int32_t steps);

    World& world_;
    Ticks ticks_;
    Schedule looks_;
    Schedule falls_;
    CubeScans scans_;
    std::vector<uint16_t> ids_;
    std::vector<cn_flood_cell> cells_;
    int64_t now_ = 0;
};

}  // namespace stonebreak
