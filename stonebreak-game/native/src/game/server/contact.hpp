// What blocks do to creatures that touch them: cacti sting, and the points of spiked walls prick and throw back. For players the health of players
// does it.
#pragma once

#include "game/living/entities.hpp"
#include "game/world/world.hpp"

#include <optional>

namespace stonebreak::server {

class Contact {
public:
    void tick(const World& world, living::Entities& entities, float seconds);

private:
    float cactus_ = 0;
    float spikes_ = 0;
};

// The way the points lean of the first spiked wall on whose points this body is; nothing: it is on none.
std::optional<Vec3f> points_at(const World& world, const double box[6]);

}  // namespace stonebreak::server
