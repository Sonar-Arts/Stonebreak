// What a blow does to an entity, and the tick of a creature.
#include "game/java_math.hpp"
#include "game/living/entity.hpp"
#include "game/minds/noise.hpp"
#include "game/minds/senses.hpp"

#include <cmath>

namespace stonebreak::living {

namespace {

constexpr float kSafeSeconds = 0.5f;
constexpr float kFastestPush = 8.0f;
// The least speed of a swim stroke. A shore one block over the water is 1.7 blocks up for the largest of them as it floats, which takes 11.6.
constexpr float kLeastStroke = 12.0f;

}  // namespace

void Entity::wound(float amount) {
    if (!alive()) return;
    s.health -= amount;
    if (s.health <= 0) {
        s.health = 0;
        s.alive = 0;
        asked(host_.died(host_.user, who_));
    }
}

bool Entity::hit(sbg_blow& blow) {
    blow.dealt = 0;
    if (s.shadow != 0) return asked(host_.send_hit(host_.user, who_, &blow)) != 0;
    if (blow.damage_type < 0 || blow.damage_type >= SBG_DAMAGE_TYPES) throw Error("no such type of damage");
    if (!alive()) return false;
    for (const Safe& k : safe_) {
        if (k.source == blow.source && k.weapon == blow.weapon) return false;
    }
    float amount = blow.amount * (harm_factor(blow.source) * s.damage_factor) * type().taken[blow.damage_type];
    // A mark waits for a spell's hit: what lasts does not use it up.
    if (blow.source == SBG_BY_ARCANE && blow.weapon != SBG_BLOW_TICK) amount *= take_spellmark();
    wound(amount);
    safe_.push_back({blow.source, blow.weapon, kSafeSeconds});
    blow.dealt = amount;
    asked(host_.struck(host_.user, who_, &blow));
    attacker = blow.from_known != 0 ? std::optional(Vec3d{blow.from_x, blow.from_y, blow.from_z}) : std::nullopt;
    noticed(blow.source);
    asked(host_.hurt(host_.user, who_, &blow));
    return true;
}

// Nothing is as loud as a death, and others come to look. But who never knew that it was hunted only slumps down, and an animal that a creature killed is no
// news: its own band would go and look.
void Entity::noticed(int32_t source) {
    if (!alive() && place_.noises() != nullptr && !place_.shown() && source != SBG_BY_MOB) {
        place_.noises()->make(at(), minds::loud_death(senses != nullptr && senses->unaware()), who_);
    }
    if (attacker && senses != nullptr && (source == SBG_BY_PLAYER || source == SBG_BY_ARCANE || source == SBG_BY_ARROW)) senses->attacked(&*attacker);
}

void Entity::recoil() {
    if (!attacker) return;
    const Vec3d away = at() - *attacker;
    Vec3f way{static_cast<float>(away.x), 0, static_cast<float>(away.z)};
    if (way.length() > 0.01f) {
        way = way.normalized();
        push(way, 3.0f, 1.5f);
    }
}

void Entity::push(const Vec3f& way, float across, float up) {
    if (s.shadow != 0) {
        asked(host_.send_push(host_.user, who_, way.x, way.y, way.z, across, up));
        return;
    }
    Vec3f dir{way.x, 0, way.z};
    if (dir.length_squared() <= 0.0001f) return;
    dir = dir.normalized();
    s.vx += dir.x * across;
    s.vz += dir.z * across;
    s.vy += up;
    if (up > 0) s.on_ground = 0;
    const float speed = static_cast<float>(std::sqrt(static_cast<double>(s.vx * s.vx + s.vz * s.vz)));
    if (speed > kFastestPush) {
        const float scale = kFastestPush / speed;
        s.vx *= scale;
        s.vz *= scale;
    }
}

void Entity::jump() {
    if (s.on_ground == 0) return;
    s.vy = s.jump_velocity;
    s.on_ground = 0;
}

float Entity::stroke() const { return java::max(s.jump_velocity, kLeastStroke); }

void Entity::swim_up() {
    if (s.in_water == 0) return;
    s.vy = java::max(s.vy, stroke());
    s.on_ground = 0;
}

void Entity::bewilder(float seconds) { bewildered_ = java::max(bewildered_, seconds); }

int32_t Entity::tick(float seconds) { return asked(host_.update(host_.user, who_, seconds)); }

void Entity::live(float seconds) {
    std::erase_if(safe_, [&](Safe& k) { return (k.left -= seconds) <= 0; });
    s.moving = Vec3f{s.vx, s.vy, s.vz}.length() > 0.1f ? 1 : 0;
    // Held where it is: what is left of a push or the current is not to move it.
    if (rooted()) s.vx = s.vz = 0;
    asked(host_.slow(host_.user, who_, seconds));
    effects_pass(seconds);
    if (bewildered_ > 0) {
        bewildered_ -= seconds;
        if (bewildered_ <= 0) {
            bewildered_ = 0;
            victim.reset();
        }
    }
    if (!stunned() && s.riding == 0) {
        if (host_.think != nullptr) {
            asked(host_.think(host_.user, who_, seconds));
        } else {
            think(seconds);
        }
    }
    s.clip_total_time += seconds;
    if (place_.shown()) asked(host_.stepped(host_.user, who_));
}

}  // namespace stonebreak::living
