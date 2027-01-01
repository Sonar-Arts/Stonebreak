// What a world reads out of the tiles: the game's biome of a column, its heights, and the columns the generator builds cubes from.
#pragma once

#include "game/terrain_model/tile_cache.hpp"
#include "stonebreak/worldgen.h"

namespace stonebreak::terrain {

using SeaProbe = std::function<bool(int64_t x, int64_t z)>;

// The model's biome numbers as the game's. It has fewer, so several become one; each keeps what makes the game's biome what it is.
int32_t biome_of(int32_t model);
bool is_ocean(int32_t model);  // the open sea only: a lake has the biome of the land around it
int32_t biome_of(int32_t model, int32_t height, int32_t sea, int32_t band);  // with beaches

// Plains and meadows inside the Shade's regions are the Shade, but not beside the open sea nor on a small island.
int32_t shaded(const sbg_tile_rule& rule, int32_t mapped, int32_t model, int64_t x, int64_t z, const SeaProbe& sea);
bool clear_of_sea(int64_t x, int64_t z, const SeaProbe& sea);

int32_t ground(int32_t height);  // kept inside the world
int32_t biome_at(TileSource& from, const sbg_tile_rule& rule, int32_t x, int32_t z);
bool is_sea(TileSource& from, int32_t lod, int64_t x, int64_t z);  // the sample that block lies in

// The far terrain's calls into the generator.
class FarLand {
public:
    void open();
    void close();

private:
    friend class Columns;
    std::mutex mutex_;
    std::shared_ptr<Gate> gate_ = std::make_shared<Gate>();
};

class Columns {
public:
    Columns(std::shared_ptr<TileSource> from, int32_t lod, const sbg_tile_rule& rule, std::shared_ptr<FarLand> far);
    // 32 x 32 columns. `out` has no data in `surface`. Throws Error.
    void fill(int64_t cx, int64_t cz, sbw_column_profile& out);
    TileSource& source() { return *from_; }

private:
    void fine(int64_t cx, int64_t cz, sbw_column_profile& out);
    void coarse(int64_t cx, int64_t cz, sbw_column_profile& out);

    const std::shared_ptr<TileSource> from_;
    const int32_t lod_;
    const sbg_tile_rule rule_;
    const std::shared_ptr<FarLand> far_;
};

}  // namespace stonebreak::terrain
