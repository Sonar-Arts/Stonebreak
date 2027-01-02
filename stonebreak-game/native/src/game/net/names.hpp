// What a player may be called, and the number that goes with a name.
#pragma once

#include <cstdint>
#include <string>
#include <string_view>

namespace stonebreak::net {

inline constexpr int32_t MAX_PLAYER_NAME = 24;  // fewer than a packet has room for
inline constexpr std::string_view DEFAULT_PLAYER_NAME = "Player";
inline constexpr std::string_view PLAYER_NAME_RULE = "Names are 1-24 letters, digits, spaces, _ . or -";

// ASCII letters, digits, _ . - and single spaces between words: no name looks like "[SERVER]", and no two differ only in their spaces.
bool valid_player_name(std::string_view name);

// A name made to fit, for who cannot be refused because the world is its own.
std::string fitting_player_name(std::string_view name);

// The same for a name every time, so that saves and lists by number outlast a visit. Above 0: the others are for who has not said its name yet
// and for what only looks like a player. FNV-1a over UTF-16 units.
int32_t stable_player_id(std::string_view name);

}  // namespace stonebreak::net
