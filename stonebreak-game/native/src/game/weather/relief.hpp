// The ground as the clouds meet it: coarse tiles of it around the places that matter, and how they move cloud. Terrain does not drift with the wind, so
// this lies in the world, not in cloud space.
#pragma once

#include "game/weather/clouds.hpp"

#include <condition_variable>
#include <map>
#include <memory>
#include <mutex>
#include <optional>
#include <set>
#include <shared_mutex>
#include <vector>

namespace stonebreak {

using Ground = sbg_relief_sample;

namespace flow {

struct Steer {
    float shift_x, shift_z;
    float coverage;
};
// From the smoothed height and its slope, at one altitude for the whole column, so that a cloud moves as one piece and is not sheared into smears.
std::optional<Steer> steer(float smooth, float grad_x, float grad_z);
// What of that a cloud of this mass takes.
std::optional<Steer> around(const Ground& ground, float mass);
Column above_ground(const Column& column, float height);
// The cloud over a place as rain and lightning see it. cloudColumnAt in cloud_field.glsl.
Column column(const CloudField& field, const Bias& local, const Ground& ground, double x, double z, double seconds);

}  // namespace flow

struct TilePos {
    int32_t x = 0, z = 0;
    auto operator<=>(const TilePos&) const = default;
};

// Any thread may ask it and say where it is needed; one thread of the host's works in next().
class TerrainRelief {
public:
    static constexpr int32_t CELLS = SBG_RELIEF_TILE;
    using Tile = std::vector<float>;  // [channel][z][x]

    explicit TerrainRelief(int32_t radius) : radius_(radius) {}

    void focus(std::set<TilePos> places);
    static TilePos tile_of(double x, double z);
    void close();

    // The next tile whose heights are needed; nothing once it is closed.
    std::optional<TilePos> next();
    void heights(TilePos tile, const int32_t* of);  // [x][z]

    std::shared_ptr<const Tile> tile(TilePos at) const;
    Ground at(double x, double z) const;

    // From heights [z][x] of the tile and SBG_RELIEF_MARGIN around it.
    static Tile derive(std::span<const float> heights);

private:
    std::optional<TilePos> work(const std::set<TilePos>& places, bool& done);
    std::vector<float> around(TilePos tile) const;

    const int32_t radius_;

    std::mutex mutex_;  // of what is asked of it
    std::condition_variable changed_;
    std::set<TilePos> places_;
    bool closed_ = false;

    std::map<TilePos, std::vector<float>> raw_;  // [z][x]; only next() and heights()

    mutable std::shared_mutex tiles_mutex_;
    std::map<TilePos, std::shared_ptr<const Tile>> tiles_;
};

}  // namespace stonebreak
