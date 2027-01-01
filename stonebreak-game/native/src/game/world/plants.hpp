// Plants in water, and tilled ground: where they go, and when they come loose.
#pragma once

#include "game/content.hpp"
#include "game/world/positions.hpp"

namespace stonebreak {

class World;

bool is_soil(const Content& content, int32_t block);  // a sapling grows from it
// What water takes with it: flowers, wheat, torches.
bool washes_away(const Content& content, int32_t block);

// Seaweed and kelp. A block is a cell of the plant; its cell stays full of water, and more water is over it. The generator plants them by the same
// rules, but never on stone (features.cpp).
namespace plants {
bool roots_on(const Content& content, int32_t plant, int32_t below);
bool can_root(const World& world, int32_t plant, const Pos& p);
// Lets go of the plant above that the block now here does not hold, and of the one below that it does not cover with water. The pieces over it
// follow by themselves, because each change comes here again.
void let_go(World& world, const Pos& p);
}  // namespace plants

// A hoe makes tilled dirt of soil under air; wheat grows on that alone. Without it wheat comes loose, and under a solid block it is dirt again.
namespace farmland {
bool can_till(const World& world, const Pos& p);
bool till(World& world, const Pos& p);
bool can_sow(const World& world, const Pos& p);
void settle(World& world, const Pos& p);
}  // namespace farmland

}  // namespace stonebreak
