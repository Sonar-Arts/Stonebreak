// stonebreak/player.h
#include "game/abi.hpp"
#include "game/player/placing.hpp"
#include "game/player/player.hpp"

#include <algorithm>
#include <cmath>
#include <limits>
#include <optional>

using namespace stonebreak;
using abi::guard;
using abi::need;

namespace {

const Content& of(sbg_content* c) { return need(c, "content").content; }
cp_world* physics_of(void* p) { return static_cast<cp_world*>(p); }
std::optional<Cells> cells_of(const sbg_cells* c) { return c == nullptr ? std::nullopt : std::optional<Cells>(std::in_place, c); }
placing::At at(const int32_t p[3]) { return {p[0], p[1], p[2]}; }

int32_t give(const placing::Placement& p, sbg_placement* out) {
    if (out != nullptr) *out = {p.what, {p.at[0], p.at[1], p.at[2]}, p.block, p.layers};
    return p.what;
}

}  // namespace

// ---- the camera ------------------------------------------------------------------------------------------------------------------------

void sbg_camera_reset(sbg_camera* camera) {
    if (camera != nullptr) player::reset(*camera);
}
void sbg_camera_turn(sbg_camera* camera, float yaw, float pitch) {
    if (camera != nullptr) player::turn(*camera, yaw, pitch);
}
void sbg_camera_look(sbg_camera* camera, float yaw, float pitch) {
    if (camera != nullptr) player::look(*camera, yaw, pitch);
}
void sbg_camera_shake(sbg_camera* camera, float yaw, float pitch, float roll) {
    if (camera != nullptr) player::shake(*camera, yaw, pitch, roll);
}
void sbg_camera_shoot(sbg_camera* camera, const double eye[3], const double target[3], float roll) {
    if (camera != nullptr && eye != nullptr && target != nullptr) player::shoot(*camera, player::vec(eye), player::vec(target), roll);
}
void sbg_camera_matrix(const sbg_camera* camera, const float eye[3], int32_t shaken, float out[16]) {
    if (camera != nullptr && eye != nullptr && out != nullptr) player::matrix(*camera, player::vec(eye), shaken != 0, out);
}
void sbg_camera_heading(const sbg_camera* camera, int32_t keys, float out[3]) {
    if (camera != nullptr && out != nullptr) player::put(player::heading(*camera, keys), out);
}

// ---- the body --------------------------------------------------------------------------------------------------------------------------

