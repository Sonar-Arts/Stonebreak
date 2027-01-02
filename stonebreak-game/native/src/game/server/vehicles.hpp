// Boats: put on the water out of the hand, got into and out of, rowed, and broken back into the item. Who sits where and how they row goes to
// clients as the boat's state, its way like any entity's.
#pragma once

#include "game/net/vehicle.hpp"
#include "game/server/context.hpp"
#include "game/vehicles/boat.hpp"

#include <cstdint>

namespace stonebreak::server {

class VehicleHandler {
public:
    explicit VehicleHandler(Context& ctx) : ctx_(ctx) {}
    VehicleHandler(const VehicleHandler&) = delete;
    VehicleHandler& operator=(const VehicleHandler&) = delete;

    void handle_action(Player& player, const net::VehicleActionC2S& action);
    void handle_move(Player& player, const net::VehicleMoveC2S& move);
    // Who is gone or dead gets out.
    void on_peer_left(Player& player);

private:
    void place(Player& player, const net::VehicleActionC2S& action);
    void board(Player& player, vehicles::Boat* boat);
    void dismount(const Player& player);
    void hit(const Player& player, vehicles::Boat* boat);
    vehicles::Boat* boat(int32_t network) const;
    living::Ref seated_in(const Player& player) const;

    Context& ctx_;
};

}  // namespace stonebreak::server
