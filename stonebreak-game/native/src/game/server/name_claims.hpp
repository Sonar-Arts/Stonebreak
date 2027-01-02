// Who may have a name. A player's number comes from his name, so a newcomer with the name of somebody who is there would take his place:
//
// - The host is never replaced and always gets his name; whoever had it goes.
// - Anybody else takes over only from a connection that is dead, or with the secret the server gave that session. So two who both kept the usual name do
//   not throw each other out, and a player whose line broke gets his own half-dead session back.
// - Different names with the same number: the second is refused.
//
// The secret is no password: who comes with a name that is not there is let in without one, and gets a new one.
#pragma once

#include <optional>
#include <string>
#include <string_view>

namespace stonebreak::server {

class Player;

namespace claims {

inline constexpr std::string_view HOST_NAME = "That name is in use by the host.";
inline constexpr std::string_view ALREADY_ONLINE = "A player with that name is already online.";

// Why the newcomer may not replace who has his number; nothing when he may.
std::optional<std::string> takeover_refusal(const Player& existing, const Player& newcomer);

// The stored one when that is what he came with, else a new one.
std::string secret_for(std::string_view presented, const std::optional<std::string>& stored);
bool secret_matches(std::string_view presented, const std::optional<std::string>& stored);  // in the same time wherever they differ
std::string issue_secret();  // 18 random bytes as 24 letters

}  // namespace claims

}  // namespace stonebreak::server
