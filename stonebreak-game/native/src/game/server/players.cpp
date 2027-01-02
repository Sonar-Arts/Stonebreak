#include "game/server/players.hpp"

#include "game/items.hpp"
#include "game/java_math.hpp"
#include "game/server/container_actions.hpp"
#include "game/server/player.hpp"
#include "game/server/player_inventory.hpp"
#include "game/things/thing.hpp"
#include "stonebreak/generation.h"

#include <algorithm>
#include <cmath>
#include <limits>
#include <utility>

namespace stonebreak::server {

// Without a world, or before he is anywhere in it, nothing can lie before him: then nothing is taken from him either.
bool PlayerHandler::can_drop(const Player& sp) const { return ctx_.has_level() && sp.has_reported_position(); }

// ---- where he is ------------------------------------------------------------------------------------------------------------------------

bool PlayerHandler::is_valid_position(double x, double y, double z) {
    return std::abs(x) <= FARTHEST && std::isfinite(y) && std::abs(z) <= FARTHEST && y >= SBG_MIN_Y - 64.0 && y <= SBG_MAX_Y + MAX_FLIGHT_ABOVE_TOP;
}

// The host goes where he likes, and with cheats everybody. The first report has to be near where he was saved.
bool PlayerHandler::movement_allowed(Player& sp, double x, double y, double z, int64_t now) const {
    if (sp.is_local() || (ctx_.has_level() && ctx_.cheats())) return true;
    if (!sp.has_reported_position()) return MovementGuard::horizontal_distance(sp.x(), sp.z(), x, z) <= MovementGuard::FIRST_REPORT_SLACK;
    return sp.movement().allow_move(sp.x(), sp.y(), sp.z(), x, y, z, now);
}

bool PlayerHandler::handle_player_state(Player& sp, const net::PlayerStateC2S& report, int64_t received_ns) {
    const bool first = !sp.has_reported_position();
    if (!is_valid_position(report.x, report.y, report.z) || !std::isfinite(report.yaw) || !std::isfinite(report.pitch)) return false;
    if (!movement_allowed(sp, report.x, report.y, report.z, received_ns)) {
        if (sp.movement().should_correct(received_ns)) sp.send(net::PlayerPositionS2C{sp.x(), sp.y(), sp.z(), report.number});
        return false;
    }
    sp.update_state(report.x, report.y, report.z, report.yaw, report.pitch);
    sp.set_movement_flags(report.flags);

    if (first) {
        // Until now the others have him where players begin, and the reports below may be dropped while land is on its way to them. This one is not.
        net::PlayerJoinS2C join;
        join.player_id = sp.player_id();
        join.username = sp.username();
        join.x = report.x;
        join.y = report.y;
        join.z = report.z;
        ctx_.broadcast_except(sp, Packet::of(std::move(join)));
    }
    ctx_.broadcast_except(sp, Packet::of(net::PlayerStateS2C{sp.player_id(), report.x, report.y, report.z, report.yaw, report.pitch, report.flags, report.gesture}), true);
    return true;
}

// ---- what he throws away ----------------------------------------------------------------------------------------------------------------

void PlayerHandler::handle_drop_item(Player& sp, const net::DropItemC2S& drop) {
    if (drop.stack.count > 0 && can_drop(sp) && sp.allow_drop()) {
        // Of the kind he named only: a full bucket stays a full one.
        const auto tossed = sp.inventory().debit_stack(drop.stack.item, std::min(drop.stack.count, MAX_DROP_COUNT), drop.stack.state);
        if (tossed) spawn_toss_drop(sp, tossed->item, tossed->count, tossed->state);
    }
    sp.send(sp.inventory_sync());
}

void PlayerHandler::scatter_inventory(Player& sp) {
    if (can_drop(sp)) {
        PlayerInventory& inventory = sp.inventory();
        const auto scatter = [&](const ItemStack& s) {
            if (!s.empty()) spawn_toss_drop(sp, s.item, s.count, s.state);
        };
        for (int32_t i = 0; i < PlayerInventory::TOTAL_SLOTS; i++) scatter(inventory.slot(i));
        scatter(inventory.carried());
        for (int32_t i = 0; i < PlayerInventory::EQUIPMENT_SLOTS; i++) scatter(inventory.equipment(i));
        inventory.clear();
    }
    sp.send(sp.inventory_sync());
}

void PlayerHandler::spawn_toss_drop(Player& sp, int32_t item, int32_t count, const std::optional<std::string>& state) {
    if (!can_drop(sp) || count <= 0) return;
    // The way he looks along the ground (a camera's: 0 is +x), however he holds his head.
    const float yaw = static_cast<float>(java::to_radians(static_cast<double>(sp.yaw())));
    const float fx = static_cast<float>(java::cos(static_cast<double>(yaw)));
    const float fz = static_cast<float>(java::sin(static_cast<double>(yaw)));
    const Vec3d at{sp.x() + fx * 1.5, sp.y() + 1.0, sp.z() + fz * 1.5};
    Level& level = ctx_.level();
    if (minds::Noises* const noises = level.place().noises()) noises->make(at, sp.quieted(SBG_LOUD_DROP), 0);

    const Content& content = ctx_.content();
    const bool block = item != content.blocks.AIR && content.block(item) != nullptr;
    if (!block && content.item(item) == nullptr) return;
    const living::Ref drop = level.drop(at, {item, count, block ? std::nullopt : state}, Vec3f{fx * 2.0f, 1.0f, fz * 2.0f});
    if (!drop) return;
    if (sbg_drop_state* const lies = sbg_drop_values(static_cast<sbg_entity*>(drop.get()))) lies->wait = TOSS_PICKUP_DELAY_SECONDS;
}

bool PlayerHandler::deposit_carried_to_inventory_or_world(Player& sp) {
    PlayerInventory& inventory = sp.inventory();
    ItemStack& carried = inventory.carried();
    if (carried.empty()) return false;
    carried.count -= inventory.add_stack(carried);
    if (!carried.empty()) {
        if (!can_drop(sp)) return true;  // he keeps the rest on his cursor until there is a place for it
        spawn_toss_drop(sp, carried.item, carried.count, carried.state);
    }
    inventory.set_carried({});
    return true;
}

// ---- what he holds ----------------------------------------------------------------------------------------------------------------------

// The others hear of it at the end of the tick, once, however fast he turns through his slots.
void PlayerHandler::handle_hotbar_select(Player& sp, const net::HotbarSelectC2S& select) {
    if (select.slot < 0 || select.slot >= PlayerInventory::HOTBAR_SIZE) {
        sp.send(sp.inventory_sync());
        return;
    }
    sp.inventory().select_hotbar_slot(select.slot);
}

void PlayerHandler::broadcast_held_item_changes() {
    for (const auto& [number, sp] : ctx_.players()) {
        if (!sp->handshake_done()) continue;
        if (const auto held = sp->take_held_item_change()) ctx_.broadcast(Packet::of(net::PlayerHeldItemS2C{sp->player_id(), *held}));
    }
}

void PlayerHandler::handle_consume_held(Player& sp, const net::ConsumeHeldC2S& bite) {
    sp.record_action_seq(bite.seq);
    // Somebody who lacks nothing does not eat.
    if (!sp.is_dead() && !sp.vitals().is_full_health() && sp.inventory().consume_held_food(bite.item)) {
        if (const auto food = items::food(ctx_.content(), bite.item)) sp.vitals().heal(food->heal);
    }
    sp.send(sp.inventory_sync());
}

void PlayerHandler::handle_container_action(Player& sp, const net::ContainerActionC2S& a) {
    sp.record_action_seq(a.seq);
    // What is too much for his slots has to have a place to lie in.
    if (!can_drop(sp)) {
        sp.send(sp.inventory_sync());
        return;
    }
    if (ctx_.parts.containers->apply(sp, a)) sp.queue_inventory_sync();  // one for a whole drag over many slots
}

// ---- for those who come in --------------------------------------------------------------------------------------------------------------

void PlayerHandler::on_peer_joined(Player& joined) {
    for (const auto& [number, other] : ctx_.players()) {
        if (other->player_id() == joined.player_id()) continue;
        joined.send(net::PlayerHeldItemS2C{other->player_id(), other->inventory().held_item_id()});
    }
}

void PlayerHandler::on_peer_resync(Player& sp) {
    const Vec3d spawn = ctx_.has_level() ? ctx_.level().spawn() : Vec3d{0, 80, 0};
    for (const auto& [number, other] : ctx_.players()) {
        if (other->player_id() == sp.player_id() || !other->handshake_done()) continue;
        const Vec3d at = other->has_reported_position() ? other->at() : spawn;
        net::PlayerJoinS2C join;
        join.player_id = other->player_id();
        join.username = other->username();
        join.x = at.x;
        join.y = at.y;
        join.z = at.z;
        sp.send(std::move(join));
        sp.send(net::PlayerHeldItemS2C{other->player_id(), other->inventory().held_item_id()});
    }
}

// ---- what he picks up -------------------------------------------------------------------------------------------------------------------

Player* PlayerHandler::nearest_eligible_pickup_candidate(const Players& players, const Vec3d& at, float range, int32_t item,
                                                         const std::optional<std::string>& state) {
    const float most = range * range;
    Player* nearest = nullptr;
    float nearest_sq = std::numeric_limits<float>::max();
    for (const auto& [number, sp] : players) {
        if (!sp->is_live_in_world()) continue;
        const float dx = static_cast<float>(at.x - sp->x()), dy = static_cast<float>(at.y - sp->y()), dz = static_cast<float>(at.z - sp->z());
        const float sq = dx * dx + dy * dy + dz * dz;
        if (sq <= most && sq < nearest_sq && sp->inventory().room_for(item, 1, state) > 0) {
            nearest = sp.get();
            nearest_sq = sq;
        }
    }
    return nearest;
}

int32_t PlayerHandler::try_pickup(const Vec3d& at, float range, const net::NetItemStack& stack) {
    if (stack.empty()) return 0;
    Player* const nearest = nearest_eligible_pickup_candidate(ctx_.players(), at, range, stack.item, stack.state);
    if (nearest == nullptr) return 0;
    const int32_t taken = nearest->inventory().room_for(stack.item, stack.count, stack.state);
    give_to_player(nearest, net::NetItemStack(stack.item, taken, stack.state));
    return taken;
}

int32_t PlayerHandler::take(living::Entity& drop, int32_t count) {
    const auto stack = things::drop_stack(drop);
    return stack ? try_pickup(drop.at(), PICKUP_RANGE, net::NetItemStack::of(*stack, count)) : 0;
}

void PlayerHandler::give_to_player(Player* sp, const net::NetItemStack& stack) {
    if (sp == nullptr || stack.empty()) return;
    const int32_t added = sp->inventory().add(stack.item, stack.count, stack.state);
    if (stack.count > added) spawn_toss_drop(*sp, stack.item, stack.count - added, stack.state);
    if (added > 0) sp->send(net::GiveItemS2C{net::NetItemStack(stack.item, added, stack.state)});
    sp->queue_inventory_sync();  // a whole heap picked up in one tick is one sync
}

}  // namespace stonebreak::server
