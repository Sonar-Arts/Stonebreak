// Lines of chat: to everybody, or to the commands.
#pragma once

#include "game/net/chat.hpp"
#include "game/server/context.hpp"

#include <string>
#include <string_view>

namespace stonebreak::server {

class ChatHandler {
public:
    static constexpr std::string_view TOO_FAST = "You are sending messages too fast.";

    explicit ChatHandler(Context& ctx) : ctx_(ctx) {}
    ChatHandler(const ChatHandler&) = delete;
    ChatHandler& operator=(const ChatHandler&) = delete;

    // The one who wrote it gets it back like the others, which is how he sees it himself.
    void handle_chat(Player& player, const net::ChatMessageC2S& line);

    static std::string sanitize(std::string_view text);  // without control characters, blanks around it, and more than 256 units

private:
    Context& ctx_;
};

}  // namespace stonebreak::server
