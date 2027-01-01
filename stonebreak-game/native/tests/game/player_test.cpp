// The player's body where nothing is in its way: what moves it, the camera, a night, and what is refused. Java compares the rest with the game it
// was (PlayerMovementParityTest, PlayerReachParityTest, PlayerCameraParityTest).
#include "check.hpp"

#include "stonebreak/player.h"

#include <cfloat>
#include <cmath>
#include <limits>

namespace {

constexpr float kFrame = 1.0f / 60;

bool near(float a, float b) { return std::abs(a - b) < 1e-4f; }

sbg_camera camera() {
    sbg_camera c{};
    sbg_camera_reset(&c);
    return c;
}

void falls_and_lands() {
    sbg_player p{};
    sbg_player_put(&p, 1, 50, 2);
    p.since_water = 10;
    CHECK(p.fall_from == 50 && p.y == 50);
    float time = 1;
    for (int i = 0; i < 60; i++) CHECK(sbg_player_step(&p, nullptr, nullptr, nullptr, SBG_STEP_ALL, kFrame, time += kFrame) == SBG_OK);
    CHECK(p.y < 50 - 15 && p.vy < -30 && p.x == 1 && p.z == 2);
    CHECK(sbg_player_land(&p, 0, 0) == 0 && p.falling == 1 && p.fall_from == 50);
    p.y = 40;
    p.on_ground = 1;
    CHECK(near(sbg_player_land(&p, 0, 0), 3) && p.falling == 0 && p.fall_from == 40);  // 10 blocks, 4 of them free
    CHECK(sbg_player_land(&p, 0, 0) == 0);

    p.on_ground = 0;
    p.vy = -5;
    sbg_player_land(&p, 0, 0);
    p.y = 10;
    CHECK(sbg_player_land(&p, 1, 0) == 0 && p.fall_from == 10);  // caught himself flying
    p.falling = 1;
    p.on_ground = 1;
    p.fall_from = 90;
    CHECK(sbg_player_land(&p, 0, 1) == 0 && p.falling == 0 && p.fall_from == 10);  // spared
}

void keys_move_it() {
    const sbg_camera c = camera();
    sbg_player p{};
    p.since_water = 10;
    p.on_ground = 1;
    sbg_player_press(&p, &c, SBG_KEY_FORWARD, 1, kFrame, 5);
    CHECK(near(p.vz, -SBG_MOVE_SPEED * kFrame) && near(p.vx, 0) && near(sbg_player_speed(&p), SBG_MOVE_SPEED * kFrame));
    sbg_player_press(&p, &c, SBG_KEY_JUMP, 1, kFrame, 5);
    CHECK(p.vy == SBG_JUMP_SPEED && p.on_ground == 0);
    p.vy = 0;
    sbg_player_press(&p, &c, SBG_KEY_JUMP, 1, kFrame, 5.1f);
    CHECK(p.vy == 0);  // held, not pressed again
    sbg_player_press(&p, &c, 0, 1, kFrame, 5.2f);
    p.can_double_jump = 1;
    sbg_player_press(&p, &c, SBG_KEY_JUMP, 1, kFrame, 5.3f);
    CHECK(p.vy == SBG_JUMP_SPEED && p.double_jumped == 1);

    float to[3];
    sbg_camera_heading(&c, SBG_KEY_FORWARD | SBG_KEY_BACKWARD, to);
    CHECK(to[0] == 0 && to[1] == 0 && to[2] == 0);
    sbg_camera_heading(&c, SBG_KEY_RIGHT, to);
    CHECK(near(to[0], 1) && to[1] == 0);
}

void flies_and_spectates() {
    sbg_player p{};
    CHECK(sbg_player_tap(&p, 1) == 0 && sbg_player_tap(&p, 1.1f) == 0);  // it may not
    sbg_player_let_fly(&p, 1);
    CHECK(sbg_player_tap(&p, 10) == 0 && sbg_player_tap(&p, 10.2f) == 1 && p.flying == 1);
    sbg_player_climb(&p, 1, 1);
    CHECK(p.vy == -2 * SBG_FLY_VERTICAL_SPEED);
    p.vx = 48;
    sbg_player_let_fly(&p, 0);
    CHECK(p.flying == 0 && p.can_fly == 0 && p.vy == 0 && near(p.vx, SBG_MOVE_SPEED));
    sbg_player_climb(&p, 0, 0);
    CHECK(p.vy == 0);

    sbg_player_spectate(&p, 1);
    CHECK(p.spectating == 1 && p.flying == 1 && p.can_fly == 1);
    sbg_player_spectate(&p, 1);
    sbg_player_spectate(&p, 0);
    CHECK(p.spectating == 0 && p.flying == 0 && p.can_fly == 0);
}

void camera_looks() {
    sbg_camera c = camera();
    CHECK(c.yaw == -90 && near(c.own.front[2], -1) && near(c.own.right[0], 1) && near(c.own.up[1], 1));
    sbg_camera_turn(&c, 90, 500);
    CHECK(c.yaw == 0 && c.pitch == 89);
    const double eye[3] = {1, 2, 3}, target[3] = {1, 2, 9};
    sbg_camera_shoot(&c, eye, target, 0);
    CHECK(c.cinematic == 1 && c.scene.z == 3 && near(c.scene.front[2], 1));
    sbg_camera_turn(&c, 5, 5);
    CHECK(c.yaw == 0);
    sbg_camera_shoot(&c, eye, eye, 0);  // nowhere to look: as before
    CHECK(near(c.scene.front[2], 1));
    sbg_camera_shake(&c, std::numeric_limits<float>::quiet_NaN(), 1, std::numeric_limits<float>::infinity());
    CHECK(c.shake[0] == 0 && c.shake[1] == 1 && c.shake[2] == 0);

    sbg_camera first{};
    sbg_camera_shoot(&first, eye, eye, 0);
    CHECK(near(first.scene.front[2], -1));
    const float at[3] = {0, 0, 0};
    float m[16];
    sbg_camera_matrix(&first, at, 1, m);
    for (int i = 0; i < 16; i++) CHECK(near(m[i], i % 5 == 0 ? 1 : 0));
}

void sleeps() {
    sbg_night n{};
    CHECK(sbg_night_step(&n, 1, 4, 1) == 0 && sbg_night_step(&n, 0, 4, 1) == 0 && sbg_night_step(&n, 0, 5, 1) == 1 && sbg_night_step(&n, 0, 5, 1) == 0);
    sbg_night_step(&n, 1, 5, 1);
    for (int i = 0; i < 6; i++) CHECK(sbg_night_step(&n, 0, 5, 1) == 0);
    CHECK(sbg_night_step(&n, 0, 6, 1) == 0);  // too late
}

void without_a_world() {
    const double from[3] = {0, 0, 0};
    const float along[3] = {1, 0, 0};
    sbg_ray_hit hit;
    CHECK(sbg_ray_cast(nullptr, from, along, 5, SBG_RAY_PICK, &hit) == 0 && hit.kind == 0 && hit.aimed == 0);
    CHECK(sbg_ray_length(nullptr, nullptr, nullptr, from, along, 5, SBG_RAY_SIGHT, 0) == FLT_MAX);
    CHECK(sbg_ray_cast(nullptr, from, along, 5, 99, &hit) == SBG_ERROR);
    CHECK(sbg_ray_cast(nullptr, nullptr, along, 5, SBG_RAY_PICK, &hit) == SBG_ERROR);
    int32_t cell[3];
    CHECK(sbg_ray_beside(&hit, cell) == 0 && sbg_ray_beside(nullptr, cell) == 0);
    hit.kind = 1;
    hit.aimed = 1;
    hit.face = 3;
    hit.block[1] = 7;
    CHECK(sbg_ray_beside(&hit, cell) == 1 && cell[1] == 8);

    for (const int32_t x : {-16777216, -1, 0, 5, 16777215}) {
        const int64_t owner = sbg_box_owner(x, -384, -x);
        sbg_box_block(owner, cell);
        CHECK(owner < 0 && cell[0] == x && cell[1] == -384 && cell[2] == -x);
    }

    sbg_player p{};
    CHECK(sbg_player_stuck(&p, nullptr) == 0);
    CHECK(sbg_player_step(nullptr, nullptr, nullptr, nullptr, SBG_STEP_ALL, kFrame, 0) == SBG_ERROR);
    sbg_cells cells{};
    cells.block = [](void*, int64_t, int64_t, int64_t) { return 0; };
    CHECK(sbg_player_step(&p, nullptr, &cells, nullptr, SBG_STEP_ALL, kFrame, 0) == SBG_ERROR);  // cells of no content
    sbg_break b{};
    CHECK(sbg_break_hold(&b, nullptr, &cells, nullptr) == SBG_ERROR);
    sbg_placement placed;
    sbg_placer who{};
    char state[8];
    CHECK(sbg_player_place(nullptr, &who, &hit, 1, &placed, state, 8) == SBG_ERROR);
    sbg_camera_reset(nullptr);
    sbg_player_press(nullptr, nullptr, 0, 1, 1, 1);
    CHECK(sbg_night_step(nullptr, 1, 1, 1) == 0);
}

}  // namespace

int main() {
    falls_and_lands();
    keys_move_it();
    flies_and_spectates();
    camera_looks();
    sleeps();
    without_a_world();
    return report();
}
