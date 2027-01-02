#include "game/server/rain.hpp"

#include "game/error.hpp"
#include "game/java_math.hpp"
#include "game/weather/surface.hpp"

#include <algorithm>
#include <limits>
#include <set>

namespace stonebreak::server {

namespace {

constexpr float kEvery = 1.0f;        // seconds; well under how long one stays soaked, so that nobody dries in steady rain
constexpr double kOpenCover = 1.0;    // so much over the feet is only what one stands in
constexpr float kSoaked = 6.0f;       // seconds
constexpr float kLeastRain = 0.05f;
constexpr int32_t kTile = SBG_RELIEF_TILE, kCell = SBG_CLOUD_CELL;

}  // namespace

Rain::Rain(const World& world, generation::Terrain& terrain, const Weather& weather, int64_t seed)
    : world_(world), terrain_(terrain), weather_(weather), field_(seed, std::numeric_limits<float>::quiet_NaN()) {}

void Rain::tick(living::Entities& entities, float seconds) {
    since_ += seconds;
    if (since_ < kEvery) return;
    since_ = 0;
    const std::vector<living::Ref> creatures = entities.find(-1, true, nullptr, -1);
    std::vector<Vec3d> feet;
    std::set<TilePos> tiles;
    for (const living::Ref& e : creatures) {
        feet.push_back(e->at());
        tiles.insert(TerrainRelief::tile_of(e->s.x, e->s.z));
    }
    const std::vector<bool> soaked = on(feet);
    for (size_t i = 0; i < soaked.size(); ++i) {
        if (soaked[i]) creatures[i]->affect(SBG_EFFECT_SOAKED, kSoaked, 0, -1);
    }
    if (!worker_.joinable() && !tiles.empty() && !closed_) worker_ = std::thread([this] { work(); });
    relief_.focus(std::move(tiles));
}

std::vector<bool> Rain::on(const std::vector<Vec3d>& feet) const {
    std::vector<bool> out(feet.size());
    const Weather::Now now = weather_.now();
    for (size_t i = 0; i < feet.size(); ++i) {
        const Vec3d& at = feet[i];
        if (cover(at) > kOpenCover) continue;
        const Column c = flow::column(field_, field_.bias(now.mode, now.zones, at.x, at.z, now.seconds), relief_.at(at.x, at.z), at.x, at.z, now.seconds);
        out[i] = clouds::rain(c) >= kLeastRain && at.y < static_cast<double>(c.top_y) && !snows(at);
    }
    return out;
}

// Of what is over it. Where the land is not loaded it counts as it was seen last, or as it would be made.
double Rain::cover(const Vec3d& at) const {
    int64_t top = world_.min_y();
    const int64_t x = java::floor_long(at.x), z = java::floor_long(at.z);
    if (world_.closed()) return surface::cover(SBG_SURFACE_UNKNOWN, at.y);
    cv_top_y(world_.voxels(), x, z, &top);
    return surface::cover(surface::ground(top, true), at.y);
}

bool Rain::snows(const Vec3d& at) const {
    const int64_t x = java::floor_long(at.x), z = java::floor_long(at.z);
    int64_t top = world_.min_y();
    if (!world_.closed()) cv_top_y(world_.voxels(), x, z, &top);
    const int32_t ground = surface::ground(top, world_.known({x, std::max(world_.min_y() + 1, top) - 1, z}));
    if (ground == SBG_SURFACE_UNKNOWN || ground <= world_.min_y()) return false;
    const int32_t block = world_.block({x, ground - 1, z});
    return block == world_.blocks().SNOW || block == world_.blocks().SNOWY_DIRT || block == world_.blocks().ICE;
}

void Rain::work() {
    std::vector<int32_t> heights(size_t{kTile} * kTile);
    bool warned = false;
    while (const auto tile = relief_.next()) {
        const int32_t* known = heights.data();
        try {
            terrain_.relief(int64_t{tile->x} * kTile * kCell + kCell / 2, int64_t{tile->z} * kTile * kCell + kCell / 2, kTile, kCell, heights.data());
        } catch (const std::exception& e) {
            // The tile stays flat. When the world closes that is as it should be.
            if (!warned && !closed_) log::warn(std::string("The relief is not known, and clouds ignore the land there: ") + e.what());
            warned = true;
            known = nullptr;
        }
        relief_.heights(*tile, known);
    }
}

void Rain::close() {
    closed_ = true;
    relief_.close();
    if (worker_.joinable()) worker_.join();
}

}  // namespace stonebreak::server
