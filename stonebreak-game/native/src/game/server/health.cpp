#include "game/server/health.hpp"

#include "game/block_state.hpp"
#include "game/items.hpp"
#include "game/java_math.hpp"
#include "game/net/world.hpp"
#include "game/player/player.hpp"
#include "game/server/locator.hpp"
#include "game/server/player.hpp"
#include "game/server/player_inventory.hpp"
#include "game/server/players.hpp"
#include "game/server/sounds.hpp"
#include "game/server/vehicles.hpp"
#include "game/vehicles/seats.hpp"
#include "stonebreak/player.h"

#include <algorithm>
#include <cmath>
#include <limits>
#include <optional>

namespace stonebreak::server {

namespace {

using Cause = net::PlayerHealthS2C;

constexpr float kKnockbackLift = 4.0f;      // blocks a second
constexpr float kPvpKnockback = 3.0f;       // as a creature's blow
constexpr float kVoiceHeight = SBG_PLAYER_HEIGHT * 0.5f;

// The spiked wall: a heart, at most twice a second, and it throws back who is on its points.
constexpr float kSpikeDamage = 2.0f;
constexpr float kSpikeSeconds = 0.5f;
constexpr float kSpikeKnockback = 4.0f;
constexpr auto kSpikeMargin = static_cast<double>(0.1f);  // who leans on the wall only shares its side
constexpr float kPointsSide = 0.45f;                      // so far in front of its middle the points are; beside and behind it there are none

void body_box(const Player& p, double box[6]) {
    const double half = static_cast<double>(SBG_PLAYER_WIDTH) / 2.0;
    box[0] = p.x() - half;
    box[1] = p.y();
    box[2] = p.z() - half;
    box[3] = p.x() + half;
    box[4] = p.y() + static_cast<double>(SBG_PLAYER_HEIGHT);
    box[5] = p.z() + half;
}

// The way the points lean of the first spiked wall that a body presses on.
std::optional<std::array<float, 2>> points_touching(const World& world, const double box[6]) {
    const int64_t from[3] = {java::floor_long(box[0] - kSpikeMargin), java::floor_long(box[1]), java::floor_long(box[2] - kSpikeMargin)};
    const int64_t to[3] = {java::to_long(std::ceil(box[3] + kSpikeMargin)), java::to_long(std::ceil(box[4])), java::to_long(std::ceil(box[5] + kSpikeMargin))};
    const double middle_x = (box[0] + box[3]) * 0.5, middle_z = (box[2] + box[5]) * 0.5;
    for (int64_t x = from[0]; x < to[0]; ++x) {
        for (int64_t y = from[1]; y < to[1]; ++y) {
            for (int64_t z = from[2]; z < to[2]; ++z) {
                if (world.block_there({x, y, z}) != world.blocks().PALISADE) continue;
                const Text state = world.own_state({x, y, z});
                const auto facing = static_cast<size_t>(facing::of_turns(palisade::facing_of(state ? TextView(*state) : std::nullopt)));
                const std::array<float, 2> lean{static_cast<float>(facing::DX[facing]), static_cast<float>(facing::DZ[facing])};
                const auto off_x = static_cast<float>(middle_x - (static_cast<double>(x) + 0.5)), off_z = static_cast<float>(middle_z - (static_cast<double>(z) + 0.5));
                if (off_x * lean[0] + off_z * lean[1] > kPointsSide) return lean;
            }
        }
    }
    return std::nullopt;
}

float squared_between(const Player& a, const Player& b) {
    const double dx = a.x() - b.x(), dy = a.y() - b.y(), dz = a.z() - b.z();
    return static_cast<float>(std::min(static_cast<double>(std::numeric_limits<float>::max()), dx * dx + dy * dy + dz * dz));
}

net::PlayerHealthS2C packet_of(const Player& p, int8_t cause) { return {p.player_id(), p.vitals().health(), p.vitals().max_health(), p.is_dead(), cause}; }

}  // namespace

// ---- What comes in ------------------------------------------------------------------------------------------------------------------------------

void HealthHandler::on_player_state(Player& player, int16_t flags, int64_t now) {
    if (!player.is_live_in_world()) return;
    if (const living::Entity* const captor = player.captor(); captor != nullptr && vehicles::seats_of(*captor).beyond(player.at())) {
        player.set_captor({});  // something took him out of its grip
    }
    const float fall = player.vitals().on_state_report(player.x(), player.y(), player.z(), flags, player.seated_vehicle() != nullptr || player.is_constrained(), now);
    if (fall > 0.0f) hurt(player, fall, Cause::FALL, now);
}

void HealthHandler::tick(float seconds, int64_t now) {
    World& world = ctx_.world();
    sbg_cells there{};  // he may have said that he is where no land is
    there.user = &world;
    there.block = [](void* w, int64_t x, int64_t y, int64_t z) { return static_cast<const World*>(w)->block_there({x, y, z}); };
    const Cells cells(&there);
    for (const auto& [number, p] : ctx_.players()) {
        Player& player = *p;
        if (!player.is_live_in_world()) continue;
        PlayerVitals& vitals = player.vitals();
        vitals.apply_max_health(player.compute_max_health());
        if (const float burn = vitals.on_burn_tick(seconds); burn > 0.0f) {
            hurt(player, combat::tick(burn, 0, combat_rules::rolls_of(world.random().stream("players"))).amount, Cause::MOB, now);
        }
        double box[6];
        body_box(player, box);
        const bool flying = net::player_flags::has(player.movement_flags(), net::player_flags::FLYING);
        const float cactus = vitals.on_cactus_contact(player::touches_cactus(ctx_.content(), cells, box), flying, seconds, now, SBG_CACTUS_SECONDS, SBG_CACTUS_DAMAGE);
        if (cactus > 0.0f) hurt(player, cactus, Cause::CACTUS, now);
        // Where he was for the cactus, though he may be dead of it.
        const auto points = points_touching(world, box);
        if (vitals.on_spike_contact(points && !flying, seconds, now, kSpikeSeconds)) {
            const float dealt = hurt(player, kSpikeDamage, Cause::CACTUS, now);
            // The way the points lean: from a place behind him.
            if (dealt > 0.0f) knockback(player, {player.x() - static_cast<double>((*points)[0]), player.y(), player.z() - static_cast<double>((*points)[1])}, kSpikeKnockback);
        }
    }
    flush();
}

void HealthHandler::handle_life(Player& player, const net::PlayerLifeC2S& life, int64_t now) {
    if (!life.dead) {
        if (player.is_dead()) respawn(player, now);
    } else if (player.is_live_in_world() && player.allow_claimed_death()) {
        hurt(player, player.vitals().health(), Cause::SELF, now);
    }
}

// He is protected from his first report on, not from now: his client may still be building its world.
void HealthHandler::on_peer_joined(Player& joined) {
    joined.send(net::PvpStateS2C{ctx_.level().record().pvp});
    for (const auto& [number, other] : ctx_.players()) {
        if (other.get() != &joined && other->handshake_done()) joined.send(packet_of(*other, Cause::NONE));
    }
    joined.vitals().apply_max_health(joined.compute_max_health());
    joined.vitals().mark_dirty();
}

void HealthHandler::handle_player_damage(Player& attacker, const net::PlayerDamageC2S& claim) {
    const PlayerRef target = ctx_.player(claim.target_player_id);
    if (!ctx_.level().record().pvp || target == nullptr || target.get() == &attacker || !attacker.is_live_in_world() || !target->is_live_in_world()) return;
    if (!(claim.amount > 0.0f) || !std::isfinite(claim.amount)) return;
    const std::optional<HitKind> kind = hit_kind(claim.hit_kind);
    const int64_t now = ctx_.now();
    const int64_t nobody = SBG_NONE;
    float most = 0;
    int32_t source = SBG_BY_PLAYER;
    if (kind == HitKind::melee) {
        double box[6];
        body_box(*target, box);
        if (!combat_rules::within_melee_reach(attacker.at(), box) || !attacker.combat().try_melee(now)) return;
        most = combat_rules::max_melee_damage(ctx_.content(), attacker.inventory().held_item_id(), claim.crit);
        sbg_allowed more{};
        if (claim.crit && ctx_.rules.yes(ctx_.rules.h.ability_hit, attacker.player_id(), nobody, int32_t{SBG_KIND_MELEE}, int32_t{1}, &more)) {
            most = java::max(most, more.damage);
        }
    } else if (kind == HitKind::ability) {
        sbg_allowed allowed{};
        if (!ctx_.rules.yes(ctx_.rules.h.ability_hit, attacker.player_id(), nobody, int32_t{SBG_KIND_ABILITY}, claim.crit ? 1 : 0, &allowed)
            || squared_between(attacker, *target) > allowed.reach * allowed.reach || !attacker.combat().try_ability_hit(allowed, now)) {
            return;
        }
        most = allowed.damage;
        if (claim.source == SBG_BY_ARCANE) source = SBG_BY_ARCANE;
    } else {
        return;
    }
    const float dealt = hurt(*target, java::min(claim.amount, most), Cause::PLAYER, now);
    if (dealt <= 0.0f) return;
    if (kind == HitKind::melee) {
        knockback(*target, attacker.at(), kPvpKnockback);
        apply_lifesteal(attacker, dealt);
    }
    credit(attacker, *target, dealt, source, *kind, claim.crit);
}

bool HealthHandler::hit_by_player_projectile(Player* shooter, Player& target, float amount, bool crit) {
    if (!ctx_.level().record().pvp) return false;  // it flies on
    const float dealt = hurt(target, amount, Cause::PLAYER, ctx_.now());
    if (dealt > 0.0f && shooter != nullptr) credit(*shooter, target, dealt, SBG_BY_ARROW, HitKind::projectile, crit);
    return true;
}

// Only his client knows whether he rages enough; the rules say whether he can at all.
void HealthHandler::apply_lifesteal(Player& attacker, float dealt) {
    if (!(dealt > 0.0f) || attacker.is_dead() || !net::player_flags::has(attacker.movement_flags(), net::player_flags::LIFESTEAL)) return;
    const auto steal = ctx_.rules.h.life_steal;
    if (steal == nullptr) return;
    if (const float back = steal(ctx_.rules.h.user, attacker.player_id(), dealt); back > 0.0f) attacker.vitals().heal(back);
}

// ---- What comes of it -----------------------------------------------------------------------------------------------------------------------------

float HealthHandler::hurt(Player& player, float amount, int8_t cause, int64_t now) {
    if (!player.is_live_in_world() || (player.invincible && cause != Cause::SELF)) return 0.0f;
    const float taken = player.vitals().damage(amount, cause, now);
    if (taken <= 0.0f) return 0.0f;
    const bool dies = player.vitals().health() <= 0.0f;
    voice(player, dies);
    if (dies) kill(player);
    return taken;
}

void HealthHandler::knockback(Player& player, const Vec3d& from, float speed) {
    if (!(speed > 0.0f) || player.is_dead()) return;
    const auto dx = static_cast<float>(player.x() - from.x), dz = static_cast<float>(player.z() - from.z);
    const auto length = static_cast<float>(std::sqrt(static_cast<double>(dx * dx + dz * dz)));
    if (length < 0.01f) return;  // he stands on his attacker: there is no way to go
    player.send(net::PlayerKnockbackS2C{dx / length * speed, kKnockbackLift, dz / length * speed});
}

// Dead before anything else, so that he picks up nothing of what he drops and nobody minds him any more.
void HealthHandler::kill(Player& player) {
    player.set_dead(true);
    player.vitals().mark_dirty();
    player.set_captor({});
    ctx_.rules.tell(ctx_.rules.h.rune_drop, player.player_id());
    ctx_.parts.vehicles->on_peer_left(player);
    ctx_.parts.players->scatter_inventory(player);
    make_noise(ctx_, player.at(), SBG_LOUD_DEATH);
}

void HealthHandler::respawn(Player& player, int64_t now) {
    const Vec3d spawn = ctx_.level().spawn();
    player.set_dead(false);
    player.vitals().apply_max_health(player.compute_max_health());
    player.vitals().restore(now);
    player.update_state(spawn.x, spawn.y, spawn.z, player.yaw(), player.pitch());
    player.movement().reset(now);
    player.send(net::PlayerPositionS2C{spawn.x, spawn.y, spawn.z, 0});
}

void HealthHandler::flush() {
    for (const auto& [number, p] : ctx_.players()) {
        if (p->handshake_done() && p->vitals().take_dirty()) ctx_.broadcast(Packet::of(packet_of(*p, p->vitals().take_cause())));
    }
}

void HealthHandler::credit(Player& attacker, const Player& target, float dealt, int32_t source, HitKind kind, bool crit) {
    net::KillCreditS2C out;
    out.entity_type = SBG_REMOTE_PLAYER;
    out.damage_dealt = dealt;
    out.killed = target.is_dead();
    out.source = static_cast<int8_t>(source);
    out.hit_kind = static_cast<int8_t>(kind);
    out.crit = crit;
    out.x = target.x();
    out.y = target.y() + static_cast<double>(combat_rules::EYE_HEIGHT);
    out.z = target.z();
    attacker.send(out);
}

// He hears himself as well.
void HealthHandler::voice(const Player& player, bool dies) {
    const Vec3d mouth{player.x(), player.y() + static_cast<double>(kVoiceHeight), player.z()};
    sounds::send_near(ctx_, sounds::of_entity(SBG_REMOTE_PLAYER, dies ? "death" : "hurt", mouth), nullptr);
}

}  // namespace stonebreak::server
