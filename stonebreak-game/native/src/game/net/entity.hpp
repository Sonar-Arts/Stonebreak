// Packets about creatures and what is cast and shot. What entities are and do comes as ReplicationPacket, the engine's.
#pragma once

#include "mason/host/replication.hpp"

#include <cstdint>
#include <vector>

namespace stonebreak::net {

using mason::host::ReplicationPacket;

// The player struck an entity. `amount` is what the client worked out; the server knows what it can be at most.
struct EntityDamageC2S {
    int32_t target_network_id = 0;
    float amount = 0;
    int8_t source = 0;    // what hurts, by its number in Java's DamageSource
    int8_t type = 0;      // ... and in DamageType
    int8_t hit_kind = 0;  // melee, ability, projectile
    bool crit = false;
};

struct EntityKnockbackC2S {
    int32_t target_network_id = 0;
    float dir_x = 0, dir_z = 0;
    float horizontal = 0, vertical = 0;
};

struct EntityStatusEffectC2S {
    int32_t target_network_id = 0;
    int8_t effect_id = 0;
    float duration = 0;  // seconds
    float magnitude = 0;
};

struct EntityShearC2S {
    int32_t target_network_id = 0;
};

// Tell me about all entities again.
struct EntityResyncC2S {};

// A shot, or something a spell puts into the world. What v and params are depends on the kind.
struct ProjectileSpawnC2S {
    enum : int8_t {
        ARROW = 1,       // v: velocity; numbered, because it took the arrow
        FIRE_BOLT = 2,   // v: direction
        CALTROP = 5,     // [duration]
        RUNE_BOLT = 6,   // v: direction; [element, damage, range]
        RUNE_CONE = 8,   // one tick of a cone out of the palm: v: direction; [damage, element]; nothing appears
        LIGHT_ORB = 9,   // at the tip of the finger
    };  // 3, 4 and 7 are used up
    static constexpr int32_t MAX_PARAMS = 8;

    int8_t kind = 0;
    double x = 0, y = 0, z = 0;
    float vx = 0, vy = 0, vz = 0;
    std::vector<float> params;
    int32_t seq = 0;
};

// The illusionist's double.
struct DecoyCastC2S {};

// A spell of runes, SBG_RUNE_*, which the server plays out step by step.
struct RuneCastC2S {
    static constexpr int32_t MAX_RUNES = 64;

    int32_t cast_id = 0;
    double x = 0, y = 0, z = 0;
    float dx = 0, dy = 0, dz = 0;
    float damage_mult = 0;
    bool overloaded = false;
    std::vector<int32_t> runes;
};

// Whether the key of a cast is still held.
struct RuneHoldC2S {
    int32_t cast_id = 0;
    bool holding = false;
};

// Lightning that jumped from one soaked creature to another.
struct RuneArcS2C {
    double from_x = 0, from_y = 0, from_z = 0;
    double to_x = 0, to_y = 0, to_z = 0;
};

}  // namespace stonebreak::net
