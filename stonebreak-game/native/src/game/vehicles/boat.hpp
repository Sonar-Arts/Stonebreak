// The dinghy: two seats, two oars, and water under it. The server has it and its seats; while a player rows it his own machine moves it and reports it.
#pragma once

#include "game/vehicles/seats.hpp"

#include <optional>
#include <string>
#include <string_view>

namespace stonebreak::vehicles {

// Its waterline: so high over its position, just under the top of the floorboards.
constexpr float kWaterline = 0.1f;

class Boat final : public sbg_entity {
public:
    Boat(const sbg_entity_desc& desc, float yaw);

    sbg_boat b{};

    int32_t tick(float seconds) override;
    bool keep(saves::EntityRecord&) override { return true; }  // its values are all of it: its health is the hits it still takes
    void restored(const saves::EntityRecord& from) override;

    void row(float left, float right, float power, float seconds);
    void moved(const Vec3d& to, float yaw, float left, float right);
    void show(float seconds);
    void oars(float left, float right);

    bool free(int32_t seat) const;
    int32_t board(int32_t player);  // the seat, or -1
    int32_t seat_of(int32_t player) const;
    void leave(int32_t player);
    bool take(Entity& creature);
    void empty();
    void forget() { creature_[0] = creature_[1] = Ref(); }

    bool hit();
    void set_hits(int32_t hits);

    std::string text() const;
    void read(std::string_view text);

    float cross(const Vec3d& from, const Vec3f& direction) const;

private:
    Entity* sitting(int32_t seat) const;  // the creature there; it gave the seat up when it is dead or carried by something else
    void move_x(const World& world, float seconds);
    void move_z(const World& world, float seconds);
    void move_y(const World& world, float seconds);

    Vec3d last_;  // where it was a tick ago
    Ref creature_[SBG_BOAT_SEATS];
};

Boat& boat_of(Entity& e);
const Boat& boat_of(const Entity& e);
Boat* as_boat(Entity* e);  // null: it is none

// (x, y, z) of its model as it lies.
Vec3f turned(const Vec3f& v, float yaw);

float power_of(int32_t strength);

// The height of the water at a place, near a hull that is so high.
std::optional<double> water_at(const living::Place& place, double x, double y, double z);
// Whether a hull there would be in something solid.
bool hull_blocked(const World& world, double x, double y, double z);
// Where a boat comes to that is put on a block.
std::optional<Vec3d> spot_on(const living::Place& place, int64_t x, int64_t y, int64_t z);
// Beside it, left before right, or on it when both sides are walled in.
Vec3d beside(const Boat& boat);

// ---- Oars (oars.cpp)
float oar(float pull);
float thrust(float left, float right);
float turn_right(float left, float right);
int32_t oar_steps(float pull);
float oar_of_steps(int32_t steps);
void row_oars(sbg_stroke& s, float left, float right, float seconds);

}  // namespace stonebreak::vehicles
