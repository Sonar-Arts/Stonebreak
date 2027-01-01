// The files of the engine's cube store, read from outside while it may be open: the lists, the menus and the checks need no more than their headers.
// The format is the engine's (voxel_store/region_file.hpp): two headers, and the newer one that is whole is what counts.
#pragma once

#include "game/content.hpp"

#include <cstdint>
#include <filesystem>
#include <optional>
#include <string>
#include <string_view>
#include <vector>

namespace stonebreak::saves {

struct Region {
    int32_t kind = 0;  // SBG_REGION_*
    int32_t cube_edge = 0;
    int32_t region_edge = 0;
    int64_t generation = 0;
    int64_t x = 0, y = 0, z = 0;
    int64_t stored = 0;
    int64_t raw = 0;
    std::vector<int32_t> present;
    bool both = false;

    // Throws Error when neither header is whole.
    static Region read(const std::filesystem::path& file);
    std::vector<int64_t> cubes() const;  // x, y, z of each
};

std::vector<std::filesystem::path> region_files(const std::filesystem::path& cubes);
int64_t cube_count(const std::filesystem::path& cubes);

struct StoreReport {
    int32_t files = 0, cube_files = 0, column_files = 0;
    int32_t block_states = 0;
    int64_t cubes = 0, columns = 0;
    int64_t stored = 0, raw = 0;
    std::vector<std::string> problems;
};
StoreReport check_store(const std::filesystem::path& world);

// The game's own bytes of a cube: "SBC1", and sections by name.
std::optional<std::string> check_cube_bytes(const Content& content, std::string_view bytes);

}  // namespace stonebreak::saves
