// What a player who is held against his will (Player::is_constrained) may not do: strike, shoot, cast anything but an area spell, touch blocks, items,
// containers or vehicles. His client refuses the same by itself; what still comes was sent before it knew, or by one that does not ask. So each refusal
// undoes what the client may have done on its side already.
#pragma once

#include "game/server/context.hpp"

namespace stonebreak::server {

class ConstrainedIntents {
public:
    explicit ConstrainedIntents(Context& ctx) : ctx_(ctx) {}

    // Before anybody else gets to see the packet. True: it goes no further, and his client has been set right.
    bool refuse(Player& sp, const Packet& packet) const;

private:
    Context& ctx_;
};

}  // namespace stonebreak::server
