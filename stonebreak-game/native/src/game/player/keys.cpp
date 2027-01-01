// What the keys do to the body: walking, swimming, jumping, flying.
#include "game/player/player.hpp"

#include "game/java_math.hpp"

#include <cmath>

namespace stonebreak::player {

namespace {

// A flight that ends must not carry its speed into a fall: nothing of it is left upward or downward, and along the ground no more than a walk has.
void shed(sbg_player& p) {
    p.vy = 0;
    const auto along = static_cast<float>(std::sqrt(static_cast<double>(p.vx * p.vx + p.vz * p.vz)));
    if (along > SBG_MOVE_SPEED) {
        const float scale = SBG_MOVE_SPEED / along;
        p.vx *= scale;
        p.vz *= scale;
    }
}

float pace(const sbg_player& p, int32_t keys) {
    const bool sprint = (keys & SBG_KEY_SPRINT) != 0;
    if (p.flying != 0) return (keys & SBG_KEY_FAST) != 0 ? SBG_FLY_SPEED * 2.0f : SBG_FLY_SPEED;
    if (p.in_water != 0) return sprint ? SBG_SWIM_SPEED * SBG_SPRINT_FACTOR : SBG_SWIM_SPEED;
    if (sprint) return SBG_MOVE_SPEED * SBG_SPRINT_FACTOR;
    return p.on_ground != 0 ? SBG_MOVE_SPEED : SBG_MOVE_SPEED * 0.85f;
}

// The jump key, held, is jump's.
void swim(sbg_player& p, int32_t keys, float dt, float time) {
    if (p.flying != 0 || (keys & SBG_KEY_JUMP) != 0 || p.in_water == 0) return;
    if ((keys & SBG_KEY_DOWN) != 0) {
        p.vy -= SBG_WATER_SINK * dt;
        return;
    }
    if (p.vy < SBG_WATER_DRIFT_SPEED) p.vy = java::min(SBG_WATER_DRIFT_SPEED, p.vy + SBG_WATER_DRIFT * dt);
    if (p.submersion < SBG_WATER_BOB_DEPTH) {
        const float bob = static_cast<float>(java::sin(static_cast<double>(time * SBG_WATER_BOB_SPEED))) * SBG_WATER_BOB;
        p.vy += bob * dt;
    }
}

}  // namespace

void press(sbg_player& p, const sbg_camera& camera, int32_t keys, float factor, float dt, float time) {
    const sbg_view& v = view(camera);
    const Vec3f front = Vec3f{v.front[0], 0, v.front[2]}.normalized();
    const Vec3f right = Vec3f{v.right[0], 0, v.right[2]}.normalized();
    float speed = pace(p, keys);
    speed *= factor;
    if (p.in_water != 0 && p.flying == 0) {
        speed *= java::max(SBG_LEAST_SWIM_CONTROL, 1.0f - java::min(1.0f, p.current / SBG_CURRENT_LIMIT));
    }
    if ((keys & SBG_KEY_FORWARD) != 0) {
        p.vx += front.x * speed * dt;
        p.vz += front.z * speed * dt;
    }
    if ((keys & SBG_KEY_BACKWARD) != 0) {
        p.vx -= front.x * speed * dt;
        p.vz -= front.z * speed * dt;
    }
    if ((keys & SBG_KEY_RIGHT) != 0) {
        p.vx += right.x * speed * dt;
        p.vz += right.z * speed * dt;
    }
    if ((keys & SBG_KEY_LEFT) != 0) {
        p.vx -= right.x * speed * dt;
        p.vz -= right.z * speed * dt;
    }

    const bool up = (keys & SBG_KEY_JUMP) != 0;
    if (up && p.jump_held == 0 && p.spectating == 0) tap(p, time);
    jump(p, up, p.flying != 0, dt, time);
    swim(p, keys, dt, time);

    // No rise that is not a jump's own.
    const bool own_rise = time - p.jumped_at < SBG_JUMP_GRACE_SECONDS;
    const bool fresh = fresh_from_water(p);
    if (p.flying == 0 && p.in_water == 0 && p.on_ground == 0 && p.vy > 0 && (!own_rise || fresh)) {
        p.vy *= fresh ? 0.5f : 0.75f;
        if (up) p.vy *= 0.8f;
        if (p.vy > 1.0f) p.vy = 1.0f;
    }
}

void jump(sbg_player& p, bool held, bool flying, float dt, float time) {
    const bool stood = p.on_ground != 0, swims = p.in_water != 0;
    if (stood) p.double_jumped = 0;
    const bool pressed = held && p.jump_held == 0;
    if (pressed && !flying && !swims) {
        if (stood) {
            p.vy = SBG_JUMP_SPEED;
            p.on_ground = 0;
            p.jumped_at = time;
        } else if (p.can_double_jump != 0 && p.double_jumped == 0) {
            p.vy = SBG_JUMP_SPEED;
            p.double_jumped = 1;
            p.jumped_at = time;
            p.fall_from = p.y;
        }
    }
    if (!flying && swims) {
        if (pressed) p.vy += SBG_WATER_JUMP_BOOST;
        if (held) p.vy += SBG_WATER_BUOYANCY * dt;
    }
    // Let go on the way out of water.
    if (!held && p.jump_held != 0 && !flying && !stood && p.vy > 0 && (swims || p.was_in_water != 0)) p.vy *= 0.3f;
    p.jump_held = held ? 1 : 0;
}

bool tap(sbg_player& p, float time) {
    if (p.can_fly == 0) return false;
    if (!(time - p.tapped_at <= SBG_DOUBLE_TAP_SECONDS)) {
        p.tapped_at = time;
        return false;
    }
    p.flying = p.flying == 0 ? 1 : 0;
    if (p.flying != 0) {
        p.on_ground = 0;
        p.vy = 0;
    } else {
        shed(p);
    }
    p.tapped_at = 0;
    return true;
}

void let_fly(sbg_player& p, bool may) {
    p.can_fly = may ? 1 : 0;
    if (may) return;
    if (p.flying != 0) shed(p);
    p.flying = 0;
}

void spectate(sbg_player& p, bool on) {
    if (on == (p.spectating != 0)) return;
    p.spectating = on ? 1 : 0;
    if (on) {
        p.could_fly = p.can_fly;
        p.was_flying = p.flying;
        p.can_fly = 1;
        p.flying = 1;
    } else {
        let_fly(p, p.could_fly != 0);
        p.flying = p.was_flying;
    }
    p.falling = 0;
    p.fall_from = p.y;
}

void forget(sbg_player& p, int32_t what) {
    if ((what & SBG_FORGET_WATER) != 0) {
        p.in_water = p.was_in_water = p.entered_water = 0;
        p.splash = p.since_water = p.submersion = p.current = 0;
    }
    if ((what & SBG_FORGET_FLIGHT) != 0) {
        p.flying = 0;
        p.tapped_at = 0;
    }
    if ((what & SBG_FORGET_JUMP) != 0) {
        p.jump_held = p.double_jumped = 0;
        p.jumped_at = 0;
    }
    if ((what & SBG_FORGET_MOTION) != 0) {
        p.vx = p.vy = p.vz = 0;
        p.on_ground = p.falling = 0;
        p.fall_from = p.y;
    }
}

}  // namespace stonebreak::player