int32_t sbg_player_step(sbg_player* p, sbg_content* content, const sbg_cells* cells, void* physics, int32_t parts, float dt, float time) {
    return guard(SBG_ERROR, [&] {
        const std::optional<Cells> around = cells_of(cells);
        player::step(need(p, "player"), around ? &of(content) : nullptr, around ? &*around : nullptr, physics_of(physics), parts, dt, time);
        return SBG_OK;
    });
}
void sbg_player_press(sbg_player* p, const sbg_camera* camera, int32_t keys, float factor, float dt, float time) {
    if (p != nullptr && camera != nullptr) player::press(*p, *camera, keys, factor, dt, time);
}
void sbg_player_jump(sbg_player* p, int32_t held, int32_t flying, float dt, float time) {
    if (p != nullptr) player::jump(*p, held != 0, flying != 0, dt, time);
}
int32_t sbg_player_tap(sbg_player* p, float time) { return p != nullptr && player::tap(*p, time) ? 1 : 0; }
void sbg_player_let_fly(sbg_player* p, int32_t may) {
    if (p != nullptr) player::let_fly(*p, may != 0);
}
void sbg_player_climb(sbg_player* p, int32_t down, int32_t fast) {
    if (p == nullptr || p->flying == 0) return;
    const float speed = fast != 0 ? SBG_FLY_VERTICAL_SPEED * 2.0f : SBG_FLY_VERTICAL_SPEED;
    p->vy = down != 0 ? -speed : speed;
}
void sbg_player_spectate(sbg_player* p, int32_t on) {
    if (p != nullptr) player::spectate(*p, on != 0);
}
void sbg_player_put(sbg_player* p, double x, double y, double z) {
    if (p == nullptr) return;
    p->x = x;
    p->y = y;
    p->z = z;
    player::forget(*p, SBG_FORGET_MOTION);
}
void sbg_player_forget(sbg_player* p, int32_t what) {
    if (p != nullptr) player::forget(*p, what);
}
int32_t sbg_player_eyes_wet(const sbg_player* p, sbg_content* content, const sbg_cells* cells, float eye_height) {
    return guard(SBG_ERROR, [&] { return player::eyes_wet(need(p, "player"), of(content), Cells(cells), eye_height) ? 1 : 0; });
}
int32_t sbg_player_stuck(const sbg_player* p, void* physics) {
    return guard(SBG_ERROR, [&] { return player::stuck(need(p, "player"), physics_of(physics)) ? 1 : 0; });
}
float sbg_player_speed(const sbg_player* p) {
    return p == nullptr ? 0.0f : static_cast<float>(std::sqrt(static_cast<double>(p->vx * p->vx + p->vz * p->vz)));
}
int32_t sbg_player_see(const sbg_player* p, sbg_camera* camera, void* physics, float eye_height, float drop, int32_t from_behind) {
    return guard(SBG_ERROR, [&] {
        player::see(need(p, "player"), need(camera, "camera"), physics_of(physics), eye_height, drop, from_behind != 0);
        return SBG_OK;
    });
}
float sbg_player_land(sbg_player* p, int32_t safe, int32_t spared) { return p == nullptr ? 0.0f : player::land(*p, safe != 0, spared != 0); }
int32_t sbg_player_sting(sbg_player* p, sbg_content* content, const sbg_cells* cells, float dt) {
    return guard(SBG_ERROR, [&] { return player::sting(need(p, "player"), of(content), Cells(cells), dt) ? 1 : 0; });
}
int32_t sbg_touches_cactus(sbg_content* content, const sbg_cells* cells, const double box[6]) {
    return guard(SBG_ERROR, [&] { return player::touches_cactus(of(content), Cells(cells), &need(box, "box")) ? 1 : 0; });
}
int32_t sbg_night_step(sbg_night* night, int32_t asleep, int64_t today, float dt) { return night != nullptr && player::night(*night, asleep != 0, today, dt) ? 1 : 0; }

// ---- rays ------------------------------------------------------------------------------------------------------------------------------

int32_t sbg_ray_cast(void* physics, const double from[3], const float direction[3], float most, int32_t what, sbg_ray_hit* out) {
    return guard(SBG_ERROR, [&] {
        return player::cast(physics_of(physics), player::vec(&need(from, "start")), player::vec(&need(direction, "direction")), most, what, need(out, "hit")) ? 1 : 0;
    });
}
float sbg_ray_length(sbg_content* content, const sbg_cells* cells, void* physics, const double from[3], const float direction[3], float most, int32_t what,
                     int32_t through_leaves) {
    return guard(std::numeric_limits<float>::max(), [&] {
        const Vec3d start = player::vec(&need(from, "start"));
        const Vec3f along = player::vec(&need(direction, "direction"));
        if (through_leaves == 0) return player::length(physics_of(physics), start, along, most, what);
        return player::length_through_leaves(of(content), Cells(cells), physics_of(physics), start, along, most, what);
    });
}
int32_t sbg_ray_beside(const sbg_ray_hit* hit, int32_t out[3]) {
    const auto cell = hit == nullptr ? std::nullopt : player::beside(*hit);
    if (cell && out != nullptr) std::copy(cell->begin(), cell->end(), out);
    return cell ? 1 : 0;
}
void sbg_ray_aim(const sbg_camera* camera, void* physics, const double from[3], float out[3]) {
    guard(SBG_ERROR, [&] {
        player::put(player::aim(need(camera, "camera"), physics_of(physics), player::vec(&need(from, "start"))), &need(out, "result"));
        return SBG_OK;
    });
}
void sbg_ray_muzzle(void* physics, const double eye[3], const double* tip, double out[3]) {
    guard(SBG_ERROR, [&] {
        const std::optional<Vec3d> from = tip == nullptr ? std::nullopt : std::optional(player::vec(tip));
        player::put(player::muzzle(physics_of(physics), player::vec(&need(eye, "eye")), from ? &*from : nullptr), &need(out, "result"));
        return SBG_OK;
    });
}

