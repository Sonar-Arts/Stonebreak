// libstonebreak_terrain, opened on a model: what makes the tiles.
#pragma once

#include "game/terrain_model/files.hpp"
#include "game/terrain_model/tile.hpp"

namespace stonebreak::terrain {

// Throws Error when the library `function` lies in has not all of them, or another version.
sbg_tile_maker maker_of(const void* function);

class Maker {
public:
    struct Options {
        files::Path engine;
        files::Path folder;  // the model's export
        int32_t device = 0;
        files::Path kernels;
        files::Path nvrtc;
        int64_t host_cache_bytes = 0;
        int64_t pool_keep_bytes = 0;
    };
    Maker(const sbg_tile_maker& functions, const Options& options);  // these all throw Error with the library's reason
    ~Maker();
    Maker(const Maker&) = delete;
    Maker& operator=(const Maker&) = delete;

    const std::string& info() const { return info_; }
    int32_t lanes() const;
    void set_lanes(int32_t n);
    void warm_up();
    void set_world(int32_t index, const std::string& json);
    // On one lane one after the other, on several at once.
    std::shared_ptr<const TileData> tile(int32_t lane, int32_t world, int64_t seed, int32_t x, int32_t z, int32_t lod);
    std::string stats() const;
    void release();
    void trim();

private:
    void check(int32_t result, const char* what) const;
    const sbg_tile_maker f_;
    sbtg_terrain* terrain_ = nullptr;
    std::string info_;
};

}  // namespace stonebreak::terrain
