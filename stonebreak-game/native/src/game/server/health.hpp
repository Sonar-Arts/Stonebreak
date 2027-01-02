// The health of players, which is the server's: falls, fire, cactus and spikes, blows of creatures and, where the world allows it, of other players;
// death, and life again at the spawn. Clients are told once a tick of whoever's health is another one.
#pragma once

#include "game/net/player.hpp"
#include "game/server/combat.hpp"
#include "game/server/context.hpp"

#include <cstdint>

namespace stonebreak::server {

class HealthHandler {
public:
    explicit HealthHandler(Context& ctx) : ctx_(ctx) {}
    HealthHandler(const HealthHandler&) = delete;
    HealthHandler& operator=(const HealthHandler&) = delete;

    // A report of where he is that was accepted: the fall that ends with it, and whether what carried him off still has him.
    void on_player_state(Player& player, int16_t flags, int64_t now);
    void tick(float seconds, int64_t now);
    // He gives up his life, or wants to live again.
    void handle_life(Player& player, const net::PlayerLifeC2S& life, int64_t now);
    void on_peer_joined(Player& joined);

    void handle_player_damage(Player& attacker, const net::PlayerDamageC2S& hit);
    // A player's shot is in another one: whether it is spent. `shooter` may be gone.
    bool hit_by_player_projectile(Player* shooter, Player& target, float amount, bool crit);
    // What his blow gives back to him.
    void apply_lifesteal(Player& attacker, float dealt);

    // What it took: nothing from the dead, and from who dodges or cannot be hurt. `cause`: net::PlayerHealthS2C. An empty health kills.
    float hurt(Player& player, float amount, int8_t cause, int64_t now);
    // Away from a place, and a little up.
    void knockback(Player& player, const Vec3d& from, float speed);

    void kill(Player& player);
    void respawn(Player& player, int64_t now);
    void flush();

private:
    void credit(Player& attacker, const Player& target, float dealt, int32_t source, HitKind kind, bool crit);
    void voice(const Player& player, bool dies);

    Context& ctx_;
};

}  // namespace stonebreak::server
