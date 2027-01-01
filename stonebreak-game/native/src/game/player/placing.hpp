// What a click with a block or a bucket does, and what the server makes of it.
#pragma once

#include "game/block_state.hpp"
#include "game/player/player.hpp"
#include "game/world/world.hpp"

#include <array>

namespace stonebreak::placing {

using At = std::array<int32_t, 3>;

struct Placement {
    int32_t what = SBG_PLACE_NOTHING;
    At at = {0, 0, 0};
    int32_t block = 0;
    int32_t layers = 0;
    Text state;
};

bool bush_ground(const Content& content, int32_t block);

bool fits(const World& world, const sbg_placer& who, const At& at, int32_t block);
Placement place(const World& world, const sbg_placer& who, const sbg_ray_hit& hit, int32_t item);
Placement pour(const World& world, const sbg_placer& who, const sbg_ray_hit& hit);
bool scoop(const World& world, const sbg_ray_hit& hit);

struct Settled {
    bool refused = false;
    Text state;
    int32_t facing = SBG_NONE;
    bool told = false;
};
struct Standing {  // where the server has the player
    double x;
    double z;
    float yaw;
};
Settled settle(const Content& content, const Cells& cells, const At& at, int32_t block, int32_t before, TextView proposed, const Standing& who);

}  // namespace stonebreak::placing
