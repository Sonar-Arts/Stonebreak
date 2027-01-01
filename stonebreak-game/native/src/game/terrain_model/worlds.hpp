// The worlds the terrain model makes tiles for: one for each height curve, climate layout and scale, by a number. It works in metres and turns
// them into blocks with the numbers written here, so that it never decides a world's scale by itself.
#pragma once

#include "stonebreak/terrain_model.h"

#include <cstdint>
#include <string>
#include <vector>

namespace stonebreak::terrain {

int32_t world_number(int32_t scale, int32_t layout, int32_t curve);  // -1 each: the default
// Every field of the model's WorldConfig, which takes none that is missing and none it does not know. The text also names the folder its tiles are
// kept in: a changed character is another world.
std::string world_config(int32_t scale, int32_t layout, int32_t curve);
std::vector<std::string> world_configs();  // in the order of their numbers

// Worlds of the first curve: sand on one column beside the sea and up to 8 blocks high, and a gap where a tile ends. Later ones have about 60 m of
// it and not above 30 m.
sbg_tile_rule beach(int32_t scale, int32_t curve);

}  // namespace stonebreak::terrain
