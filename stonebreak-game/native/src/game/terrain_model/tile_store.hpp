// Finished tiles on disk, in the format the terrain model's Python service had too (terrain_slm/tgmpipe/tile_cache.py, schema 2), little endian:
// u32 rows, u32 cols, the int16 planes, u8 channels, for each u8 length, name, f32 scale, f32 offset, then the channels' bytes.
#pragma once

#include "game/terrain_model/files.hpp"
#include "game/terrain_model/tile.hpp"

#include <map>

namespace stonebreak::terrain {

namespace tile_file {

std::string encode(const TileData& tile);
std::shared_ptr<const TileData> decode(std::string_view bytes, int32_t planes);  // none for a broken one

}  // namespace tile_file

// The name of the folder of a world's tiles: everything that decides what is in them.
std::string tile_namespace(std::string_view world_config, std::string_view model_id, std::string_view export_key);

// A folder for each world below one root, with a number of bytes for all of them together. The files used longest ago go first, whoever wrote them.
class TileStore {
public:
    TileStore(files::Path root, const std::vector<std::string>& namespaces, int64_t most_bytes);

    std::shared_ptr<const TileData> get(int32_t world, int64_t seed, int32_t x, int32_t z, int32_t lod, int32_t planes);
    void put(int32_t world, int64_t seed, int32_t x, int32_t z, int32_t lod, const TileData& tile);
    std::string stats() const;  // JSON

private:
    struct File {
        int64_t used;  // when: milliseconds times 1000 and a counter, so that no two are the same in one run
        int64_t size;
    };
    files::Path path(int32_t world, int64_t seed, int32_t x, int32_t z, int32_t lod) const;
    int64_t now();
    void look();
    void drop();

    const files::Path root_;
    std::vector<files::Path> folders_;
    const int64_t most_;
    mutable std::mutex mutex_;
    std::map<files::Path, File> files_;
    int64_t tick_ = 0;
    int64_t bytes_ = 0;
    bool looked_ = false;
};

}  // namespace stonebreak::terrain
