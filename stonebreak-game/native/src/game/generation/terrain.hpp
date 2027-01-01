// A world's land: the generator as the world's choices want it, and what is asked of it. In worlds of the terrain model the far terrain and the
// weather, which look at the land in steps of 8 blocks and more, have coarse generators of their own: the same one over coarse tiles, because exact
// ones of land that far away would be nearly all of the model's work.
#pragma once

#include "game/content.hpp"
#include "game/generation/generator.hpp"
#include "game/generation/versions.hpp"

#include <array>
#include <condition_variable>
#include <memory>
#include <mutex>
#include <string>
#include <vector>

namespace stonebreak::generation {

// What the generator gets for a world. `block_flags` has to stay with it, and its columns are whoever's makes it.
sbw_gen_config config(const Content& content, const sbg_terrain_desc& world, std::vector<uint16_t>& block_flags);
// A file of the game with the shapes of boulders, for the generators made after this. Once for each, in a process.
void need_rock_bank(const sbg_host& files, int32_t bank);

// The coarsest exact step of the model's planner: the first lod whose samples are whole cells of it (240 m), and 4 at least.
int32_t overview_lod(int32_t scale);

// ---- How many tiles are worth keeping ------------------------------------------------------------------------------------------------------------

inline constexpr int32_t TILE = 256;  // blocks, times the lod
inline constexpr int32_t NEAR_TILES_MIN = 64;
inline constexpr int32_t NEAR_TILES_MAX = 384;
inline constexpr int32_t COARSE_TILES_MIN = 32;
inline constexpr int32_t COARSE_TILES_MAX = 128;

// That a square this far to each side of somewhere can touch, and a ring between two such.
int32_t square_tiles(int64_t radius, int32_t tile);
int32_t ring_tiles(int64_t inner, int64_t outer, int32_t tile);

struct Budget {
    int32_t near;
    std::array<int32_t, 2> coarse;
};
// For a far terrain from `inner` to `outer` blocks, whose cells of 2^k blocks begin 2^k * blocks_per_cell blocks away.
Budget budget(int32_t inner, int32_t outer, int32_t blocks_per_cell, const std::array<int32_t, 2>& lods);

class Terrain {
public:
    Terrain(const sbg_host& files, const Content& content, const sbg_terrain_desc& world);
    Terrain(const Terrain&) = delete;
    Terrain& operator=(const Terrain&) = delete;
    ~Terrain() { close(); }

    sbg_generator& exact() { return *exact_; }

    // `stride` decides how exact the land has to be.
    void sample(int64_t x0, int64_t z0, int32_t count, int32_t stride, bool carved, int32_t* heights, int32_t* water, uint16_t* surface, int32_t* trees);
    // The land's height or that of the water on it, as coarse as it gets.
    void relief(int64_t x0, int64_t z0, int32_t count, int32_t stride, int32_t* heights);
    void biomes(int64_t x0, int64_t z0, int32_t count, int32_t stride, int32_t* out);  // as coarse

    void ring(int32_t inner, int32_t outer, int32_t blocks_per_cell);
    void open_far();  // its large cells get the coarse generators
    std::string tag() const;
    sbg_far far(int32_t quality, std::string_view tag) const;

    void close();

private:
    struct Coarse {
        enum State { NONE, IN_THE_MAKING, THERE, FAILED } state = NONE;
        GeneratorPtr generator;
        int32_t tiles = COARSE_TILES_MIN;
    };

    Generator& for_steps_of(int32_t blocks);
    Generator& coarse(size_t i);

    sbg_terrain_desc world_;
    std::vector<uint16_t> block_flags_;
    sbw_gen_config config_;
    std::array<int32_t, 2> lods_;
    GeneratorPtr exact_;
    std::mutex mutex_;  // of coarse_; never held while the host is called
    std::condition_variable made_;
    std::array<Coarse, 2> coarse_;
};

// ---- The far terrain's quality ---------------------------------------------------------------------------------------------------------------------

const sbg_lod_quality& lod_quality(int32_t quality);
// How its levels follow one another out to a radius; the near land's reach says how near coarse nodes stay ready.
sbg_lod_bands lod_bands(int32_t blocks_per_cell, int32_t radius, int32_t near);
// Of everything that shows in it: another one throws away what is kept of it.
int64_t lod_content_version(const Content& content, bool clear_leaves);

}  // namespace stonebreak::generation

struct sbg_terrain : stonebreak::generation::Terrain {
    using Terrain::Terrain;
};
