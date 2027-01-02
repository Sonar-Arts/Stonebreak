// What every part of the server works with: the level, the players, the connections, the rules, and the other parts.
#pragma once

#include "game/net/protocol.hpp"
#include "game/server/level.hpp"
#include "game/server/rules.hpp"
#include "stonebreak/options.h"

#include "mason/host/net.hpp"

#include <cstdint>
#include <functional>
#include <map>
#include <memory>
#include <string>

namespace stonebreak::server {

using mason::host::Packet;

class Builds;
class Player;
using PlayerRef = std::shared_ptr<Player>;

// The parts, one for each Java handler of the same purpose.
class AppearanceHandler;
class BlockHandler;
class ChatHandler;
class CommandHandler;
class ContainerActions;
class CraftingHandler;
class CubeHandler;
class EntityHandler;
class FishingHandler;
class HealthHandler;
class Login;
class PlayerHandler;
class Sleep;
class VehicleHandler;

struct Parts {
    AppearanceHandler* appearance = nullptr;
    BlockHandler* blocks = nullptr;
    ChatHandler* chat = nullptr;
    CommandHandler* commands = nullptr;
    ContainerActions* containers = nullptr;
    CraftingHandler* crafting = nullptr;
    CubeHandler* cubes = nullptr;
    EntityHandler* entities = nullptr;
    FishingHandler* fishing = nullptr;
    HealthHandler* health = nullptr;
    Login* login = nullptr;
    PlayerHandler* players = nullptr;
    Sleep* sleep = nullptr;
    VehicleHandler* vehicles = nullptr;
};

class Context {
public:
    Context(sbg_content& content, mason::host::NetworkServer& net, const Rules& rules);
    ~Context();

    sbg_content& handle;
    const Content& content() const { return handle.content; }
    mason::host::NetworkServer& net;
    const Rules& rules;
    const std::unique_ptr<const Builds> builds;  // the tables of the rules, or none (builds.hpp)
    Parts parts;
    int32_t max_view = SBG_MAX_RENDER_DISTANCE;  // as far as anybody may see, x 16 blocks
    int64_t seen = 0;  // moves on whenever something that creatures know of a player is another one (sbg_roster_host::changes)

    Level& level() const;  // throws before it is there
    bool has_level() const { return level_ != nullptr; }
    void set_level(Level* level) { level_ = level; }
    World& world() const { return level().world(); }
    living::Entities& entities() const { return level().entities(); }
    bool cheats() const { return level().record().cheats; }
    std::function<int64_t()> clock;  // instead of the level's, for tests without one
    int64_t now() const { return clock ? clock() : level().nanos(); }  // the clock of play, nanoseconds

    // Those in the world, by number: the order decides dice and who is served first.
    const std::map<int32_t, PlayerRef>& players() const { return players_; }
    PlayerRef player(int32_t number) const;  // null: nobody
    void add(const PlayerRef& player);
    void remove(const Player& player);  // only himself, not another session with his number

    // To everybody in the world.
    void broadcast(const Packet& packet, bool droppable = false) const { net.connections().broadcast(packet, droppable); }
    void broadcast_except(const Player& player, const Packet& packet, bool droppable = false) const;

private:
    Level* level_ = nullptr;
    std::map<int32_t, PlayerRef> players_;
};

}  // namespace stonebreak::server
