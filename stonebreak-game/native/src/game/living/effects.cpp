// What lasts on a creature: one of each kind, which a new one of that kind prolongs.
#include "game/dice.hpp"
#include "game/java_math.hpp"
#include "game/living/entity.hpp"
#include "game/items.hpp"

#include <algorithm>

namespace stonebreak::living {

namespace {

constexpr float kHarmEvery = 1.0f;
constexpr float kSpellmark = 0.35f;
// How often a shadow sends the same effect on again: areas put it on everybody in them every frame.
constexpr int64_t kSendEvery = 500'000'000;

bool harms(int32_t effect) { return effect == SBG_EFFECT_BURNING || effect == SBG_EFFECT_BLEED || effect == SBG_EFFECT_BLIGHTED; }

// A stronger one is not made weaker by a new one. Everything else is as strong as the last that was put on.
bool strongest_counts(int32_t effect) {
    return effect == SBG_EFFECT_ARMOR_BREAK || effect == SBG_EFFECT_AMPLIFIED || effect == SBG_EFFECT_CRIPPLE || effect == SBG_EFFECT_EXPOSED;
}

}  // namespace

bool Entity::sent_lately(int32_t effect, float seconds, float strength) {
    const int64_t now = place_.nanos();
    auto it = std::find_if(sent_.begin(), sent_.end(), [&](const Sent& k) { return k.effect == effect; });
    if (it == sent_.end()) {
        sent_.push_back({effect, now, seconds, strength});
        return false;
    }
    if (now - it->when < kSendEvery && seconds <= it->seconds && strength <= it->strength) return true;
    *it = {effect, now, seconds, strength};
    return false;
}

void Entity::affect(int32_t effect, float seconds, float strength, int32_t player) {
    if (effect < 0 || effect >= SBG_EFFECTS) throw Error("no such effect");
    if (!alive()) return;
    if (s.shadow != 0) {
        if (!sent_lately(effect, seconds, strength)) asked(host_.send_effect(host_.user, who_, effect, seconds, strength));
        return;
    }
    // Fire burns rot away and keeps it off, and what is revealed cannot hide.
    if (effect == SBG_EFFECT_BLIGHTED && has(SBG_EFFECT_BURNING)) return;
    if ((effect == SBG_EFFECT_VEILED || effect == SBG_EFFECT_EYES_DARK) && has(SBG_EFFECT_REVEALED)) return;
    if (effect == SBG_EFFECT_BURNING) cure(SBG_EFFECT_BLIGHTED);
    if (effect == SBG_EFFECT_REVEALED) {
        cure(SBG_EFFECT_VEILED);
        cure(SBG_EFFECT_EYES_DARK);
    }
    for (Effect& e : effects_) {
        if (e.type != effect) continue;
        e.left = java::max(e.left, seconds);
        e.strength = strongest_counts(effect) ? java::max(e.strength, strength) : strength;
        if (player != -1) e.player = player;
        return;
    }
    effects_.push_back({effect, seconds, strength, player});
}

void Entity::cure(int32_t effect) {
    std::erase_if(effects_, [&](const Effect& e) { return e.type == effect; });
}

int32_t Entity::effect_bits() const {
    int32_t bits = s.effect_bits;
    for (const Effect& e : effects_) bits |= 1 << e.type;
    return bits;
}
bool Entity::has(int32_t effect) const { return effect >= 0 && effect < SBG_EFFECTS && (effect_bits() & (1 << effect)) != 0; }

float Entity::strength(int32_t effect) const {
    const auto it = std::find_if(effects_.begin(), effects_.end(), [&](const Effect& e) { return e.type == effect; });
    return it == effects_.end() ? 0 : it->strength;
}

void Entity::effects_pass(float seconds) {
    if (effects_.empty()) return;
    float fire = 0, bleed = 0, rot = 0;
    // One player gets the credit of a tick: whose effect does most of it.
    int32_t player = -1;
    float most = 0;
    for (auto it = effects_.begin(); it != effects_.end();) {
        it->left -= seconds;
        it->since_harm += seconds;
        const bool due = it->since_harm >= kHarmEvery;
        if (due) it->since_harm -= kHarmEvery;
        const float harm = due && harms(it->type) ? it->strength * kHarmEvery : 0;
        if (it->type == SBG_EFFECT_BURNING) fire += harm;
        if (it->type == SBG_EFFECT_BLEED) bleed += harm;
        if (it->type == SBG_EFFECT_BLIGHTED) rot += harm;
        if (harm > most && it->player != -1) {
            most = harm;
            player = it->player;
        }
        it = it->left <= 0 ? effects_.erase(it) : it + 1;
    }
    // As one blow: after the first the creature would be safe from the others.
    const float all = fire + bleed + rot;
    if (!(all > 0) || !alive()) return;
    sbg_blow blow{};
    blow.source = all == fire ? SBG_BY_FIRE : all == bleed ? SBG_BY_BLEED : all == rot ? SBG_BY_ARCANE : SBG_BY_UNKNOWN;
    blow.damage_type = blow.source == SBG_BY_FIRE ? SBG_FIRE : blow.source == SBG_BY_ARCANE ? SBG_ARCANE : SBG_UNTYPED;
    blow.weapon = SBG_BLOW_TICK;
    blow.kind = SBG_KIND_ABILITY;
    const sbg_random mine = {this, [](void* e, int32_t bound) { return static_cast<Entity*>(e)->next_int(bound); },
                             [](void* e) { return static_cast<Entity*>(e)->next_float(); }};
    blow.amount = combat::tick(all, 0, mine).amount;
    const float before = s.health;
    hit(blow);
    const float dealt = before - java::max(0, s.health);
    if (dealt > 0 && player != -1) asked(host_.credit(host_.user, who_, player, dealt, alive() ? 0 : 1, blow.source));
}

float Entity::harm_factor(int32_t source) const {
    float broken = 0, exposed = 0, amplified = 0;
    for (const Effect& e : effects_) {
        if (e.type == SBG_EFFECT_ARMOR_BREAK) broken = java::max(broken, e.strength);
        if (e.type == SBG_EFFECT_EXPOSED) exposed = java::max(exposed, e.strength);
        if (e.type == SBG_EFFECT_AMPLIFIED) amplified = java::max(amplified, e.strength);
    }
    float factor = (1.0f + broken) * (1.0f + exposed);
    if (source == SBG_BY_ARCANE) factor *= 1.0f + amplified;
    return factor;
}

float Entity::take_spellmark() {
    const auto it = std::find_if(effects_.begin(), effects_.end(), [](const Effect& e) { return e.type == SBG_EFFECT_SPELLMARKED; });
    if (it == effects_.end()) return 1;
    effects_.erase(it);
    return 1.0f + kSpellmark;
}

float Entity::speed_factor() const {
    float slower = 0;
    for (const Effect& e : effects_) {
        if (e.type == SBG_EFFECT_CRIPPLE) slower = java::max(slower, e.strength);
    }
    return java::max(0, 1.0f - slower);
}

}  // namespace stonebreak::living
