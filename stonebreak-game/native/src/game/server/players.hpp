// What players report and ask for that has to do with themselves: where they are, what they hold, eat and throw away, and what they pick up.
//
// Where somebody says he is is believed as far as he can have got there; else he is put back. What he holds is always what the server has in the slot he
// selected.
#pragma once

#include "game/net/player.hpp"
#include "game/server/context.hpp"
#include "game/vec.hpp"

#include <cstdint>
#include <map>
#include <optional>
#include <string>

namespace stonebreak::server {

class PlayerHandler {
public:
    static constexpr int32_t MAX_DROP_COUNT = 64;              // in one DropItemC2S
    static constexpr float TOSS_PICKUP_DELAY_SECONDS = 1.5f;   // long enough to walk away from it
    static constexpr float PICKUP_RANGE = 1.5f;
    static constexpr double MAX_FLIGHT_ABOVE_TOP = 8192.0;     // that somebody may be over the world
    static constexpr double FARTHEST = 2147483648.0 - 4096;    // from the middle: packets about blocks have 32 bits, and what he sees has to fit as well

    explicit PlayerHandler(Context& ctx) : ctx_(ctx) {}
    PlayerHandler(const PlayerHandler&) = delete;
    PlayerHandler& operator=(const PlayerHandler&) = delete;

    // ---- Where he is. `received_ns`: when the report came; reports that waited for a slow tick together are not a sprint. Whether it was believed.
    bool handle_player_state(Player& sp, const net::PlayerStateC2S& report, int64_t received_ns);
    bool movement_allowed(Player& sp, double x, double y, double z, int64_t now) const;
    static bool is_valid_position(double x, double y, double z);

    // ---- What he throws away: it is taken from what the server has of him, or nothing is thrown.
    void handle_drop_item(Player& sp, const net::DropItemC2S& drop);
    // He died: all he has lies there. In a world that is not there yet he keeps it.
    void scatter_inventory(Player& sp);
    // In front of him, for everybody. Whoever calls this has taken it from him.
    void spawn_toss_drop(Player& sp, int32_t item, int32_t count, const std::optional<std::string>& state);
    // What is on his cursor goes into his slots, and the rest to the ground. False: there was nothing.
    bool deposit_carried_to_inventory_or_world(Player& sp);

    // ---- What he holds
    void handle_hotbar_select(Player& sp, const net::HotbarSelectC2S& select);
    // Once a tick, each that holds something else than the others know.
    void broadcast_held_item_changes();
    void handle_consume_held(Player& sp, const net::ConsumeHeldC2S& bite);
    void handle_container_action(Player& sp, const net::ContainerActionC2S& a);

    // ---- Who came in hears what the others hold; who asks anew hears who they are as well.
    void on_peer_joined(Player& joined);
    void on_peer_resync(Player& sp);

    // ---- What he picks up
    using Players = std::map<int32_t, PlayerRef>;
    // The nearest who is alive and has room for one of it; null: nobody.
    static Player* nearest_eligible_pickup_candidate(const Players& players, const Vec3d& at, float range, int32_t item, const std::optional<std::string>& state);
    int32_t try_pickup(const Vec3d& at, float range, const net::NetItemStack& stack);  // how many were taken
    int32_t take(living::Entity& drop, int32_t count);                                 // LevelListener::take
    // What fits is his, and the rest lies before him. Nothing for nobody.
    void give_to_player(Player* sp, const net::NetItemStack& stack);

private:
    bool can_drop(const Player& sp) const;

    Context& ctx_;
};

}  // namespace stonebreak::server
