// Health, stamina and mana: the player's own side, and the server's.
#include "stonebreak/character.h"

#include "game/java.hpp"
#include "game/java_math.hpp"

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <limits>

namespace java = stonebreak::java;

namespace {

// A new maximum: what it is more is there at once, less only cuts.
void change_most(float& now, float& most, float to) {
    const float more = to - most;
    most = to;
    now = more > 0 ? java::min(most, now + more) : java::min(now, most);
}

}  // namespace

// ---- the player's own ------------------------------------------------------------------------------------------------------------------------------------------------

void sbg_health_init(sbg_health* h) { *h = {SBG_HEALTH_AT_START, SBG_HEALTH_AT_START, 0, 1, 0}; }

int32_t sbg_health_tick(sbg_health* h, float seconds, int32_t on_ground) {
    if (h->is_protected == 0) return 0;
    int32_t why = 0;
    h->protected_seconds += seconds;
    if (h->protected_seconds >= SBG_SPAWN_PROTECTION) why |= SBG_PROTECTION_OVER;
    if (on_ground != 0 && h->protected_seconds > SBG_SPAWN_PROTECTION_GROUND) why |= SBG_PROTECTION_LANDED;
    if (why != 0) h->is_protected = 0;
    return why;
}
void sbg_health_protect(sbg_health* h) {
    h->is_protected = 1;
    h->protected_seconds = 0;
}

int32_t sbg_health_hurt(sbg_health* h, float amount) {
    if (h->dead != 0) return 0;
    h->now -= amount;
    if (!(h->now <= 0)) return 0;
    h->now = 0;
    h->dead = 1;
    return 1;
}
void sbg_health_heal(sbg_health* h, float amount) {
    if (h->dead == 0) h->now = java::min(h->now + amount, h->most);
}
void sbg_health_most(sbg_health* h, float most) { change_most(h->now, h->most, most); }
void sbg_health_fill(sbg_health* h) {
    h->now = h->most;
    h->dead = 0;
}
void sbg_health_mirror(sbg_health* h, float now, float most, int32_t dead) {
    h->most = most;
    h->now = java::max(0, java::min(now, most));
    if (dead != 0) {
        h->now = 0;
        h->dead = 1;
    }
}
int32_t sbg_health_hearts(const sbg_health* h) { return java::to_int(std::ceil(static_cast<double>(h->now / SBG_HEALTH_PER_HEART))); }

void sbg_pool_init(sbg_pool* p, float most, float regen) { *p = {most, most, regen, 0, 0}; }
void sbg_pool_most(sbg_pool* p, float most) { change_most(p->now, p->most, most); }
void sbg_pool_infinite(sbg_pool* p, int32_t on) {
    p->infinite = on != 0 ? 1 : 0;
    if (on != 0) p->now = p->most;
}
int32_t sbg_pool_has(const sbg_pool* p, float amount) { return p->infinite != 0 || p->now >= amount ? 1 : 0; }
int32_t sbg_pool_spend(sbg_pool* p, float amount) {
    if (p->infinite != 0) return 1;
    if (p->now < amount) return 0;
    p->now -= amount;
    return 1;
}
void sbg_pool_refund(sbg_pool* p, float amount) { p->now = java::min(p->most, p->now + amount); }
void sbg_stamina_tick(sbg_pool* p, float seconds) {
    if (p->infinite != 0) {
        p->now = p->most;
    } else if (p->sprinting != 0) {
        p->now = java::max(0, p->now - SBG_STAMINA_DRAIN * seconds);
    } else {
        p->now = java::min(p->most, p->now + SBG_STAMINA_REGEN * seconds);
    }
}
void sbg_mana_tick(sbg_pool* p, float seconds) { p->now = p->infinite != 0 ? p->most : java::min(p->most, p->now + p->regen * seconds); }

// ---- the server's ----------------------------------------------------------------------------------------------------------------------------------------------------------

namespace {

constexpr int64_t kNever = std::numeric_limits<int64_t>::min();
constexpr auto kProtection = static_cast<int64_t>(SBG_SPAWN_PROTECTION * 1e9);
constexpr auto kGroundGrace = static_cast<int64_t>(SBG_SPAWN_PROTECTION_GROUND * 1e9);
constexpr auto kDodgeWindow = static_cast<int64_t>((SBG_DODGE_SECONDS + SBG_DODGE_LATENCY) * 1e9);
constexpr auto kDodgeInterval = static_cast<int64_t>(SBG_DODGE_COOLDOWN * 0.8f * 1e9);  // less than the cooldown, as reports come early and late

int64_t after(int64_t now, int64_t more) { return static_cast<int64_t>(static_cast<uint64_t>(now) + static_cast<uint64_t>(more)); }
int64_t since(int64_t now, int64_t then) { return static_cast<int64_t>(static_cast<uint64_t>(now) - static_cast<uint64_t>(then)); }

float within(float health, float most) { return std::isfinite(health) ? java::max(0, java::min(health, most)) : most; }
bool is_protected(const sbg_vitals& v, int64_t now) { return now < v.protected_until; }

}  // namespace

