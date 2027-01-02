#include "game/server/entities.hpp"

#include "game/java_math.hpp"
#include "game/living/types.hpp"
#include "game/minds/senses.hpp"
#include "game/server/health.hpp"
#include "game/server/locator.hpp"
#include "game/server/player.hpp"
#include "game/server/player_inventory.hpp"
#include "game/server/replicas.hpp"
#include "game/vehicles/seats.hpp"
#include "stonebreak/things.h"

#include <algorithm>
#include <array>
#include <cmath>
#include <cstdio>
#include <limits>
#include <set>
#include <utility>

namespace stonebreak::server {

namespace {

using living::Entity;
using living::Ref;

constexpr int32_t kCreative = 1;
constexpr float kShearReach = 8.0f;  // the client aims; this only bounds it
constexpr int64_t kShearNanos = 500'000'000;
constexpr int64_t kKnockbackAfterHitNanos = 500'000'000;
constexpr float kPushAcross = 9.0f, kPushUp = 4.0f;  // the strongest an ability has
constexpr float kShotFrom = 8.0f;                    // a shot begins so near its shooter,
constexpr float kScatteredFrom = 32.0f;              // and what is thrown out over the ground so near
constexpr float kFastestArrow = 60.0f;

mason::host::ReplicationSettings settings() {
    mason::host::ReplicationSettings s;
    s.cell_size = 16;
    s.exit_margin = 2;     // as far as chunks are kept
    s.resync_ticks = 40;   // what was lost on the way is right again after two seconds
    s.dropped_ticks = 10;
    s.min_move = 0.005f;
    s.min_yaw = 0.5f;
    return s;
}

// A living one, a player's figure too.
bool is_living(const Entity& e) { return e.type().living != 0; }

float squared_to(const Player& player, const Entity& e) {
    const double dx = e.s.x - player.x(), dy = e.s.y - player.y(), dz = e.s.z - player.z();
    return static_cast<float>(std::min(static_cast<double>(std::numeric_limits<float>::max()), dx * dx + dy * dy + dz * dz));
}

int32_t usual_damage(int32_t source) {
    switch (source) {
        case SBG_BY_ARROW: return SBG_PIERCING;
        case SBG_BY_FIRE: return SBG_FIRE;
        case SBG_BY_ARCANE: return SBG_ARCANE;
        default: return SBG_UNTYPED;
    }
}

int32_t damage_of(int8_t wire, int32_t source) { return wire >= 0 && wire < SBG_DAMAGE_TYPES ? wire : usual_damage(source); }

// How loud it is to loose one. What is scattered over the ground makes no sound, so that it gives nobody away.
float launch_loudness(int8_t kind) {
    using Shot = net::ProjectileSpawnC2S;
    switch (kind) {
        case Shot::ARROW: return SBG_LOUD_SHOT;
        case Shot::FIRE_BOLT: return 6.0f;
        case Shot::RUNE_BOLT: return 5.0f;
        case Shot::RUNE_CONE: return 6.0f;
        case Shot::LIGHT_ORB: return 3.0f;
        default: return 0.0f;
    }
}

bool of_the_rules(int8_t kind) {
    using Shot = net::ProjectileSpawnC2S;
    return kind == Shot::CALTROP || kind == Shot::RUNE_BOLT || kind == Shot::RUNE_CONE || kind == Shot::LIGHT_ORB;
}

}  // namespace

// Hands the packets to the players' connections, and counts whom they went to.
class EntityHandler::Outbound final : public mason::host::ReplicationHost {
public:
    explicit Outbound(EntityHandler& of) : of_(of) {}

