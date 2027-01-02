#include "game/world/cube_records.hpp"

#include "game/error.hpp"

#include <array>
#include <string>

namespace stonebreak {

namespace {

// `write` answers how many bytes it wrote, or -(how many it needs); errors lie far below any need.
template <class Write>
std::optional<std::vector<uint8_t>> encoded(size_t room, const char* what, const Write& write) {
    thread_local std::vector<uint8_t> out;
    if (out.size() < room) out.resize(room);
    for (;;) {
        const int64_t n = write(out.data(), static_cast<int64_t>(out.size()));
        if (n >= 0) return std::vector<uint8_t>(out.begin(), out.begin() + n);
        if (n == CV_ERR_MISSING) return std::nullopt;
        if (!CV_IS_NEED(n)) throw Error(std::string(what) + ": " + cv_last_error() + " (" + std::to_string(n) + ")");
        out.resize(static_cast<size_t>(CV_NEEDED(n)));
    }
}

}  // namespace

std::optional<std::vector<uint8_t>> encode_cube(const cv_world* voxels, const CubePos& c) {
    return encoded(64 * 1024, "cv_cube_encode", [&](uint8_t* out, int64_t room) { return cv_cube_encode(voxels, c.x, c.y, c.z, CV_PARTS_NETWORK, out, room); });
}

std::optional<std::vector<uint8_t>> encode_column(const cv_world* voxels, int64_t cx, int64_t cz) {
    return encoded(16 * 1024, "cv_column_encode", [&](uint8_t* out, int64_t room) { return cv_column_encode(voxels, cx, cz, out, room); });
}

std::optional<TopRange> top_range(cv_world* voxels, int64_t cx, int64_t cz) {
    TopRange r;
    int64_t sky = 0;
    const int32_t result = cv_top_range(voxels, cx, cz, &r.least, &r.most, &sky);
    if (result == CV_ERR_MISSING) return std::nullopt;
    if (result < 0) throw Error("cv_top_range: " + std::to_string(result));
    return r;
}

uint32_t crc32c(std::span<const uint8_t> bytes) {
    static const auto kTable = [] {
        std::array<uint32_t, 256> t{};
        for (uint32_t i = 0; i < 256; i++) {
            uint32_t c = i;
            for (int k = 0; k < 8; k++) c = (c & 1) != 0 ? c >> 1 ^ 0x82F63B78u : c >> 1;
            t[i] = c;
        }
        return t;
    }();
    uint32_t c = ~0u;
    for (const uint8_t b : bytes) c = kTable[(c ^ b) & 255] ^ c >> 8;
    return ~c;
}

}  // namespace stonebreak
