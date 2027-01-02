// Sounds and other things that only count near by: who is close enough hears of them. The server names what it was, and each client plays what its
// own files have for it.
#pragma once

#include "game/net/world.hpp"
#include "game/server/context.hpp"

#include <cstdint>
#include <string>
#include <string_view>

namespace stonebreak::server::sounds {

// Further away it would hardly be heard.
inline constexpr float HEARING_RANGE = 48.0f;

// What blocks sound of (sound.json of their files).
inline constexpr std::string_view BREAK = "break";
inline constexpr std::string_view PLACE = "place";
inline constexpr std::string_view HIT = "hit";

bool in_range(const Vec3d& listener, const Vec3d& at);

// A block's, out of the middle of its cell.
net::SoundEventS2C of_block(int32_t block, std::string_view event, const Pos& cell);
// An entity's, by its type.
net::SoundEventS2C of_entity(int32_t type, std::string_view event, const Vec3d& at);

// To everybody in the world who is near and has said where he is, but not to `except`, whose client has played it itself; null: nobody is left out.
void send_near(const Context& ctx, const net::SoundEventS2C& sound, const Player* except);
void send_near(const Context& ctx, const Packet& event, const Vec3d& at, const Player* except);

}  // namespace stonebreak::server::sounds
