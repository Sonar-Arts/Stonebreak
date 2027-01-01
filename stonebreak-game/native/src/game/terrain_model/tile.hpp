// A tile of the terrain model: what it holds, who made it, and how it is asked for.
#pragma once

#include "game/error.hpp"
#include "stonebreak/terrain_model.h"

#include <atomic>
#include <condition_variable>
#include <cstdint>
#include <functional>
#include <memory>
#include <mutex>
#include <optional>
#include <string>
#include <string_view>
#include <utility>
#include <vector>

namespace stonebreak::terrain {

inline constexpr int16_t NO_WATER = -1, NO_TUNNEL = -1, NO_FLOW = -1;
inline constexpr int32_t PLANES = 7;  // height, biome, water, river floor, river roof, river flow, carve

// As the model makes it and as it lies on disk.
struct TileData {
    int32_t rows = 0;
    int32_t cols = 0;
    int32_t planes = 0;
    std::vector<int16_t> values;                                         // plane after plane
    std::vector<std::pair<std::string, std::vector<uint8_t>>> surface;  // by the channels' names, in the order they came

    size_t cells() const { return static_cast<size_t>(rows) * static_cast<size_t>(cols); }
    const int16_t* plane(int32_t p) const { return values.data() + cells() * static_cast<size_t>(p); }
};

std::optional<int32_t> surface_slot(std::string_view name);

// A counted sbg_tile.
class Tile : public sbg_tile {
public:
    // Planes that say nothing anywhere are left out. Throws Error when there are too few.
    static const Tile* of(std::shared_ptr<const TileData> data, int32_t tile_x, int32_t tile_z, int32_t size);
    static const Tile* copy(const sbg_tile& values);

    void keep() const { refs_++; }
    void release() const {
        if (--refs_ == 0) delete this;
    }

    bool holds(int32_t x, int32_t z) const { return from(x0, x) < static_cast<uint32_t>(rows) && from(z0, z) < static_cast<uint32_t>(cols); }
    // Throws Error when the column is in another tile.
    size_t at(int32_t x, int32_t z) const;

private:
    static uint32_t from(int32_t a, int32_t b) { return static_cast<uint32_t>(b) - static_cast<uint32_t>(a); }
    Tile() : sbg_tile{} {}
    ~Tile() = default;
    mutable std::atomic<int32_t> refs_{1};
    std::shared_ptr<const TileData> data_;
};

class TileRef {
public:
    TileRef() = default;
    explicit TileRef(const Tile* owned) : tile_(owned) {}
    TileRef(const TileRef& o) : tile_(o.tile_) {
        if (tile_ != nullptr) tile_->keep();
    }
    TileRef(TileRef&& o) noexcept : tile_(std::exchange(o.tile_, nullptr)) {}
    TileRef& operator=(TileRef o) noexcept {
        std::swap(tile_, o.tile_);
        return *this;
    }
    ~TileRef() {
        if (tile_ != nullptr) tile_->release();
    }
    static TileRef shared(const Tile* borrowed) {
        if (borrowed != nullptr) borrowed->keep();
        return TileRef(borrowed);
    }

    const Tile& operator*() const { return *tile_; }
    const Tile* operator->() const { return tile_; }
    explicit operator bool() const { return tile_ != nullptr; }
    const Tile* give() { return std::exchange(tile_, nullptr); }  // the reference goes along

private:
    const Tile* tile_ = nullptr;
};

// Why there is no tile: SBG_TILE_FAILED or SBG_TILE_CANCELLED.
class TileError : public Error {
public:
    TileError(int32_t result, const std::string& why) : Error(why), result_(result) {}
    int32_t result() const { return result_; }

private:
    int32_t result_;
};
inline TileError failed(const std::string& why) { return {SBG_TILE_FAILED, why}; }
inline TileError cancelled(const std::string& why) { return {SBG_TILE_CANCELLED, why}; }

// What ends waits for tiles: everybody who waits under it gets its reason.
class Gate {
public:
    void close();

private:
    friend class TileAsk;
    std::atomic<bool> closed_{false};
    std::mutex mutex_;
    std::vector<class TileAsk*> waiting_;
};

// One tile somebody asked for. The first to answer, refuse or give it up decides; what comes later is not heard.
class TileAsk {
public:
    bool done() const;
    bool answer(TileRef tile);
    bool refuse(const TileError& why);

    // Called once with the decision: at once if there is one, else by whoever makes it.
    void then(std::function<void(const TileAsk&)> call);

    // Waits, and throws the reason when there is no tile. With a gate it gives up when that is closed; the tile may still come.
    TileRef wait(Gate* until = nullptr);

    // Of one that is done.
    const TileRef& tile() const { return tile_; }
    const std::optional<TileError>& failure() const { return failure_; }

private:
    friend class Gate;
    bool decide(const std::function<void()>& how);
    mutable std::mutex mutex_;
    std::condition_variable changed_;
    bool done_ = false;
    TileRef tile_;
    std::optional<TileError> failure_;
    std::vector<std::function<void(const TileAsk&)>> calls_;
};

// Where the tile of a column comes from.
class TileSource {
public:
    virtual ~TileSource() = default;
    virtual TileRef tile(int32_t x, int32_t z) = 0;  // throws TileError
};

}  // namespace stonebreak::terrain
