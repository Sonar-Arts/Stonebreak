#include "game/server/context.hpp"

#include "game/error.hpp"
#include "game/server/builds.hpp"
#include "game/server/player.hpp"

namespace stonebreak::server {

Context::Context(sbg_content& content, mason::host::NetworkServer& connections, const Rules& host)
    : handle(content), net(connections), rules(host), builds(std::make_unique<const Builds>(host.h)) {}

Context::~Context() = default;

Level& Context::level() const {
    if (level_ == nullptr) throw Error("the server has no world yet");
    return *level_;
}

PlayerRef Context::player(int32_t number) const {
    const auto it = players_.find(number);
    return it == players_.end() ? nullptr : it->second;
}

void Context::add(const PlayerRef& player) {
    players_[player->player_id()] = player;
    seen++;
}

void Context::remove(const Player& player) {
    const auto it = players_.find(player.player_id());
    if (it != players_.end() && it->second.get() == &player) players_.erase(it);
    seen++;
}

void Context::broadcast_except(const Player& player, const Packet& packet, bool droppable) const {
    net.connections().broadcast_except(player.connection().get(), packet, droppable);
}

}  // namespace stonebreak::server
