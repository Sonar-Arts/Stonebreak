// Packets of the chat.
#pragma once

#include <cstdint>
#include <string>

namespace stonebreak::net {

struct ChatMessageC2S {
    std::string text;
};

struct ChatMessageS2C {
    int32_t sender_id = 0;
    std::string sender_name;
    std::string text;
};

}  // namespace stonebreak::net
