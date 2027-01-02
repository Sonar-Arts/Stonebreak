// Packets of boats.
#pragma once

#include <cstdint>

namespace stonebreak::net {

// Something a player wants with a vehicle. Only `place` has a position and a number: it takes the boat out of the hand.
struct VehicleActionC2S {
    enum : int8_t { PLACE = 0, BOARD = 1, DISMOUNT = 2, HIT = 3 };
    int8_t action = PLACE;
    int32_t network_id = -1;
    double x = 0, y = 0, z = 0;
    float yaw = 0;
    int32_t seq = 0;
};

// Where the boat is that the player rows, and how hard each oar pulls, in half steps.
struct VehicleMoveC2S {
    int32_t network_id = 0;
    double x = 0, y = 0, z = 0;
    float yaw = 0;
    int8_t oar_left = 0, oar_right = 0;
};

}  // namespace stonebreak::net
