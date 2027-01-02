#include "game/net/chat.hpp"

#include "game/net/limits.hpp"
#include "game/net/protocol.hpp"
#include "game/net/wire.hpp"

namespace stonebreak::net {

namespace {

}  // namespace

void add_chat_packets(PacketRegistry& r) {
    using enum PacketDirection;
    add<ChatMessageC2S>(r, serverbound, 4, "ChatMessageC2S", [](auto& w, auto& p) { w.text(p.text, MAX_CHAT); });
    add<ChatMessageS2C>(r, clientbound, 9, "ChatMessageS2C", [](auto& w, auto& p) {
        w.fixed(p.sender_id);
        w.text(p.sender_name, MAX_NAME);
        w.text(p.text, MAX_CHAT);
    });
}

}  // namespace stonebreak::net
