// How players look. The server keeps each player's look, saves it with him and is the only one to change it: a client asks, what he asks for is held to the
// catalogue (appearance/cosmetics.json), and everybody hears of it. An offer, the look a client prefers, counts only for who never had one.
#pragma once

#include "game/character/looks.hpp"
#include "game/net/player.hpp"
#include "game/server/context.hpp"

#include <cstdint>
#include <memory>
#include <optional>
#include <string>
#include <string_view>
#include <vector>

namespace stonebreak::server {

class AppearanceHandler {
public:
    explicit AppearanceHandler(Context& ctx);  // reads the catalogue; throws Error when there is none
    AppearanceHandler(const AppearanceHandler&) = delete;
    AppearanceHandler& operator=(const AppearanceHandler&) = delete;

    void on_peer_joined(Player& joined);  // he hears his own
    void handle(Player& player, const net::PlayerAppearanceC2S& request, int64_t now);

    const character::Look& defaults() const { return defaults_; }
    std::optional<character::Look> checked(std::string_view record) const;                     // nothing: the catalogue refuses it
    character::Look from_creation(std::string_view creation, const std::string& name) const;   // the usual one when there is none, or a bad one
    std::optional<character::Look> from_save(const std::optional<std::string>& look) const;

    // As the engine's record of a player's look: what is sent, and what is saved.
    static std::vector<uint8_t> binary(const character::Look& look);
    static std::string json(const character::Look& look);

private:
    static net::PlayerAppearanceS2C packet(const Player& player);

    Context& ctx_;
    const std::unique_ptr<const character::Cosmetics> catalogue_;
    const character::Look defaults_;
};

}  // namespace stonebreak::server
