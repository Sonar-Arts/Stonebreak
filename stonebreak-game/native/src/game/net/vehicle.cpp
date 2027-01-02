#include "game/net/vehicle.hpp"

#include "game/net/protocol.hpp"
#include "game/net/wire.hpp"

namespace stonebreak::net {

namespace {

}  // namespace

void add_vehicle_packets(PacketRegistry& r) {
    using enum PacketDirection;
    add<VehicleActionC2S>(r, serverbound, 39, "VehicleActionC2S", [](auto& w, auto& p) {
        w.fixed(p.action, p.network_id);
        w.position(p.x, p.y, p.z);
        w.fixed(p.yaw);
        w.varint(p.seq);
    });
    add<VehicleMoveC2S>(r, serverbound, 40, "VehicleMoveC2S", [](auto& w, auto& p) {
        w.fixed(p.network_id);
        w.position(p.x, p.y, p.z);
        w.fixed(p.yaw, p.oar_left, p.oar_right);
    });
}

}  // namespace stonebreak::net
