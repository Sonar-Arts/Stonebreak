// The chance of a world: one stream of java.util.Random for each system, by its name, so that what one rolls does not shift what others get.
#pragma once

#include "java_compat.hpp"

#include <cstdint>
#include <map>
#include <string>
#include <string_view>

namespace stonebreak {

class WorldRandom {
public:
    explicit WorldRandom(int64_t seed) : seed_(seed) {}

    // The same one at every call. It stays where it is.
    JavaRandom& stream(std::string_view name) {
        const auto known = streams_.find(name);
        return known != streams_.end() ? known->second : streams_.emplace(std::string(name), JavaRandom(stream_seed(seed_, name))).first->second;
    }
    void restart() {
        for (auto& [name, stream] : streams_) stream.setSeed(stream_seed(seed_, name));
        entities_ = 0;
    }
    // Of the next entity's own stream, in the order they are made.
    int64_t next_entity_seed() {
        return static_cast<int64_t>(splitmix64Finalize(static_cast<uint64_t>(seed_) + 0x9E3779B97F4A7C15U * static_cast<uint64_t>(++entities_)));
    }

    static int64_t stream_seed(int64_t seed, std::string_view name) {
        uint64_t h = 0xCBF29CE484222325U;  // FNV-1a
        for (const char c : name) h = (h ^ static_cast<unsigned char>(c)) * 0x100000001B3U;
        return static_cast<int64_t>(splitmix64Finalize(static_cast<uint64_t>(seed) ^ h));
    }

private:
    int64_t seed_;
    int64_t entities_ = 0;
    std::map<std::string, JavaRandom, std::less<>> streams_;
};

}  // namespace stonebreak
