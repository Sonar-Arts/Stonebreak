// SHA-256 for files that are pinned or compared by what is in them, SHA-1 for the names of the tile folders on disk.
#pragma once

#include "game/terrain_model/files.hpp"

#include <array>
#include <cstddef>
#include <cstdint>
#include <string>
#include <string_view>

namespace stonebreak::terrain {

class Sha256 {
public:
    void add(const void* data, size_t size);
    std::string hex();  // of all so far; it takes no more afterwards

private:
    void block(const unsigned char* p);
    std::array<uint32_t, 8> h_{0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c, 0x1f83d9ab, 0x5be0cd19};
    std::array<unsigned char, 64> rest_{};
    uint64_t size_ = 0;
};

std::string sha256(std::string_view bytes);
std::string sha256_of_file(const files::Path& p);  // throws Error
std::string sha1(std::string_view bytes);

}  // namespace stonebreak::terrain