void sbg_vitals_init(sbg_vitals* v, float health, float most) {
    *v = {};
    v->most = java::max(1, most);
    v->health = within(health, v->most);
    v->changed = 1;
    v->dodge_began = v->dodge_until = kNever;
}
void sbg_vitals_set(sbg_vitals* v, float health) {
    v->health = within(health, v->most);
    v->changed = 1;
}
void sbg_vitals_most(sbg_vitals* v, float most) {
    most = java::max(1, most);
    if (most == v->most) return;
    change_most(v->health, v->most, most);
    v->changed = 1;
}

float sbg_vitals_hurt(sbg_vitals* v, float amount, int32_t cause, int32_t blow, int64_t now) {
    if (!(amount > 0) || v->health <= 0 || (blow != 0 && now < v->dodge_until)) return 0;
    const float taken = java::min(amount, v->health);
    v->health -= taken;
    v->cause = cause;
    v->changed = 1;
    return taken;
}
float sbg_vitals_heal(sbg_vitals* v, float amount) {
    if (!(amount > 0) || v->health <= 0) return 0;
    const float more = java::min(amount, v->most - v->health);
    if (more > 0) {
        v->health += more;
        v->cause = 0;
        v->changed = 1;
    }
    return more;
}

void sbg_vitals_protect(sbg_vitals* v, int64_t now) {
    v->protected_from = now;
    v->protected_until = after(now, kProtection);
}
// Protection begins now, and again with the first report from where the player then is.
void sbg_vitals_respawn(sbg_vitals* v, int64_t now) {
    v->health = v->most;
    v->cause = 0;
    v->changed = 1;
    sbg_vitals_protect(v, now);
    v->reported = 0;
    v->airborne = 0;
    v->contact = 0;
    v->burn_seconds = 0;
}

float sbg_vitals_report(sbg_vitals* v, double x, double y, double z, int32_t report, int64_t now) {
    if (v->reported == 0) sbg_vitals_protect(v, now);
    const double dx = x - v->last[0], dy = y - v->last[1], dz = z - v->last[2];
    const bool teleported = v->reported != 0 && dx * dx + dy * dy + dz * dz > SBG_TELEPORT_DISTANCE * SBG_TELEPORT_DISTANCE;
    v->reported = 1;
    v->last[0] = x;
    v->last[1] = y;
    v->last[2] = z;

    const bool dodging = (report & SBG_REPORT_DODGING) != 0;
    if (dodging && v->dodging == 0 && (v->dodge_began == kNever || since(now, v->dodge_began) >= kDodgeInterval)) {
        v->dodge_began = now;
        v->dodge_until = after(now, kDodgeWindow);
    }
    v->dodging = dodging ? 1 : 0;

    const bool ground = (report & SBG_REPORT_GROUND) != 0;
    if (ground && is_protected(*v, now) && since(now, v->protected_from) >= kGroundGrace) v->protected_until = now;
    if (teleported || (report & (SBG_REPORT_FLYING | SBG_REPORT_WATER | SBG_REPORT_CARRIED)) != 0 || is_protected(*v, now)) {
        v->airborne = ground ? 0 : 1;
        v->apex = y;
        return 0;
    }
    if (!ground) {
        if (!std::isnan(v->apex) && !(v->apex >= y)) v->apex = y;
        v->airborne = 1;
        return 0;
    }
    float damage = 0;
    if (const double fallen = v->apex - y; v->airborne != 0 && fallen > SBG_SAFE_FALL) damage = static_cast<float>((fallen - SBG_SAFE_FALL) * SBG_FALL_DAMAGE_PER_BLOCK);
    v->airborne = 0;
    v->apex = y;
    return damage;
}

float sbg_vitals_contact(sbg_vitals* v, int32_t touching, float seconds, int64_t now, float interval, float damage) {
    if (touching == 0 || is_protected(*v, now)) {
        v->contact = 0;
        return 0;
    }
    v->contact += seconds;
    float due = 0;
    while (v->contact >= interval) {
        v->contact -= interval;
        due += damage;
    }
    return due;
}
int32_t sbg_vitals_spikes(sbg_vitals* v, int32_t touching, float seconds, int64_t now, float cooldown) {
    v->spikes = java::max(0, v->spikes - seconds);
    if (touching == 0 || v->spikes > 0 || is_protected(*v, now)) return 0;
    v->spikes = cooldown;
    return 1;
}

void sbg_vitals_ignite(sbg_vitals* v, float seconds, float rate) {
    if (!(seconds > 0) || !(rate > 0) || v->health <= 0) return;
    if (v->burn_seconds <= 0) v->burn_timer = v->burn_rate = 0;
    v->burn_seconds = java::max(v->burn_seconds, seconds);
    v->burn_rate = java::max(v->burn_rate, rate);
}
// What is left of the last interval is paid at the end, so that a fire does all its damage.
float sbg_vitals_burn(sbg_vitals* v, float seconds) {
    if (v->burn_seconds <= 0) return 0;
    const float step = java::min(seconds, v->burn_seconds);
    v->burn_seconds -= step;
    v->burn_timer += step;
    float due = 0;
    while (v->burn_timer >= SBG_BURN_INTERVAL) {
        v->burn_timer -= SBG_BURN_INTERVAL;
        due += v->burn_rate * SBG_BURN_INTERVAL;
    }
    if (v->burn_seconds <= 0) {
        due += v->burn_rate * v->burn_timer;
        v->burn_timer = v->burn_rate = 0;
    }
    return due;
}
