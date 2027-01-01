// What the engine's voxel world is told about the blocks: flags, layers, water, and the faces nobody sees.
#pragma once

#include "game/content.hpp"
#include "stonebreak/world.h"

#include <cstdint>
#include <vector>

struct cv_world;

namespace stonebreak {

bool stops_sky(const Content& content, int32_t block);
std::vector<uint16_t> block_flags(const Content& content, const sbg_looks& looks);
void define_voxels(const Content& content, cv_world* voxels, const sbg_looks& looks);

}  // namespace stonebreak
