// The world as entities meet it.
#pragma once

#include "game/engine.hpp"
#include "game/error.hpp"
#include "game/world/world.hpp"
#include "stonebreak/living.h"

#include <cstdint>
#include <memory>

namespace stonebreak::minds {
class Noises;
class Paths;
class Roster;
struct Around;
}  // namespace stonebreak::minds

namespace stonebreak::living {

// The lowest block there can be. What falls so far below it that nothing is left to land on goes.
constexpr double kBottom = -384 - 16;

// What bodies meet, and what they swim in (SBG_BODY_*).
constexpr uint32_t kCreatureMask = SBG_BODY_SOLID | SBG_BODY_DOOR_CELL;

class Place {
public:
    Place(const World* world, int32_t flags, const sbg_place_host& host);
    ~Place();
    Place(const Place&) = delete;
    Place& operator=(const Place&) = delete;

    const World* world() const { return world_; }
    bool shown() const { return (flags_ & SBG_PLACE_SHOWN) != 0; }
    bool scene() const { return (flags_ & SBG_PLACE_SCENE) != 0; }
    int64_t nanos() const { return host_.nanos(host_.user); }
    bool has_physics() const { return host_.physics != nullptr; }
    // With its doors as they are now; NULL where there is none.
    cp_world* physics() const { return host_.physics == nullptr ? nullptr : static_cast<cp_world*>(host_.physics(host_.user)); }
    // As it is, for what only asks about cells.
    cp_world* ground() const { return world_ != nullptr ? world_->physics() : host_.ground == nullptr ? nullptr : static_cast<cp_world*>(host_.ground(host_.user)); }
    float daylight() const { return host_.daylight == nullptr ? 1.0f : host_.daylight(host_.user); }

    // What its creatures hear, whom they know of, and who finds their ways (minds/); null where there is none.
    minds::Noises* noises() const;
    minds::Roster* roster() const;
    std::shared_ptr<minds::Roster> roster_kept() const;
    void watch(std::shared_ptr<minds::Roster> roster) const;
    std::shared_ptr<minds::Paths> paths(bool start) const;
    void end_paths() const;

private:
    const World* world_;
    int32_t flags_;
    sbg_place_host host_;
    std::unique_ptr<minds::Around> around_;
};

// Bodies in the physics are where they are from its own origin.
struct Origin {
    double x = 0, y = 0, z = 0;
    Origin() = default;
    explicit Origin(const cp_world* physics) {
        int64_t at[3] = {0, 0, 0};
        if (cp_get_origin(physics, at) == CP_OK) {
            x = static_cast<double>(at[0]);
            y = static_cast<double>(at[1]);
            z = static_cast<double>(at[2]);
        }
    }
};

}  // namespace stonebreak::living

struct sbg_place : stonebreak::living::Place {
    using Place::Place;
};
