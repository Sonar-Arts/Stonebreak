// Every packet of the game by its number. The structs are in handshake.hpp, chat.hpp, world.hpp, entity.hpp, player.hpp and vehicle.hpp; the
// numbers are beside their layouts. Java's StonebreakProtocol has the same ones.
#pragma once

#include "mason/host/packets.hpp"

#include <cstdint>
#include <optional>

namespace stonebreak::net {

// Made once, for any thread.
const mason::host::PacketRegistry& registry();

// The number of something a client may already have done in its own copy of the inventory (SlotIntents); nothing for other packets. 0: it did
// nothing of the kind, this time.
std::optional<int32_t> intent_number(const mason::host::Packet& packet);

// Parts of the registry.
void add_handshake_packets(mason::host::PacketRegistry& registry);
void add_chat_packets(mason::host::PacketRegistry& registry);
void add_world_packets(mason::host::PacketRegistry& registry);
void add_entity_packets(mason::host::PacketRegistry& registry);
void add_player_packets(mason::host::PacketRegistry& registry);
void add_vehicle_packets(mason::host::PacketRegistry& registry);

}  // namespace stonebreak::net