int64_t sbg_box_owner(int32_t x, int32_t y, int32_t z) { return static_cast<int64_t>(player::owner_of(x, y, z)); }
void sbg_box_block(int64_t owner, int32_t out[3]) {
    if (out == nullptr) return;
    const auto block = player::block_of(static_cast<uint64_t>(owner));
    std::copy(block.begin(), block.end(), out);
}

// ---- breaking and placing ---------------------------------------------------------------------------------------------------------------

int32_t sbg_break_hold(sbg_break* now, sbg_content* content, const sbg_cells* cells, const sbg_ray_hit* hit) {
    return guard(SBG_ERROR, [&] { return player::hold(need(now, "break"), of(content), Cells(cells), hit); });
}
int32_t sbg_break_step(sbg_break* now, sbg_content* content, const sbg_cells* cells, const sbg_ray_hit* hit, int32_t tool, float dt) {
    return guard(SBG_ERROR, [&] { return player::step(need(now, "break"), of(content), Cells(cells), hit, tool, dt); });
}

int32_t sbg_player_place(const sbg_world* world, const sbg_placer* placer, const sbg_ray_hit* hit, int32_t item, sbg_placement* out, char* state, int32_t cap) {
    return guard(SBG_ERROR, [&] {
        const placing::Placement made = placing::place(need(world, "world"), need(placer, "placer"), need(hit, "hit"), item);
        if (abi::give(std::string_view(made.state.value_or("")), state, cap) >= cap) throw Error("no room for the state " + made.state.value_or(""));
        return give(made, out);
    });
}
int32_t sbg_place_water(const sbg_world* world, const sbg_placer* placer, const sbg_ray_hit* hit, sbg_placement* out) {
    return guard(SBG_ERROR, [&] { return give(placing::pour(need(world, "world"), need(placer, "placer"), need(hit, "hit")), out); });
}
int32_t sbg_place_scoop(const sbg_world* world, const sbg_ray_hit* hit) {
    return guard(SBG_ERROR, [&] { return placing::scoop(need(world, "world"), need(hit, "hit")) ? 1 : 0; });
}
int32_t sbg_place_fits(const sbg_world* world, const sbg_placer* placer, const int32_t cell[3], int32_t block) {
    return guard(SBG_ERROR, [&] { return placing::fits(need(world, "world"), need(placer, "placer"), at(&need(cell, "cell")), block) ? 1 : 0; });
}
int32_t sbg_block_is_bush_ground(sbg_content* content, int32_t block) {
    return guard(SBG_ERROR, [&] { return placing::bush_ground(of(content), block) ? 1 : 0; });
}
int32_t sbg_place_settle(sbg_content* content, const sbg_cells* cells, const int32_t cell[3], int32_t block, int32_t before, const char* proposed, double placer_x,
                         double placer_z, float placer_yaw, sbg_settled* out, char* state, int32_t cap) {
    return guard(SBG_ERROR, [&] {
        const placing::Settled s = placing::settle(of(content), Cells(cells), at(&need(cell, "cell")), block, before, abi::maybe(proposed), {placer_x, placer_z, placer_yaw});
        need(out, "result") = {s.refused ? 1 : 0, s.state ? 1 : 0, s.facing, s.told ? 1 : 0};
        return abi::give(s.state, state, cap);
    });
}
