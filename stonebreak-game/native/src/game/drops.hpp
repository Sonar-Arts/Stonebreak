// What a broken block leaves.
#pragma once

#include "game/block_state.hpp"

#include <vector>

namespace stonebreak::drops {

// Of a table; a line that names nothing the game has is left out, and the log says so.
std::vector<sbg_rolled> roll(const Content& content, const sbg_drops& table, TextView tool, const sbg_random& random);
// Of a block's own; nothing when it has none. `tool` is an item's number, or 0.
std::optional<std::vector<sbg_rolled>> of_block(const Content& content, int32_t block, int32_t tool, const sbg_random& random);
// The table, or the game's own rules for the blocks without. One block: two halves of a cell are asked for one after the other.
std::vector<sbg_rolled> of_broken(const Content& content, int32_t block, TextView raw, int32_t tool, int32_t layers, const sbg_random& random);

}  // namespace stonebreak::drops
