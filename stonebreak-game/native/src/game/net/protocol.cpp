#include "game/net/protocol.hpp"

#include "game/net/entity.hpp"
#include "game/net/player.hpp"
#include "game/net/vehicle.hpp"
#include "game/net/world.hpp"

namespace stonebreak::net {

namespace {

// Numbers that are used up. To the server: 3, 7, 13, 22 and 27; to the client: 10 to 14, 18, 25, 29 and 38.
mason::host::PacketRegistry make() {
    mason::host::PacketRegistry r;
    add_handshake_packets(r);
    add_chat_packets(r);
    add_world_packets(r);
    add_entity_packets(r);
    add_player_packets(r);
    add_vehicle_packets(r);
    return r;
}

template <class... T>
std::optional<int32_t> number_of_any(const mason::host::Packet& packet) {
    std::optional<int32_t> number;
    const auto look = [&](const auto* p) {
        if (p != nullptr) number = p->seq;
    };
    (look(packet.as<T>()), ...);
    return number;
}

}  // namespace

const mason::host::PacketRegistry& registry() {
    static const mason::host::PacketRegistry all = make();
    return all;
}

std::optional<int32_t> intent_number(const mason::host::Packet& packet) {
    return number_of_any<BlockChangeC2S, BlockToggleC2S, SnowLayerC2S, ProjectileSpawnC2S, VehicleActionC2S, ConsumeHeldC2S, ContainerActionC2S, DropItemC2S, FishingRodC2S>(packet);
}

}  // namespace stonebreak::net
