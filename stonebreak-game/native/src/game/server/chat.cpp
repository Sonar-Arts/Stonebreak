#include "game/server/chat.hpp"

#include "game/java.hpp"
#include "game/net/limits.hpp"
#include "game/server/commands.hpp"
#include "game/server/player.hpp"

#include "mason/host/utf8.hpp"

#include <algorithm>

namespace stonebreak::server {

std::string ChatHandler::sanitize(std::string_view text) {
    std::string clean(text);
    std::erase_if(clean, [](char c) { return (c >= 0 && c < ' ') || c == 0x7F; });
    return mason::host::first_units(std::string(java::trim(clean)), net::MAX_CHAT);
}

void ChatHandler::handle_chat(Player& player, const net::ChatMessageC2S& line) {
    const std::string text = sanitize(line.text);
    if (text.empty()) return;
    if (!player.allow_chat(ctx_.now())) {
        player.tell(TOO_FAST);
        return;
    }
    if (ctx_.parts.commands->handle_command(player, text)) return;
    ctx_.broadcast(Packet::of(net::ChatMessageS2C{player.player_id(), player.username(), text}));
}

}  // namespace stonebreak::server
