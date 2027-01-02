#include "game/server/locator.hpp"

#include "game/abi.hpp"
#include "game/items.hpp"
#include "game/minds/noise.hpp"
#include "game/server/combat.hpp"
#include "game/server/health.hpp"
#include "game/server/player.hpp"
#include "game/server/sleep.hpp"
#include "stonebreak/player.h"

#include "cenda/physics.h"

#include <string>
#include <vector>

namespace stonebreak::server {

namespace {

constexpr int32_t kCreative = 1;

PlayerLocator& of(void* user) { return *static_cast<PlayerLocator*>(user); }

int32_t yes(bool b) { return b ? 1 : 0; }

}  // namespace

// What creatures ask through the C interface. What a part of the server throws ends the creature's tick, and is in the log.
struct PlayerLocator::Answers {
    template <class Body>
    static int32_t answer(const Body& body) {
        return abi::guard(SBG_ERROR, [&]() -> int32_t {
            try {
                return body();
            } catch (const std::exception& e) {
                log::error(std::string("a player could not be asked: ") + e.what());
                throw;
            }
        });
    }

    static sbg_roster_host host(PlayerLocator& self) {
        sbg_roster_host h{};
        h.user = &self;
        h.changes = &self.ctx_.seen;
        h.fill = [](void* user, sbg_roster* to) {
            return answer([&] {
                of(user).fill(*to);
                return SBG_OK;
            });
        };
        h.hurt = [](void* user, int32_t id, const double from[3], float amount, float knockback) {
            return answer([&] { return yes(of(user).hurt(id, {from[0], from[1], from[2]}, amount, knockback)); });
        };
        h.hit = [](void* user, int32_t id, const sbg_blow* blow, int32_t owner) { return answer([&] { return yes(of(user).hit(id, *blow, owner)); }); };
        h.ignite = [](void* user, int32_t id, float seconds, float per_second) {
            return answer([&] {
                Player* const player = of(user).live(id);
                if (player != nullptr) player->vitals().ignite(seconds, per_second);
                return yes(player != nullptr);
            });
        };
        h.in_water = [](void* user, int32_t id) { return answer([&] { return yes(of(user).is_in_water(id)); }); };
        h.can_seize = [](void* user, int32_t id) { return answer([&] { return yes(of(user).can_seize(id)); }); };
        h.seize = [](void* user, int32_t id, int64_t captor) { return answer([&] { return yes(of(user).seize(id, captor)); }); };
        h.holds = [](void* user, int32_t id, int64_t captor) { return answer([&] { return yes(of(user).holds(id, captor)); }); };
        h.release = [](void* user, int32_t id, int64_t captor) {
            return answer([&] {
                of(user).release(id, captor);
                return SBG_OK;
            });
        };
        h.saves = [](void* user, int32_t id, int32_t dc) { return answer([&] { return yes(of(user).saves(id, dc)); }); };
        return h;
    }
};

PlayerLocator::PlayerLocator(Context& ctx) : ctx_(ctx), roster_(std::make_shared<minds::Roster>(Answers::host(*this))) {}

Player* PlayerLocator::live(int32_t number) const {
    const PlayerRef player = ctx_.player(number);
    return player != nullptr && player->is_live_in_world() ? player.get() : nullptr;
}

void PlayerLocator::fill(sbg_roster& to) const {
    std::vector<sbg_seen> all;
    for (const auto& [number, p] : ctx_.players()) {
        if (!p->is_live_in_world()) continue;
        sbg_seen s{};
        s.x = p->x();
        s.y = p->y();
        s.z = p->z();
        s.yaw = p->yaw();
        s.pitch = p->pitch();
        s.loudness = p->movement_loudness();
        s.stealth = p->stealth_skill();
        s.id = p->player_id();
        s.flags = (p->is_mob_targetable() ? SBG_SEEN_TARGET : 0) | (p->is_stealthed() ? SBG_SEEN_STEALTHED : 0) | (p->is_sprinting() ? SBG_SEEN_SPRINTING : 0);
        all.push_back(s);
    }
    to.roster->set(all.data(), static_cast<int32_t>(all.size()));
}

bool PlayerLocator::hurt(int32_t number, const Vec3d& from, float amount, float knockback) {
    Player* const player = live(number);
    if (player == nullptr) return false;
    HealthHandler& health = *ctx_.parts.health;
    if (health.hurt(*player, amount, net::PlayerHealthS2C::MOB, ctx_.now()) > 0.0f) health.knockback(*player, from, knockback);
    return true;
}

bool PlayerLocator::hit(int32_t number, const sbg_blow& blow, int32_t owner) {
    Player* const player = live(number);
    if (player == nullptr) return false;
    if (owner >= 0) return ctx_.parts.health->hit_by_player_projectile(ctx_.player(owner).get(), *player, blow.amount, blow.crit != 0);
    ctx_.parts.health->hurt(*player, blow.amount, net::PlayerHealthS2C::MOB, ctx_.now());
    return true;
}

bool PlayerLocator::is_in_water(int32_t number) const {
    const Player* const player = live(number);
    if (player == nullptr || !player->is_mob_targetable() || player->spectator || player->seated_vehicle() != nullptr) return false;
    cp_world* const physics = ctx_.level().physics();
    if (physics == nullptr) return false;
    const living::Origin o(physics);
    cp_fluid_sample water{};
    const double feet = player->y() - o.y;
    if (cp_fluid_measure(physics, player->x() - o.x, feet, player->z() - o.z, SBG_PLAYER_HEIGHT, 0, feet, SBG_PLAYER_HEIGHT, SBG_FLUID_WATER, &water) != CP_OK) {
        throw Error(std::string("cp_fluid_measure: ") + cp_last_error());
    }
    return water.submersion > 0.0f;
}

bool PlayerLocator::can_seize(int32_t number) const {
    const Player* const player = live(number);
    const int64_t now = ctx_.now();
    return player != nullptr && player->is_mob_targetable() && !net::player_flags::has(player->movement_flags(), net::player_flags::FLYING) && !player->spectator
           && player->game_mode != kCreative && player->seated_vehicle() == nullptr && player->captor() == nullptr && !ctx_.parts.sleep->is_sleeping(number)
           && !player->vitals().is_protected(now) && !player->vitals().is_dodging(now);
}

bool PlayerLocator::seize(int32_t number, int64_t captor) {
    const living::Ref by = ctx_.entities().named(captor);
    if (!by || !by->alive() || !can_seize(number)) return false;
    Player& player = *live(number);
    player.set_captor(by);
    // What he was in the middle of ends.
    ctx_.rules.tell(ctx_.rules.h.rune_drop, number);
    player.finish_break(ctx_.now());
    return true;
}

bool PlayerLocator::holds(int32_t number, int64_t captor) const {
    const Player* const player = live(number);
    const living::Entity* const by = player == nullptr ? nullptr : player->captor();
    return by != nullptr && by->who() == captor;
}

void PlayerLocator::release(int32_t number, int64_t captor) {
    if (holds(number, captor)) live(number)->set_captor({});
}

bool PlayerLocator::saves(int32_t number, int32_t dc) {
    const Player* const player = live(number);
    if (player == nullptr) return true;
    const int32_t modifier = sbg_score_modifier(player->score(SBG_DEXTERITY));
    return combat::save(dc, modifier, combat_rules::rolls_of(ctx_.world().random().stream("players")));
}

void make_noise(const Context& ctx, const Vec3d& at, float loudness) {
    if (minds::Noises* const noises = ctx.level().place().noises()) noises->make(at, loudness, 0);
}

}  // namespace stonebreak::server
