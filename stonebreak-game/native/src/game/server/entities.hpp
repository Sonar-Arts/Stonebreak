// The entities as players have them: which of them each is told of, and what he may do to them. Every entity that is replicated has a number for as
// long as it is in the world, and the order of these numbers is the order in which everything is sent.
#pragma once

#include "game/living/entity.hpp"
#include "game/net/entity.hpp"
#include "game/server/combat.hpp"
#include "game/server/context.hpp"

#include <cstdint>
#include <map>
#include <string>

namespace stonebreak::server {

// A hit as it was rolled, for the number that the attacker sees.
struct Roll {
    bool crit = false;
    bool saved = false;
};

class EntityHandler {
public:
    explicit EntityHandler(Context& ctx);
    EntityHandler(const EntityHandler&) = delete;
    EntityHandler& operator=(const EntityHandler&) = delete;

    // With those that are in the world already.
    void on_session_start();
    void on_session_end();

    // An entity joined the world, and left it.
    void on_entity_spawned(living::Entity& e);
    void on_entity_despawned(living::Entity& e);

    // A player's client starts empty; it lost track and asks for everything again; he is gone.
    void on_peer_joined(Player& player);
    void on_peer_resync(Player& player);
    void on_peer_left(const Player& player);

    void tick();

    living::Entity* entity(int32_t network) const;  // null: none

    void handle_entity_damage(Player& player, const net::EntityDamageC2S& claim);
    void handle_entity_status_effect(Player& player, const net::EntityStatusEffectC2S& claim);
    // Only right after a hit of his on the same one.
    void handle_entity_knockback(Player& player, const net::EntityKnockbackC2S& push);
    void handle_entity_shear(Player& player, const net::EntityShearC2S& shear);
    void handle_projectile_spawn(Player& player, const net::ProjectileSpawnC2S& shot);

    // What a hit of the player's did: his number, the experience of a kill, and the creature learns who it was.
    void send_kill_credit(Player& player, living::Entity& victim, float dealt, bool killed, int32_t source, HitKind kind, const Roll& roll);
    // The same for what his shots and lasting effects did, when he is still here.
    void send_kill_credit_to(int32_t player, living::Entity& victim, float dealt, bool killed, int32_t source, const Roll& roll);

    // How one really looks: undoes what the client expected.
    void echo_variant(const Player& player, int32_t network);

private:
    class Outbound;

    void clear_tracking();
    void track(living::Entity& e);
    void update_viewers();
    void update_viewer(const Player& player);
    int32_t flush();  // how many players it reached

    void hit_light_orb(Player& player, living::Entity& orb, const net::EntityDamageC2S& claim);
    int32_t count_owned(int32_t player, int32_t type) const;

    Context& ctx_;
    int32_t next_network_ = 1;
    std::map<int32_t, living::Ref> by_network_;
    mason::host::ReplicationServer replication_;
};

}  // namespace stonebreak::server
