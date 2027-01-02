// What the server accepts of a player's blows and shots: how far he reaches, how often, and how much a hit can be at most. Weapons, arrows and
// fire bolts are judged here; what an ability may do is the rules' to say (stonebreak/rules.h).
#pragma once

#include "game/content.hpp"
#include "game/server/limits.hpp"
#include "game/vec.hpp"
#include "java_compat.hpp"
#include "stonebreak/items.h"
#include "stonebreak/rules.h"

#include <cstdint>
#include <map>
#include <optional>

namespace stonebreak::server {

// What kind of attack a hit was, on the wire.
enum class HitKind : int8_t { melee = 0, ability = 1, projectile = 2 };
std::optional<HitKind> hit_kind(int8_t wire);

namespace combat_rules {

// The eyes of a player's figure over his feet, from its file.
inline constexpr float EYE_HEIGHT = 1.628f;

// Accepted swings are so far apart: the fastest there is, less what a network shakes.
extern const int64_t MELEE_MIN_INTERVAL_NANOS;
// From the eyes to the nearest part of the target: what a client reaches and what two can move while a packet is on its way.
inline constexpr float MELEE_LATENCY_MARGIN = 2.5f;
inline constexpr float MELEE_MAX_REACH = 4.0f + MELEE_LATENCY_MARGIN;

inline constexpr int32_t STATUS_INTENT_BURST = 64;
inline constexpr float STATUS_INTENT_REFILL_PER_SECOND = 32.0f;

// The most a weapon can do: its dice at their highest, twice for a critical hit, in a rage, whose bonus clients add for every class.
float max_melee_damage(const Content& content, int32_t item, bool crit);
// `feet` of the attacker; the box is min x y z, max x y z.
bool within_melee_reach(const Vec3d& feet, const double box[6]);

// A shot that needs no ability.
struct ShotRule {
    int32_t live_type;        // SBG_ARROW, SBG_FIRE_BOLT
    int32_t max_live;         // so many of one player's fly at once
    int32_t burst;            // at once
    float refill_per_second;  // and then
    int32_t held_item;        // what has to be in hand
};
std::optional<ShotRule> shot_rule(const Content& content, int8_t kind);  // nothing: it is the rules'

// The dice of a stream of the world's chance.
sbg_random rolls_of(JavaRandom& stream);

}  // namespace combat_rules

// One player's clocks. What is refused uses nothing up.
class CombatLimiter {
public:
    bool try_melee(int64_t now);
    // A new budget when the rules allow something else than before.
    bool try_ability_hit(const sbg_allowed& allowed, int64_t now);
    bool try_status_intent(int64_t now);
    bool try_shot(int8_t kind, const combat_rules::ShotRule& rule, int64_t now);

private:
    std::optional<int64_t> last_melee_;
    struct AbilityBudget {
        int32_t burst;
        float cooldown;
        TokenBucket hits;
    };
    std::optional<AbilityBudget> ability_;
    TokenBucket status_{combat_rules::STATUS_INTENT_BURST, static_cast<double>(combat_rules::STATUS_INTENT_REFILL_PER_SECOND)};
    std::map<int8_t, TokenBucket> shots_;
};

}  // namespace stonebreak::server
