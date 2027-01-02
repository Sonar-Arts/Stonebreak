#include "game/server/combat.hpp"

#include "game/dice.hpp"
#include "game/items.hpp"
#include "game/net/entity.hpp"
#include "stonebreak/living.h"

#include <algorithm>

namespace stonebreak::server {

std::optional<HitKind> hit_kind(int8_t wire) {
    if (wire < 0 || wire > static_cast<int8_t>(HitKind::projectile)) return std::nullopt;
    return static_cast<HitKind>(wire);
}

namespace combat_rules {

namespace {

constexpr float kSwingSeconds = 0.25f;
constexpr float kRageSpeed = 0.30f, kRageDamage = 0.20f;
constexpr float kSwingJitter = 0.75f;
constexpr float kCooldownJitter = 0.8f;  // budgets fill again this much sooner than the client's cooldowns end

}  // namespace

const int64_t MELEE_MIN_INTERVAL_NANOS = static_cast<int64_t>(kSwingSeconds / (1.0f + kRageSpeed) * kSwingJitter * 1'000'000'000.0f);

float max_melee_damage(const Content& content, int32_t item, bool crit) {
    return dice::most(combat::weapon(content, item).value_or(combat::FIST).dice, crit) * (1.0f + kRageDamage);
}

bool within_melee_reach(const Vec3d& feet, const double box[6]) {
    const double eye[3] = {feet.x, feet.y + static_cast<double>(EYE_HEIGHT), feet.z};
    double d[3];
    for (size_t i = 0; i < 3; ++i) d[i] = std::max(0.0, std::max(box[i] - eye[i], eye[i] - box[i + 3]));
    return d[0] * d[0] + d[1] * d[1] + d[2] * d[2] <= static_cast<double>(MELEE_MAX_REACH * MELEE_MAX_REACH);
}

std::optional<ShotRule> shot_rule(const Content& content, int8_t kind) {
    switch (kind) {
        case net::ProjectileSpawnC2S::ARROW:  // one for each draw, which takes a quarter of a second at least
            return ShotRule{SBG_ARROW, 32, 3, 4.0f, content.items.BOW};
        case net::ProjectileSpawnC2S::FIRE_BOLT: return ShotRule{SBG_FIRE_BOLT, 16, 2, 2.5f / kCooldownJitter, content.items.STAFF};
        default: return std::nullopt;
    }
}

sbg_random rolls_of(JavaRandom& stream) {
    return {&stream, [](void* user, int32_t bound) { return static_cast<JavaRandom*>(user)->nextInt(bound); },
            [](void* user) { return static_cast<JavaRandom*>(user)->nextFloat(); }};
}

}  // namespace combat_rules

bool CombatLimiter::try_melee(int64_t now) {
    if (last_melee_ && now - *last_melee_ < combat_rules::MELEE_MIN_INTERVAL_NANOS) return false;
    last_melee_ = now;
    return true;
}

bool CombatLimiter::try_ability_hit(const sbg_allowed& allowed, int64_t now) {
    if (!ability_ || ability_->burst != allowed.burst || ability_->cooldown != allowed.cooldown) {
        const double per_second = allowed.cooldown > 0 ? static_cast<double>(1.0f / allowed.cooldown) : 0.0;
        ability_.emplace(AbilityBudget{allowed.burst, allowed.cooldown, TokenBucket(allowed.burst, per_second)});
    }
    return ability_->hits.try_take(now);
}

bool CombatLimiter::try_status_intent(int64_t now) { return status_.try_take(now); }

bool CombatLimiter::try_shot(int8_t kind, const combat_rules::ShotRule& rule, int64_t now) {
    return shots_.try_emplace(kind, rule.burst, static_cast<double>(rule.refill_per_second)).first->second.try_take(now);
}

}  // namespace stonebreak::server