    std::string spawn_data(int32_t id) override {
        Entity* const e = of_.entity(id);
        return e == nullptr ? std::string() : replicas::metadata_for(of_.ctx_.rules, *e);
    }
    bool send(int32_t viewer, mason::host::ReplicationPacket packet, bool droppable) override {
        reached_.insert(viewer);
        const PlayerRef player = of_.ctx_.player(viewer);
        return player == nullptr || player->send(Packet::of(std::move(packet)), droppable);
    }
    int32_t reached() const { return static_cast<int32_t>(reached_.size()); }

private:
    EntityHandler& of_;
    std::set<int32_t> reached_;
};

EntityHandler::EntityHandler(Context& ctx) : ctx_(ctx), replication_(replicas::schema(), settings()) {}

// ---- Who is there, and who hears of it --------------------------------------------------------------------------------------------------------

void EntityHandler::on_session_start() {
    next_network_ = 1;
    clear_tracking();
    for (const Ref& e : ctx_.entities().all(false)) {
        if (replicas::replicated(*e)) track(*e);
    }
}

void EntityHandler::on_session_end() { clear_tracking(); }

void EntityHandler::clear_tracking() {
    replication_.clear();
    by_network_.clear();
}

void EntityHandler::on_entity_spawned(Entity& e) {
    if (!replicas::replicated(e)) return;
    update_viewers();
    track(e);
    const int32_t sent_to = flush();
    // There are few enough of them for a line each; the client has one to go with it.
    if (e.s.type == SBG_BLOCK_DROP || e.s.type == SBG_ITEM_DROP) {
        std::array<char, 200> line{};
        std::snprintf(line.data(), line.size(), "%s spawn netId=%d at (%.1f, %.1f, %.1f) sent to %d interested player(s)", e.type().id, e.s.network, e.s.x, e.s.y,
                      e.s.z, sent_to);
        log::info(line.data());
    }
}

void EntityHandler::on_entity_despawned(Entity& e) {
    if (e.seats != nullptr && e.seats->captor()) e.s.alive = 0;  // out of the world: it holds nobody any more
    if (by_network_.erase(e.s.network) != 0) {
        replication_.untrack(e.s.network);
        flush();
    }
}

void EntityHandler::on_peer_joined(Player& player) {
    update_viewer(player);
    replication_.reset_viewer(player.player_id());
    flush();
}

void EntityHandler::on_peer_resync(Player& player) {
    update_viewer(player);
    replication_.resend_to(player.player_id());
    flush();
}

void EntityHandler::on_peer_left(const Player& player) { replication_.remove_viewer(player.player_id()); }

Entity* EntityHandler::entity(int32_t network) const {
    const auto found = by_network_.find(network);
    return found == by_network_.end() ? nullptr : found->second.get();
}

void EntityHandler::tick() {
    update_viewers();
    auto& states = replication_.states();
    for (const auto& [network, e] : by_network_) {
        if (e->alive()) replicas::write_state(ctx_.rules, *e, states);
    }
    replication_.tick();
    flush();
}

void EntityHandler::track(Entity& e) {
    if (e.s.network < 0) e.s.network = next_network_++;
    const Ref before = std::exchange(by_network_[e.s.network], Ref(&e));
    if (before && before.get() != &e) replication_.untrack(e.s.network);
    replicas::write_state(ctx_.rules, e, replication_.states());
    replication_.track();
}

void EntityHandler::update_viewers() {
    for (const auto& [number, player] : ctx_.players()) update_viewer(*player);
}

// Who has not said where he is yet stands at the spawn.
void EntityHandler::update_viewer(const Player& player) {
    const Vec3d at = player.has_reported_position() ? player.at() : ctx_.level().spawn();
    replication_.viewer(player.player_id(), at.x, at.z, player.handshake_done() ? player.view_distance_chunks() : -1);
}

int32_t EntityHandler::flush() {
    Outbound out(*this);
    replication_.flush(out);
    return out.reached();
}

void EntityHandler::echo_variant(const Player& player, int32_t network) {
    const Entity* const e = entity(network);
    if (e == nullptr || !is_living(*e)) return;
    replication_.resend_field(player.player_id(), network, replicas::VARIANT);
    flush();
}

// ---- What players do to them ------------------------------------------------------------------------------------------------------------------

void EntityHandler::handle_entity_damage(Player& player, const net::EntityDamageC2S& claim) {
    const Ref held(entity(claim.target_network_id));
    if (!held) return;  // it may have gone while the blow was on its way
    Entity& e = *held;
    if (e.s.type == SBG_LIGHT_ORB) {
        hit_light_orb(player, e, claim);
        return;
    }
    if (!is_living(e) || !e.alive() || e.figure()) return;  // a hit on a player is a PlayerDamageC2S
    if (!player.is_live_in_world()) return;
    if (!(claim.amount > 0.0f) || !std::isfinite(claim.amount)) return;
    const std::optional<HitKind> kind = hit_kind(claim.hit_kind);
    const int64_t now = ctx_.now();
    int32_t source = SBG_BY_PLAYER;
    float most = 0;
    if (kind == HitKind::melee) {
        double box[6];
        e.box(box);
        if (!combat_rules::within_melee_reach(player.at(), box) || !player.combat().try_melee(now)) return;
        most = combat_rules::max_melee_damage(ctx_.content(), player.inventory().held_item_id(), claim.crit);
        sbg_allowed more{};
        if (claim.crit && ctx_.rules.yes(ctx_.rules.h.ability_hit, player.player_id(), e.who(), int32_t{SBG_KIND_MELEE}, int32_t{1}, &more)) {
            most = java::max(most, more.damage);
        }
    } else if (kind == HitKind::ability) {
        sbg_allowed allowed{};
        if (!ctx_.rules.yes(ctx_.rules.h.ability_hit, player.player_id(), e.who(), int32_t{SBG_KIND_ABILITY}, claim.crit ? 1 : 0, &allowed)
            || squared_to(player, e) > allowed.reach * allowed.reach || !player.combat().try_ability_hit(allowed, now)) {
            return;
        }
        most = allowed.damage;
        if (claim.source == SBG_BY_ARCANE) source = SBG_BY_ARCANE;
    } else {
        return;  // shots are the server's own: nobody tells it of them
    }

    sbg_blow blow{};
    blow.amount = java::min(claim.amount, most);
    blow.crit = claim.crit ? 1 : 0;
    blow.source = source;
    blow.damage_type = damage_of(claim.type, source);
    // What the server has in his hand, or else a new number each time would get around the half second it is safe.
    blow.weapon = kind == HitKind::melee ? player.inventory().held_item_id() : int32_t{SBG_BLOW_NO_WEAPON};
    blow.kind = blow.weapon != SBG_BLOW_NO_WEAPON ? SBG_KIND_MELEE : SBG_KIND_ABILITY;
    blow.from_known = 1;
    blow.from_x = player.x();
    blow.from_y = player.y();
    blow.from_z = player.z();
    const float before = e.s.health;
    const bool unaware = e.senses != nullptr ? e.senses->unaware() : ctx_.rules.yes(ctx_.rules.h.unaware, e.who());
    player.record_hit(claim.target_network_id, now);
    e.hit(blow);
    const float dealt = before - java::max(0.0f, e.s.health);
    if (!(dealt > 0.0f)) return;
    // It is heard, unless it killed one that never saw it coming: then there is only the body that falls.
    if (e.alive() || !unaware) make_noise(ctx_, e.at(), player.quieted(SBG_LOUD_MELEE));
    send_kill_credit(player, e, dealt, !e.alive(), source, *kind, {claim.crit, false});
    if (kind == HitKind::melee) ctx_.parts.health->apply_lifesteal(player, dealt);
}

// Anybody can put out an orb of light with a blow, but not his own by a stray one.
void EntityHandler::hit_light_orb(Player& player, Entity& e, const net::EntityDamageC2S& claim) {
    auto* const orb = static_cast<sbg_entity*>(&e);
    const sbg_orb_state* const values = sbg_orb_values(orb);
    if (values == nullptr || !e.alive() || values->out != 0 || !player.is_live_in_world() || hit_kind(claim.hit_kind) != HitKind::melee
        || e.s.owner == player.player_id()) {
        return;
    }
    // Its middle is its place.
    constexpr double kHalf = static_cast<double>(SBG_ORB_SIZE) * 0.5;
    const double box[6] = {e.s.x - kHalf, e.s.y - kHalf, e.s.z - kHalf, e.s.x + kHalf, e.s.y + kHalf, e.s.z + kHalf};
    if (!combat_rules::within_melee_reach(player.at(), box) || !player.combat().try_melee(ctx_.now())) return;
    sbg_orb_put_out(orb);
    make_noise(ctx_, e.at(), player.quieted(SBG_LOUD_MELEE));
}

void EntityHandler::handle_entity_status_effect(Player& player, const net::EntityStatusEffectC2S& claim) {
    const Ref e(entity(claim.target_network_id));
    if (!e || !is_living(*e) || !e->alive() || !player.is_live_in_world() || e->figure()) return;
    if (claim.effect_id < 0 || claim.effect_id >= SBG_EFFECTS) return;
    sbg_allowed allowed{};
    if (!ctx_.rules.yes(ctx_.rules.h.effect, player.player_id(), e->who(), static_cast<int32_t>(claim.effect_id), &allowed)) return;
    if (!(claim.duration > 0.0f) || !std::isfinite(claim.duration) || !std::isfinite(claim.magnitude)) return;
    if (squared_to(player, *e) > allowed.reach * allowed.reach || !player.combat().try_status_intent(ctx_.now())) return;
    e->affect(claim.effect_id, java::min(claim.duration, allowed.seconds), java::max(0.0f, java::min(allowed.strength, claim.magnitude)), -1);
}

void EntityHandler::handle_entity_knockback(Player& player, const net::EntityKnockbackC2S& push) {
    const Ref e(entity(push.target_network_id));
    if (!e || !is_living(*e) || !e->alive()) return;
    if (!player.hit_recently(push.target_network_id, ctx_.now(), kKnockbackAfterHitNanos)) return;
    const auto length = static_cast<float>(std::sqrt(static_cast<double>(push.dir_x * push.dir_x + push.dir_z * push.dir_z)));
    if (!(length > 1e-4f) || !std::isfinite(length) || !std::isfinite(push.horizontal) || !std::isfinite(push.vertical)) return;
    e->push({push.dir_x / length, 0.0f, push.dir_z / length}, java::max(0.0f, java::min(kPushAcross, push.horizontal)),
            java::max(0.0f, java::min(kPushUp, push.vertical)));
}

// The client shows it shorn before it asks: whoever is refused is told how it really looks.
void EntityHandler::handle_entity_shear(Player& player, const net::EntityShearC2S& shear) {
    const Ref e(entity(shear.target_network_id));
    if (!e || e->s.type != SBG_SHEEP || !e->alive()) return;
    const int64_t now = ctx_.now();
    bool shorn = false;
    if (now - player.last_shear_nanos() >= kShearNanos) {
        player.mark_shear_request(now);
        const auto dx = static_cast<float>(e->s.x - player.x()), dy = static_cast<float>(e->s.y - player.y()), dz = static_cast<float>(e->s.z - player.z());
        shorn = player.inventory().held_item_id() == ctx_.content().items.SHEARS && !(dx * dx + dy * dy + dz * dz > kShearReach * kShearReach)
                && ctx_.rules.yes(ctx_.rules.h.shear, player.player_id(), e->who());
    }
    if (!shorn) echo_variant(player, shear.target_network_id);
}

void EntityHandler::send_kill_credit(Player& player, Entity& victim, float dealt, bool killed, int32_t source, HitKind kind, const Roll& roll) {
    net::KillCreditS2C credit;
    credit.entity_type = victim.s.type;
    credit.damage_dealt = dealt;
    credit.killed = killed;
    credit.xp_reward = killed ? ctx_.rules.ask(0, ctx_.rules.h.worth, victim.who()) : 0;
    credit.target_network_id = victim.s.network;
    credit.source = static_cast<int8_t>(source);
    credit.hit_kind = static_cast<int8_t>(kind);
    credit.crit = roll.crit;
    credit.saved = roll.saved;
    credit.x = victim.s.x;
    credit.y = victim.s.y + static_cast<double>(victim.s.height * 0.9f);
    credit.z = victim.s.z;
    if (credit.xp_reward > 0) {
        character::Character& stats = player.server_stats();
        stats.add_xp(credit.xp_reward);
        stats.publish();
        player.send_progression();
    }
    player.send(credit);
    if (player.is_mob_targetable() && !player.spectator && player.game_mode != kCreative) ctx_.rules.tell(ctx_.rules.h.hurt_by, player.player_id(), victim.who());
}

void EntityHandler::send_kill_credit_to(int32_t player, Entity& victim, float dealt, bool killed, int32_t source, const Roll& roll) {
    if (const PlayerRef p = ctx_.player(player)) send_kill_credit(*p, victim, dealt, killed, source, HitKind::projectile, roll);
}

// ---- Shots --------------------------------------------------------------------------------------------------------------------------------------

int32_t EntityHandler::count_owned(int32_t player, int32_t type) const {
    const std::vector<Ref> all = ctx_.entities().all(true);  // those to come too: several may be loosed in one tick
    return static_cast<int32_t>(std::count_if(all.begin(), all.end(), [&](const Ref& e) { return e->s.type == type && e->s.owner == player && e->alive(); }));
}

void EntityHandler::handle_projectile_spawn(Player& player, const net::ProjectileSpawnC2S& shot) {
    if (!std::isfinite(shot.x) || !std::isfinite(shot.y) || !std::isfinite(shot.z) || !std::isfinite(shot.vx) || !std::isfinite(shot.vy) || !std::isfinite(shot.vz)
        || !std::all_of(shot.params.begin(), shot.params.end(), [](float p) { return std::isfinite(p); })) {
        return;
    }
    const auto refuse = [&] {  // his client took the arrow already
        if (shot.kind == net::ProjectileSpawnC2S::ARROW) player.send(player.inventory_sync());
    };
    const std::optional<combat_rules::ShotRule> rule = combat_rules::shot_rule(ctx_.content(), shot.kind);
    if ((!rule && !of_the_rules(shot.kind)) || !player.is_live_in_world()) {
        refuse();
        return;
    }
    const double dx = shot.x - player.x(), dy = shot.y - player.y(), dz = shot.z - player.z();
    const float reach = shot.kind == net::ProjectileSpawnC2S::CALTROP ? kScatteredFrom : kShotFrom;
    if (dx * dx + dy * dy + dz * dz > static_cast<double>(reach * reach)) {
        refuse();
        return;
    }
    const auto heard = [&] { make_noise(ctx_, player.at(), player.quieted(launch_loudness(shot.kind))); };
    if (!rule) {
        sbg_cast cast{};
        cast.kind = shot.kind;
        cast.at[0] = shot.x;
        cast.at[1] = shot.y;
        cast.at[2] = shot.z;
        cast.way[0] = shot.vx;
        cast.way[1] = shot.vy;
        cast.way[2] = shot.vz;
        cast.params = shot.params.data();
        cast.param_count = static_cast<int32_t>(shot.params.size());
        cast.number = shot.seq;
        if (ctx_.rules.yes(ctx_.rules.h.shot, player.player_id(), static_cast<const sbg_cast*>(&cast))) heard();
        return;
    }
    if (player.inventory().held_item_id() != rule->held_item || count_owned(player.player_id(), rule->live_type) >= rule->max_live
        || !player.combat().try_shot(shot.kind, *rule, ctx_.now())) {
        refuse();
        return;
    }
    const Vec3d at{shot.x, shot.y, shot.z};
    Vec3f way{shot.vx, shot.vy, shot.vz};
    if (way.length_squared() < 1e-6f) return;
    if (!std::isfinite(way.length_squared())) {  // too fast to have a direction
        refuse();
        return;
    }
    Ref loosed;
    if (shot.kind == net::ProjectileSpawnC2S::ARROW) {
        if (!player.inventory().debit(ctx_.content().items.ARROW, 1)) {
            player.send(player.inventory_sync());
            return;
        }
        if (const float speed = way.length(); speed > kFastestArrow) way = way * (1.0f / speed * kFastestArrow);
        loosed = ctx_.level().arrow(at, way, player.player_id());
    } else {
        loosed = ctx_.level().fire_bolt(at, way.normalized(), player.player_id(), shot.params);
    }
    if (loosed) heard();
}

}  // namespace stonebreak::server
