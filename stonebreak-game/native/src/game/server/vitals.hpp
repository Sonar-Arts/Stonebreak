// A player's health as the server has it, and all that changes it (sbg_vitals, stonebreak/character.h). It knows no packets and no world: HealthHandler
// drives it. Times are nanoseconds of the clock of play.
#pragma once

#include "game/net/player.hpp"
#include "stonebreak/character.h"

#include <cstdint>
#include <utility>

namespace stonebreak::server {

class PlayerVitals {
public:
    PlayerVitals(float health, float most) { sbg_vitals_init(&v_, health, most); }

    float health() const { return v_.health; }
    float max_health() const { return v_.most; }
    bool is_full_health() const { return v_.health >= v_.most; }
    void set_health(float health) { sbg_vitals_set(&v_, health); }
    void apply_max_health(float most) { sbg_vitals_most(&v_, most); }  // more of it is filled, less only cuts

    // By a cause of PlayerHealthS2C. Returns what was taken; whoever asks sees to a death.
    float damage(float amount, int8_t cause, int64_t now) {
        return sbg_vitals_hurt(&v_, amount, cause, net::PlayerHealthS2C::is_combat(cause) ? 1 : 0, now);
    }
    float heal(float amount) { return sbg_vitals_heal(&v_, amount); }
    void restore(int64_t now) { sbg_vitals_respawn(&v_, now); }
    void protect(int64_t now) { sbg_vitals_protect(&v_, now); }
    bool is_protected(int64_t now) const { return now < v_.protected_until; }
    bool is_dodging(int64_t now) const { return now < v_.dodge_until; }

    // Whether the players have to be told, which is over with the question; and of what.
    bool take_dirty() { return std::exchange(v_.changed, 0) != 0; }
    int8_t take_cause() { return static_cast<int8_t>(std::exchange(v_.cause, int32_t{net::PlayerHealthS2C::NONE})); }
    void mark_dirty() { v_.changed = 1; }

    // A report that was accepted, with its player_flags; the damage of the fall that ends with it. `seated`: in a vehicle or in claws.
    float on_state_report(double x, double y, double z, int16_t flags, bool seated, int64_t now) {
        using namespace net::player_flags;
        const int32_t report = (has(flags, ON_GROUND) ? SBG_REPORT_GROUND : 0) | (has(flags, PARTLY_IN_WATER) || has(flags, SWIMMING) ? SBG_REPORT_WATER : 0)
                               | (has(flags, FLYING) ? SBG_REPORT_FLYING : 0) | (has(flags, DODGING) ? SBG_REPORT_DODGING : 0) | (seated ? SBG_REPORT_CARRIED : 0);
        return sbg_vitals_report(&v_, x, y, z, report, now);
    }

    // The damage that is due.
    float on_cactus_contact(bool touching, bool flying, float seconds, int64_t now, float interval, float damage) {
        return sbg_vitals_contact(&v_, touching && !flying ? 1 : 0, seconds, now, interval, damage);
    }
    bool on_spike_contact(bool touching, float seconds, int64_t now, float cooldown) {
        return sbg_vitals_spikes(&v_, touching ? 1 : 0, seconds, now, cooldown) == 1;
    }
    void ignite(float seconds, float per_second) { sbg_vitals_ignite(&v_, seconds, per_second); }
    bool is_burning() const { return v_.burn_seconds > 0.0f; }
    float on_burn_tick(float seconds) { return sbg_vitals_burn(&v_, seconds); }

private:
    sbg_vitals v_{};
};

}  // namespace stonebreak::server
