#include "game/player/player.hpp"

#include "game/java_math.hpp"
#include "stonebreak/generation.h"

#include <array>
#include <cmath>
#include <string>

namespace stonebreak::player {

namespace {

constexpr float kHalf = SBG_PLAYER_WIDTH / 2;
constexpr float kLeftGround = -0.1f;  // the speed of a body that just walked off an edge, so that gravity takes over

bool wet(const Content& content, const Cells& cells, int64_t x, int64_t y, int64_t z) { return (content.rules(cells.block(x, y, z)) & SBG_HOLDS_WATER) != 0; }

// Any of it from the feet up, at the middle and near the four sides.
bool touches_water(const sbg_player& p, const Content& content, const Cells& cells) {
    constexpr float kInset = 0.1f;
    constexpr float kAround[5][2] = {{0, 0}, {0, -kHalf + kInset}, {0, kHalf - kInset}, {-kHalf + kInset, 0}, {kHalf - kInset, 0}};
    const double top = p.y + static_cast<double>(SBG_PLAYER_HEIGHT) - 0.05;
    // Heights above the feet: a small step added to a large y would come to a halt far from the ground.
    for (float up = 0.05f; p.y + static_cast<double>(up) <= top; up += 0.2f) {
        const int64_t y = java::floor_long(p.y + static_cast<double>(up));
        if (y < SBG_MIN_Y || y >= SBG_MAX_Y) continue;
        for (const auto& o : kAround) {
            if (wet(content, cells, java::floor_long(p.x + static_cast<double>(o[0])), y, java::floor_long(p.z + static_cast<double>(o[1])))) return true;
        }
    }
    return wet(content, cells, java::floor_long(p.x), java::floor_long(p.y + static_cast<double>(0.1f)), java::floor_long(p.z));
}

cp_fluid_sample measure(const sbg_player& p, cp_world* physics, float half_width) {
    cp_fluid_sample out{};
    if (physics == nullptr) return out;
    if (cp_fluid_measure(physics, p.x, p.y, p.z, SBG_PLAYER_HEIGHT, half_width, p.y, SBG_PLAYER_HEIGHT, SBG_FLUID_WATER, &out) != CP_OK) {
        throw Error(std::string("cp_fluid_measure: ") + cp_last_error());
    }
    return out;
}

void look_at_water(sbg_player& p, const Content* content, const Cells* cells, cp_world* physics, float dt) {
    const bool in = cells != nullptr && touches_water(p, *content, *cells);
    const bool was = p.was_in_water != 0;
    p.in_water = in ? 1 : 0;
    p.submersion = measure(p, physics, 0).submersion;
    p.entered_water = !was && in ? 1 : 0;
    p.splash = p.entered_water != 0 ? java::max(0.0f, -p.vy) : 0.0f;
    if (was && !in) {
        if (p.vy > 0) p.vy = 0;
        p.since_water = 0;
    }
    p.was_in_water = p.in_water;
    if (in) {
        p.since_water = SBG_WATER_EXIT_SECONDS + 1.0f;
    } else if (fresh_from_water(p)) {
        p.since_water += dt;
    }
}

void settle(sbg_player& p, float time) {
    const bool own_rise = time - p.jumped_at < SBG_JUMP_GRACE_SECONDS;
    const bool fresh = fresh_from_water(p);
    if (p.flying != 0 || p.in_water != 0 || p.on_ground != 0 || !(p.vy > 0.1f) || (own_rise && !fresh)) return;
    p.vy *= fresh ? 0.6f : 0.75f;
    if (p.vy > 0.8f) p.vy = 0.8f;
}

void drift(sbg_player& p, cp_world* physics, float dt) {
    p.current = 0;
    if (p.in_water == 0 || p.flying != 0) return;
    const cp_fluid_sample water = measure(p, physics, kHalf);
    if (water.flow_samples == 0) return;
    p.vx += water.flow_x * dt;
    p.vy += water.flow_y * dt;
    p.vz += water.flow_z * dt;
    p.current = Vec3f{water.flow_x, water.flow_y, water.flow_z}.length();
}

void fall(sbg_player& p, float dt) {
    if (p.on_ground != 0 || p.flying != 0) return;
    if (p.submersion > 0) {
        // From the air's to the water's as it goes under, not at once.
        const float gravity = SBG_GRAVITY + (SBG_WATER_GRAVITY - SBG_GRAVITY) * p.submersion;
        p.vy -= gravity * dt;
    } else if (fresh_from_water(p)) {
        p.vy -= SBG_GRAVITY * 2.0f * dt;
        if (p.vy > 0.1f) p.vy = 0;
    } else {
        p.vy -= SBG_GRAVITY * dt;
    }
}

void move(sbg_player& p, cp_world* physics, float dt) {
    const double x = p.x, z = p.z;
    if (p.spectating != 0 || physics == nullptr) {
        p.x += static_cast<double>(p.vx * dt);
        p.y += static_cast<double>(p.vy * dt);
        p.z += static_cast<double>(p.vz * dt);
        p.contacts = 0;
        if (p.spectating != 0) p.on_ground = 0;
    } else {
        int64_t origin[3] = {0, 0, 0};
        cp_get_origin(physics, origin);
        const Vec3d at = {static_cast<double>(origin[0]), static_cast<double>(origin[1]), static_cast<double>(origin[2])};
        cp_body b{};
        b.x = p.x - at.x;
        b.y = p.y - at.y;
        b.z = p.z - at.z;
        b.vx = p.vx;
        b.vy = p.vy;
        b.vz = p.vz;
        b.half_x = b.half_z = kHalf;
        b.above = SBG_PLAYER_HEIGHT;
        b.step_height = SBG_PLAYER_STEP;
        b.partial_step_height = SBG_PLAYER_PARTIAL_STEP;
        b.mask = SBG_STOPS_PLAYER;
        // A jump peaks just under a block: on top of one it gets by climbing, once its feet are within a step of the top.
        b.flags = CP_BODY_AIR_STEP | (p.on_ground != 0 ? CP_BODY_ON_GROUND : 0U);
        if (cp_move(physics, &b, dt) != CP_OK) throw Error(std::string("cp_move: ") + cp_last_error());
        p.x = b.x + at.x;
        p.y = b.y + at.y;
        p.z = b.z + at.z;
        p.vx = b.vx;
        p.vy = b.vy;
        p.vz = b.vz;
        p.on_ground = (b.flags & CP_BODY_ON_GROUND) != 0 ? 1 : 0;
        p.contacts = b.contacts;
        if ((b.contacts & CP_CONTACT_LEFT_GROUND) != 0 && p.vy == 0) p.vy = kLeftGround;
    }
    const auto dx = static_cast<float>(p.x - x), dz = static_cast<float>(p.z - z);
    p.travelled = static_cast<float>(std::sqrt(static_cast<double>(dx * dx + dz * dz)));
}

float left_after(float friction, float dt) { return static_cast<float>(java::exp(static_cast<double>(-friction * dt))); }

void slow(sbg_player& p, float dt) {
    if (p.flying != 0) {
        const float left = left_after(8.0f, dt);
        p.vx *= left;
        p.vy *= left;
        p.vz *= left;
        return;
    }
    const float left = left_after(p.in_water != 0 ? SBG_WATER_DRAG : p.on_ground != 0 ? 5.0f : 2.5f, dt);
    p.vx *= left;
    p.vz *= left;
    if (p.in_water != 0) {
        p.vy *= left_after(SBG_WATER_VERTICAL_DRAG, dt);
    } else if (p.vy > 0) {
        p.vy *= left_after(0.1f, dt);
    }
}

}  // namespace

void step(sbg_player& p, const Content* content, const Cells* cells, cp_world* physics, int32_t parts, float dt, float time) {
    if ((parts & SBG_STEP_WATER) != 0) look_at_water(p, content, cells, physics, dt);
    if ((parts & SBG_STEP_SETTLE) != 0) settle(p, time);
    if ((parts & SBG_STEP_CURRENT) != 0) drift(p, physics, dt);
    if ((parts & SBG_STEP_GRAVITY) != 0) fall(p, dt);
    if ((parts & SBG_STEP_MOVE) != 0) move(p, physics, dt);
    if ((parts & SBG_STEP_SLOW) != 0) slow(p, dt);
}

bool eyes_wet(const sbg_player& p, const Content& content, const Cells& cells, float eye_height) {
    return wet(content, cells, java::floor_long(p.x), java::floor_long(p.y + static_cast<double>(eye_height)), java::floor_long(p.z));
}

bool stuck(const sbg_player& p, cp_world* physics) {
    if (physics == nullptr) return false;
    constexpr auto half = static_cast<double>(kHalf);
    const cp_aabb box = {p.x - half, p.y, p.z - half, p.x + half, p.y + static_cast<double>(SBG_PLAYER_HEIGHT), p.z + half};
    return cp_overlaps(physics, &box, SBG_STOPS_PLAYER) == 1;
}

float land(sbg_player& p, bool safe, bool spared) {
    if (spared) {
        p.fall_from = p.y;
        p.falling = 0;
        return 0;
    }
    // A flight ends the fall before it: else who catches himself in the air would land from where he first fell.
    if (safe) p.falling = 0;
    if (p.on_ground == 0 && p.vy < 0 && !safe) p.falling = 1;
    float harm = 0;
    if (p.on_ground != 0 && p.falling != 0) {
        const auto fell = static_cast<float>(p.fall_from - p.y);
        if (fell > SBG_FREE_FALL && p.in_water == 0) harm = (fell - SBG_FREE_FALL) * 0.5f;
        p.falling = 0;
    }
    if (p.on_ground != 0 || p.falling == 0) p.fall_from = p.y;
    return harm;
}

bool touches_cactus(const Content& content, const Cells& cells, const double box[6]) {
    // Cacti are solid: a body beside one ends where the cactus begins, so a little room around it counts.
    constexpr auto kMargin = static_cast<double>(0.1f);
    int64_t from[3], to[3];
    for (size_t i = 0; i < 3; i++) {
        from[i] = java::floor_long(box[i] - kMargin);
        to[i] = java::to_long(std::ceil(box[i + 3] + kMargin));
    }
    for (int64_t x = from[0]; x < to[0]; x++) {
        for (int64_t y = from[1]; y < to[1]; y++) {
            for (int64_t z = from[2]; z < to[2]; z++) {
                if (cells.block(x, y, z) == content.blocks.CACTUS) return true;
            }
        }
    }
    return false;
}

bool sting(sbg_player& p, const Content& content, const Cells& cells, float dt) {
    constexpr auto half = static_cast<double>(kHalf);
    const double box[6] = {p.x - half, p.y, p.z - half, p.x + half, p.y + static_cast<double>(SBG_PLAYER_HEIGHT), p.z + half};
    if (!touches_cactus(content, cells, box)) {
        p.cactus_time = 0;
        return false;
    }
    p.cactus_time += dt;
    if (p.cactus_time < SBG_CACTUS_SECONDS) return false;
    p.cactus_time -= SBG_CACTUS_SECONDS;  // what is over counts for the next
    return true;
}

bool night(sbg_night& n, bool asleep, int64_t today, float dt) {
    if (asleep) {
        if (n.day <= 0) n.day = today + 1;
        n.up = 0;
        return false;
    }
    if (n.day <= 0) return false;
    n.since = n.up == 0 ? 0.0f : n.since + dt;
    n.up = 1;
    const bool slept = today >= n.day;
    if (slept || n.since > SBG_NIGHT_GRACE_SECONDS) n = {};
    return slept;
}

}  // namespace stonebreak::player
