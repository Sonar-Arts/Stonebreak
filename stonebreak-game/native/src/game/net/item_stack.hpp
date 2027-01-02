// The one form of an item stack in packets and in what a dropped item says about itself when it appears: number, count and named state.
#pragma once

#include "game/inventory.hpp"

#include "mason/host/packet_buffer.hpp"

#include <cstdint>
#include <optional>
#include <string>
#include <string_view>

namespace stonebreak::net {

inline constexpr int32_t MAX_STACK_STATE = 64;

struct NetItemStack {
    int32_t item = 0;
    int32_t count = 0;
    std::optional<std::string> state;  // none: the item's usual one

    NetItemStack() = default;
    // A state that is blank or too long for a packet is none.
    NetItemStack(int32_t item, int32_t count, std::optional<std::string> state = std::nullopt);

    static NetItemStack of(const ItemStack& stack);                 // nothing for an empty one
    static NetItemStack of(const ItemStack& stack, int32_t count);  // with another count

    bool empty() const { return item <= 0 || count <= 0; }
    ItemStack to_stack(const Content& content) const;  // empty when no block or item has the number

    // "id:count" or "id:count:state", where the state is all of the rest.
    std::string to_metadata() const;
    static NetItemStack from_metadata(std::string_view metadata);  // what cannot be read is the empty stack

    bool operator==(const NetItemStack&) const = default;
};

void write(mason::host::PacketBuffer& out, const NetItemStack& stack);
NetItemStack read_stack(mason::host::PacketBuffer& in);

}  // namespace stonebreak::net
