// The tiles of one world at one level of detail, in memory.
#pragma once

#include "game/terrain_model/tile.hpp"

#include <functional>
#include <list>
#include <unordered_map>

namespace stonebreak::terrain {

// Where a cache has its tiles from: it answers `ask`, now or later, and need not when somebody else has.
using TileFetch = std::function<void(const std::shared_ptr<TileAsk>& ask, int64_t seed, int32_t x, int32_t z, int32_t lod, int32_t priority)>;

// Finds the tile of a column, shares one request among all who want the same tile, and keeps the last used ones. A failure is not kept: the next
// one asks again. Tiles asked for by work that can wait are asked for again when urgent work wants them too.
class TileCache : public TileSource, public std::enable_shared_from_this<TileCache> {
public:
    TileCache(TileFetch fetch, int64_t seed, int32_t lod, int32_t priority, int32_t size, int32_t keep);

    std::shared_ptr<TileAsk> ask(int32_t x, int32_t z);
    TileRef tile(int32_t x, int32_t z) override;
    void close();

    void keep(int32_t tiles);
    void grow(int32_t most);
    int32_t kept() const;

private:
    struct Key {
        int32_t x, z;
        bool operator==(const Key&) const = default;
    };
    struct Hash {
        size_t operator()(const Key& k) const { return std::hash<uint64_t>()(uint64_t{static_cast<uint32_t>(k.x)} << 32 | static_cast<uint32_t>(k.z)); }
    };
    struct Pending {
        std::shared_ptr<TileAsk> ask;
        int32_t priority;  // the most urgent it was asked for with
    };
    static constexpr int32_t GROW_STEP = 4;

    void answered(Key key, const TileAsk& ask);
    void touch(Key key);
    void withdraw();

    const TileFetch fetch_;
    const int64_t seed_;
    const int32_t lod_, priority_, size_;

    mutable std::mutex mutex_;
    bool closed_ = false;
    int32_t keep_;
    int32_t most_ = 0;
    std::unordered_map<Key, Pending, Hash> tiles_;
    // Of tiles that came, the last used at the end.
    std::list<Key> used_;
    std::unordered_map<Key, std::list<Key>::iterator, Hash> where_used_;
    // What it has just dropped, the oldest first: who wants one of these shows that it is too small.
    std::list<Key> dropped_;
    std::unordered_map<Key, std::list<Key>::iterator, Hash> where_dropped_;
};

// How this thread's work asks for tiles until the object is gone: at this priority or later, and not waiting once `until` is closed.
class Deferred {
public:
    explicit Deferred(int32_t priority, std::shared_ptr<Gate> until = nullptr);
    ~Deferred();
    Deferred(const Deferred&) = delete;
    Deferred& operator=(const Deferred&) = delete;

    static void begin(int32_t priority, std::shared_ptr<Gate> until);
    static void end();
};

int32_t lod_priority(int64_t blocks);

}  // namespace stonebreak::terrain
