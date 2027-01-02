#include "game/server/vehicles.hpp"

#include "game/server/blocks.hpp"
#include "game/server/combat.hpp"
#include "game/server/entities.hpp"
#include "game/server/player.hpp"
#include "game/server/player_inventory.hpp"

#include <cmath>

namespace stonebreak::server {

namespace {

// A report may put the boat so far from where its rower is: his seat, and what lies between two reports. His own are held to what anybody can move, so
// it goes no faster than he may.
constexpr float kRowerGap = 4.0f;

bool within(const Player& player, double x, double y, double z, float most) {
    const double dx = x - player.x(), dy = y - player.y(), dz = z - player.z();
    return dx * dx + dy * dy + dz * dz <= static_cast<double>(most * most);
}

// As far as a blow.
bool in_reach(const Player& player, const vehicles::Boat& boat) {
    double box[6];
    boat.box(box);
    return combat_rules::within_melee_reach(player.at(), box);
}

}  // namespace

void VehicleHandler::handle_action(Player& player, const net::VehicleActionC2S& a) {
    switch (a.action) {
        case net::VehicleActionC2S::PLACE: place(player, a); break;
        case net::VehicleActionC2S::BOARD: board(player, boat(a.network_id)); break;
        case net::VehicleActionC2S::DISMOUNT: dismount(player); break;
        case net::VehicleActionC2S::HIT: hit(player, boat(a.network_id)); break;
        default: break;
    }
}

void VehicleHandler::handle_move(Player& player, const net::VehicleMoveC2S& m) {
    vehicles::Boat* const b = boat(m.network_id);
    if (b == nullptr || b->b.player[SBG_BOAT_ROWER] != player.player_id() || !std::isfinite(m.x) || !std::isfinite(m.y) || !std::isfinite(m.z) || !std::isfinite(m.yaw)) {
        return;
    }
    if (!within(player, m.x, m.y, m.z, kRowerGap)) return;  // the next one goes on from where the server has it
    b->moved({m.x, m.y, m.z}, m.yaw, sbg_oar_of_steps(m.oar_left), sbg_oar_of_steps(m.oar_right));
}

void VehicleHandler::on_peer_left(Player& player) { dismount(player); }

void VehicleHandler::place(Player& player, const net::VehicleActionC2S& a) {
    const int32_t dinghy = ctx_.content().items.DINGHY;
    if (player.inventory().held_item_id() == dinghy && std::isfinite(a.yaw) && player.has_reported_position() && within(player, a.x, a.y, a.z, BlockHandler::MAX_REACH)
        && ctx_.level().dinghy({a.x, a.y, a.z}, a.yaw)) {
        player.inventory().debit_one_with_auto_switch(dinghy);
    }
    player.send(player.inventory_sync());  // who was refused gets his boat back
}

void VehicleHandler::board(Player& player, vehicles::Boat* boat) {
    if (boat == nullptr || !boat->alive() || player.is_dead() || !in_reach(player, *boat) || seated_in(player)) return;
    // Saved with him, so that he sits in it again.
    if (boat->board(player.player_id()) >= 0) player.set_boarded_vehicle(living::Ref(boat));
}

void VehicleHandler::dismount(const Player& player) {
    if (const living::Ref boat = seated_in(player)) vehicles::boat_of(*boat).leave(player.player_id());
}

void VehicleHandler::hit(const Player& player, vehicles::Boat* boat) {
    if (boat == nullptr || !boat->alive() || player.is_dead() || !in_reach(player, *boat)) return;
    if (!boat->hit()) return;
    boat->empty();
    const Vec3d at = boat->at();
    ctx_.level().drop({at.x, at.y + 0.5, at.z}, {ctx_.content().items.DINGHY, 1, std::nullopt}, std::nullopt);
    boat->s.alive = 0;
}

vehicles::Boat* VehicleHandler::boat(int32_t network) const { return vehicles::as_boat(ctx_.parts.entities->entity(network)); }

living::Ref VehicleHandler::seated_in(const Player& player) const {
    for (const living::Ref& e : ctx_.entities().all(false)) {
        const vehicles::Boat* const boat = vehicles::as_boat(e.get());
        if (boat != nullptr && boat->alive() && boat->seat_of(player.player_id()) >= 0) return e;
    }
    return {};
}

}  // namespace stonebreak::server
