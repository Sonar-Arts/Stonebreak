#include "game/server/name_claims.hpp"

#include "game/server/player.hpp"

#include <algorithm>
#include <array>
#include <cstdint>
#include <random>

namespace stonebreak::server::claims {

std::optional<std::string> takeover_refusal(const Player& existing, const Player& newcomer) {
    if (newcomer.is_local()) return std::nullopt;
    if (existing.is_local()) return std::string(HOST_NAME);
    if (existing.username() != newcomer.username()) return "That name is unavailable on this server (id collision with '" + existing.username() + "').";
    if (!existing.connected()) return std::nullopt;  // its end is only not handled yet
    return secret_matches(newcomer.presented_secret, existing.client_secret) ? std::nullopt : std::optional<std::string>(ALREADY_ONLINE);
}

std::string secret_for(std::string_view presented, const std::optional<std::string>& stored) {
    return secret_matches(presented, stored) ? *stored : issue_secret();
}

bool secret_matches(std::string_view presented, const std::optional<std::string>& stored) {
    if (!stored || presented.empty() || stored->empty() || presented.size() != stored->size()) return false;
    unsigned differs = 0;
    for (size_t i = 0; i < presented.size(); i++) differs |= static_cast<unsigned>(static_cast<unsigned char>(presented[i]) ^ static_cast<unsigned char>((*stored)[i]));
    return differs == 0;
}

std::string issue_secret() {
    constexpr std::string_view kLetters = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
    std::random_device random;  // the system's, each time
    std::string out;
    for (int i = 0; i < 24; i++) out += kLetters[random() & 63u];
    return out;
}

}  // namespace stonebreak::server::claims
