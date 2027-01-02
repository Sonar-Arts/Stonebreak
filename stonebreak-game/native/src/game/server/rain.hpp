// Rain soaks the creatures it falls on, where players see it fall: by the same clouds, from the server's own weather and land. Whatever is over one
// keeps it dry, and so does snow.
#pragma once

#include "game/generation/terrain.hpp"
#include "game/living/entities.hpp"
#include "game/weather/clouds.hpp"
#include "game/weather/relief.hpp"
#include "game/weather/weather.hpp"
#include "game/world/world.hpp"

#include <atomic>
#include <thread>
#include <vector>

namespace stonebreak::server {

class Rain {
public:
    Rain(const World& world, generation::Terrain& terrain, const Weather& weather, int64_t seed);
    ~Rain() { close(); }
    Rain(const Rain&) = delete;
    Rain& operator=(const Rain&) = delete;

    void tick(living::Entities& entities, float seconds);
    void close();

private:
    std::vector<bool> on(const std::vector<Vec3d>& feet) const;
    double cover(const Vec3d& at) const;
    bool snows(const Vec3d& at) const;
    void work();

    const World& world_;
    generation::Terrain& terrain_;
    const Weather& weather_;
    const CloudField field_;
    TerrainRelief relief_{0};  // the ground the clouds meet, a tile around each creature
    float since_ = 0;
    std::atomic<bool> closed_{false};
    std::thread worker_;       // works out the tiles; begins with the first creature
};

}  // namespace stonebreak::server
