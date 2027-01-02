// Cubes and columns as they go from a server to its clients: bytes of the voxel world, without what the game keeps beside the blocks.
#pragma once

#include "game/world/positions.hpp"

#include "cenda/voxel_world.h"

#include <cstdint>
#include <optional>
#include <span>
#include <vector>

namespace stonebreak {

// Nothing when the world has no such cube or column. Throw when the engine refuses.
std::optional<std::vector<uint8_t>> encode_cube(const cv_world* voxels, const CubePos& c);
std::optional<std::vector<uint8_t>> encode_column(const cv_world* voxels, int64_t cx, int64_t cz);

// Where the land of a column ends. Everything from `most` up is air; nothing at all where the column is not known.
struct TopRange {
    int64_t least = 0;
    int64_t most = 0;
};
std::optional<TopRange> top_range(cv_world* voxels, int64_t cx, int64_t cz);

// CRC-32C. Both ends compare cubes by it.
uint32_t crc32c(std::span<const uint8_t> bytes);

inline CubePos column_of(const CubePos& c) { return {c.x, 0, c.z}; }

}  // namespace stonebreak
