#include "game/terrain_model/tile_store.hpp"

#include "game/terrain_model/digest.hpp"

#include <algorithm>
#include <bit>
#include <chrono>
#include <cstring>
#include <functional>
#include <thread>

namespace stonebreak::terrain {

namespace tile_file {

namespace {

void put32(std::string& out, uint32_t v) {
    for (int shift = 0; shift < 32; shift += 8) out += static_cast<char>(v >> shift & 0xFF);
}
uint32_t get32(std::string_view s, size_t at) {
    uint32_t v = 0;
    for (size_t i = 0; i < 4; i++) v |= uint32_t{static_cast<unsigned char>(s[at + i])} << (8 * i);
    return v;
}

}  // namespace

std::string encode(const TileData& t) {
    std::string out;
    out.reserve(9 + 2 * t.values.size() + t.surface.size() * (t.cells() + 64));
    put32(out, static_cast<uint32_t>(t.rows));
    put32(out, static_cast<uint32_t>(t.cols));
    if constexpr (std::endian::native == std::endian::little) {
        out.append(reinterpret_cast<const char*>(t.values.data()), 2 * t.values.size());
    } else {
        for (const int16_t v : t.values) {
            out += static_cast<char>(v & 0xFF);
            out += static_cast<char>(v >> 8 & 0xFF);
        }
    }
    out += static_cast<char>(t.surface.size());
    for (const auto& [name, plane] : t.surface) {
        out += static_cast<char>(name.size());
        out += name;
        put32(out, std::bit_cast<uint32_t>(1.0f));  // what a byte stands for is fixed for each channel; nobody reads these
        put32(out, std::bit_cast<uint32_t>(0.0f));
    }
    for (const auto& [name, plane] : t.surface) out.append(reinterpret_cast<const char*>(plane.data()), plane.size());
    return out;
}

std::shared_ptr<const TileData> decode(std::string_view s, int32_t planes) {
    if (s.size() < 9) return nullptr;
    const uint64_t rows = get32(s, 0), cols = get32(s, 4);
    if (rows == 0 || rows > INT32_MAX || cols > INT32_MAX || rows * cols > 1 << 24) return nullptr;
    const auto cells = static_cast<size_t>(rows * cols);
    const size_t values = cells * static_cast<size_t>(planes);
    if (s.size() < 8 + 2 * values + 1) return nullptr;
    auto t = std::make_shared<TileData>();
    t->rows = static_cast<int32_t>(rows);
    t->cols = static_cast<int32_t>(cols);
    t->planes = planes;
    t->values.resize(values);
    for (size_t i = 0; i < values && std::endian::native != std::endian::little; i++) {
        t->values[i] = static_cast<int16_t>(static_cast<unsigned char>(s[8 + 2 * i]) | static_cast<unsigned char>(s[9 + 2 * i]) << 8);
    }
    if constexpr (std::endian::native == std::endian::little) {
        if (values > 0) std::memcpy(t->values.data(), s.data() + 8, 2 * values);
    }
    size_t at = 8 + 2 * values;
    const size_t channels = static_cast<unsigned char>(s[at++]);
    std::vector<std::string> names;
    for (size_t k = 0; k < channels; k++) {
        if (at >= s.size()) return nullptr;
        const size_t n = static_cast<unsigned char>(s[at++]);
        if (s.size() - at < n + 8) return nullptr;
        names.emplace_back(s.substr(at, n));
        at += n + 8;
    }
    if (s.size() - at != channels * cells) return nullptr;
    for (const std::string& name : names) {
        std::vector<uint8_t> plane(cells);
        if (cells > 0) std::memcpy(plane.data(), s.data() + at, cells);
        at += cells;
        const auto same = std::find_if(t->surface.begin(), t->surface.end(), [&](const auto& c) { return c.first == name; });
        if (same == t->surface.end()) t->surface.emplace_back(name, std::move(plane));
        else same->second = std::move(plane);
    }
    return t;
}

}  // namespace tile_file

std::string tile_namespace(std::string_view world_config, std::string_view model_id, std::string_view export_key) {
    return sha1("native|v2|" + std::string(world_config) + "|" + std::string(model_id) + "|" + std::string(export_key)).substr(0, 16);
}

TileStore::TileStore(files::Path root, const std::vector<std::string>& namespaces, int64_t most_bytes) : root_(std::move(root)), most_(most_bytes) {
    for (const std::string& n : namespaces) {
        folders_.push_back(root_ / files::path(n));
        try {
            files::make_folders(folders_.back());
        } catch (const Error&) {
            throw Error("cannot create tile cache " + files::text(folders_.back()));
        }
    }
}

files::Path TileStore::path(int32_t world, int64_t seed, int32_t x, int32_t z, int32_t lod) const {
    return folders_.at(static_cast<size_t>(world)) /
           ("s" + std::to_string(seed) + "_x" + std::to_string(x) + "_z" + std::to_string(z) + "_l" + std::to_string(lod) + ".tile");
}

namespace {

int64_t clock_ms() { return std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::system_clock::now().time_since_epoch()).count(); }

}  // namespace

