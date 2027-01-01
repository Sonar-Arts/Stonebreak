// The player's own body (stonebreak/player.h): what its files share.
#pragma once

#include "game/cells.hpp"
#include "game/engine.hpp"
#include "game/handle.hpp"
#include "game/vec.hpp"
#include "stonebreak/player.h"

#include <array>
#include <optional>

namespace stonebreak::player {

inline Vec3f vec(const float v[3]) { return {v[0], v[1], v[2]}; }
inline Vec3d vec(const double v[3]) { return {v[0], v[1], v[2]}; }
inline void put(const Vec3f& v, float out[3]) {
    out[0] = v.x;
    out[1] = v.y;
    out[2] = v.z;
}
inline void put(const Vec3d& v, double out[3]) {
    out[0] = v.x;
    out[1] = v.y;
    out[2] = v.z;
}

inline const sbg_view& view(const sbg_camera& c) { return c.cinematic != 0 ? c.scene : c.own; }

// ---- body.cpp ----
// `cells` may be null, no world, and then `content` too.
void step(sbg_player& p, const Content* content, const Cells* cells, cp_world* physics, int32_t parts, float dt, float time);
bool eyes_wet(const sbg_player& p, const Content& content, const Cells& cells, float eye_height);
bool stuck(const sbg_player& p, cp_world* physics);
float land(sbg_player& p, bool safe, bool spared);
bool touches_cactus(const Content& content, const Cells& cells, const double box[6]);
bool sting(sbg_player& p, const Content& content, const Cells& cells, float dt);
bool night(sbg_night& n, bool asleep, int64_t today, float dt);

inline bool fresh_from_water(const sbg_player& p) { return p.since_water < SBG_WATER_EXIT_SECONDS; }

// ---- keys.cpp ----
void press(sbg_player& p, const sbg_camera& camera, int32_t keys, float factor, float dt, float time);
void jump(sbg_player& p, bool held, bool flying, float dt, float time);
bool tap(sbg_player& p, float time);
void let_fly(sbg_player& p, bool may);
void spectate(sbg_player& p, bool on);
void forget(sbg_player& p, int32_t what);

// ---- camera.cpp ----
void reset(sbg_camera& c);
void look(sbg_camera& c, float yaw, float pitch);
void turn(sbg_camera& c, float yaw, float pitch);
void shake(sbg_camera& c, float yaw, float pitch, float roll);
void shoot(sbg_camera& c, const Vec3d& eye, const Vec3d& target, float roll);
void matrix(const sbg_camera& c, const Vec3f& eye, bool shaken, float out[16]);
Vec3f heading(const sbg_camera& c, int32_t keys);
void see(const sbg_player& p, sbg_camera& c, cp_world* physics, float eye_height, float drop, bool from_behind);

// ---- rays.cpp ----
bool cast(cp_world* physics, const Vec3d& from, const Vec3f& direction, float most, int32_t what, sbg_ray_hit& out);
float length(cp_world* physics, const Vec3d& from, const Vec3f& direction, float most, int32_t what);
float length_through_leaves(const Content& content, const Cells& cells, cp_world* physics, const Vec3d& from, const Vec3f& direction, float most, int32_t what);
uint64_t owner_of(int32_t x, int32_t y, int32_t z);
std::array<int32_t, 3> block_of(uint64_t owner);
std::optional<std::array<int32_t, 3>> beside(const sbg_ray_hit& hit);
// Of a cell with two halves along an axis: whether the face that was hit is the one of its open half, and which half what was hit is in.
bool hits_open_side(const sbg_ray_hit& hit, const sbg_half& half);
bool hits_high(const sbg_ray_hit& hit, int32_t axis);
Vec3f aim(const sbg_camera& camera, cp_world* physics, const Vec3d& from);
Vec3d muzzle(cp_world* physics, const Vec3d& eye, const Vec3d* tip);

// ---- breaking.cpp ----
int32_t hold(sbg_break& b, const Content& content, const Cells& cells, const sbg_ray_hit* hit);
int32_t step(sbg_break& b, const Content& content, const Cells& cells, const sbg_ray_hit* hit, int32_t tool, float dt);

}  // namespace stonebreak::player