int64_t TileStore::now() {
    tick_ = std::max(tick_ + 1, clock_ms() * 1000);
    return tick_;
}

std::shared_ptr<const TileData> TileStore::get(int32_t world, int64_t seed, int32_t x, int32_t z, int32_t lod, int32_t planes) {
    const files::Path p = path(world, seed, x, z, lod);
    if (!files::exists(p)) return nullptr;
    const std::optional<std::string> bytes = files::read(p);
    if (!bytes) {
        log::warn("tile cache read failed: " + files::text(p));
        return nullptr;
    }
    std::shared_ptr<const TileData> tile = tile_file::decode(*bytes, planes);
    std::error_code ignored;
    if (tile == nullptr) {
        std::filesystem::remove(p, ignored);  // torn, or not ours: made again rather than trusted
        return nullptr;
    }
    try {
        files::set_modified_ms(p, clock_ms());
    } catch (const Error&) {
        // only for the order in which they go
    }
    const std::lock_guard lock(mutex_);
    if (const auto f = files_.find(p); f != files_.end()) f->second.used = now();
    return tile;
}

void TileStore::put(int32_t world, int64_t seed, int32_t x, int32_t z, int32_t lod, const TileData& tile) {
    const files::Path p = path(world, seed, x, z, lod);
    const std::string bytes = tile_file::encode(tile);
    files::Path part = p;
    part += "." + std::to_string(std::hash<std::thread::id>()(std::this_thread::get_id())) + ".tmp";
    try {
        files::write(part, bytes);
        files::move_over(part, p);
    } catch (const Error& e) {
        log::warn("tile cache write failed: " + files::text(p) + ": " + e.what());
        return;
    }
    std::string trouble;
    {
        const std::lock_guard lock(mutex_);
        try {
            look();
        } catch (const Error& e) {
            trouble = "tile cache index failed: " + files::text(root_) + ": " + e.what();
        }
        File& f = files_[p];
        bytes_ += static_cast<int64_t>(bytes.size()) - f.size;
        f = {now(), static_cast<int64_t>(bytes.size())};
        if (bytes_ > most_) drop();
    }
    if (!trouble.empty()) log::warn(trouble);
}

// What is below the root, when it is written to for the first time: a game that only reads does not wait for it.
void TileStore::look() {
    if (looked_) return;
    looked_ = true;
    for (const files::Path& folder : files::list(root_)) {
        if (!files::is_folder(folder)) continue;
        for (const files::Path& p : files::list(folder)) {
            if (p.extension() != ".tile") continue;
            try {
                const int64_t size = files::size(p);
                files_[p] = {files::modified_ms(p) * 1000, size};
                bytes_ += size;
            } catch (const Error&) {
                // somebody was faster
            }
        }
    }
}

void TileStore::drop() {
    std::vector<std::pair<files::Path, File>> all(files_.begin(), files_.end());
    std::stable_sort(all.begin(), all.end(), [](const auto& a, const auto& b) { return a.second.used < b.second.used; });
    std::error_code ignored;
    for (const auto& [p, file] : all) {
        if (static_cast<double>(bytes_) <= static_cast<double>(most_) * 0.9) break;
        std::filesystem::remove(p, ignored);
        files_.erase(p);
        bytes_ -= file.size;
    }
    // Folders of worlds and models nobody has any more.
    try {
        for (const files::Path& folder : files::list(root_)) {
            if (files::is_folder(folder) && std::find(folders_.begin(), folders_.end(), folder) == folders_.end() && files::list(folder).empty()) {
                std::filesystem::remove(folder, ignored);
            }
        }
    } catch (const Error&) {
        // next time
    }
}

std::string TileStore::stats() const {
    const std::lock_guard lock(mutex_);
    return "{\"files\":" + std::to_string(files_.size()) + ",\"bytes\":" + std::to_string(bytes_) + ",\"max_bytes\":" + std::to_string(most_) + "}";
}

}  // namespace stonebreak::terrain
