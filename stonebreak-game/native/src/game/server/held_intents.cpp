#include "game/server/held_intents.hpp"

#include "game/net/entity.hpp"
#include "game/net/player.hpp"
#include "game/net/vehicle.hpp"
#include "game/net/world.hpp"
#include "game/server/blocks.hpp"
#include "game/server/container_actions.hpp"
#include "game/server/entities.hpp"
#include "game/server/player.hpp"
#include "game/server/player_inventory.hpp"

namespace stonebreak::server {

namespace {

// Something that already lies on the ground does this (a burning trail, a crater, a snare), and his client goes on telling of it while his hands are
// bound.
bool comes_from_zone(const net::EntityStatusEffectC2S& e) {
    return e.effect_id == SBG_EFFECT_BURNING || e.effect_id == SBG_EFFECT_ARMOR_BREAK || e.effect_id == SBG_EFFECT_ROOT || e.effect_id == SBG_EFFECT_EXPOSED;
}

template <class... T>
bool is_one_of(const Packet& packet) {
    return ((packet.as<T>() != nullptr) || ...);
}

}  // namespace

bool ConstrainedIntents::refuse(Player& sp, const Packet& packet) const {
    if (!sp.is_constrained()) return false;
    const auto sync = [&] {
        sp.send(sp.inventory_sync());
        return true;
    };

    // Each may be let through, or has something to undo.
    if (const auto* cast = packet.as<net::RuneCastC2S>()) {
        const sbg_rune_cast told = told_of(*cast);
        return !ctx_.rules.yes(ctx_.rules.h.rune_reaches_all, &told);
    }
    if (const auto* effect = packet.as<net::EntityStatusEffectC2S>()) return !comes_from_zone(*effect);
    if (const auto* select = packet.as<net::HotbarSelectC2S>()) return select->slot != sp.inventory().selected_hotbar_slot() && sync();
    if (const auto* click = packet.as<net::ContainerActionC2S>()) {
        // Being seized closes his screen, which puts back what is on the cursor.
        if (click->action == net::ContainerActionC2S::DEPOSIT_CARRIED) return false;
        ctx_.parts.containers->refuse(sp, *click);
        return true;
    }
    if (const auto* view = packet.as<net::ContainerViewC2S>()) return view->open;
    if (const auto* change = packet.as<net::BlockChangeC2S>()) {
        ctx_.parts.blocks->refuse_change(sp, *change);
        return true;
    }
    if (const auto* snow = packet.as<net::SnowLayerC2S>()) {
        ctx_.parts.blocks->refuse_snow_layer(sp, *snow);
        return true;
    }
    if (const auto* shear = packet.as<net::EntityShearC2S>()) {
        ctx_.parts.entities->echo_variant(sp, shear->target_network_id);
        return true;
    }
    if (packet.as<net::ConsumeHeldC2S>() != nullptr) {
        sp.vitals().mark_dirty();  // he feels better already
        return sync();
    }
    // The sync has the slot that is selected, and whatever this would have used up.
    if (is_one_of<net::DropItemC2S, net::FishingRodC2S, net::BlockToggleC2S, net::ProjectileSpawnC2S, net::VehicleActionC2S>(packet)) return sync();

    // Nothing was done on his side. All the rest are no acts of the hands: reports, land, settings, chat, giving up.
    return is_one_of<net::EntityDamageC2S, net::EntityKnockbackC2S, net::PlayerDamageC2S, net::DecoyCastC2S, net::BlockBreakStartC2S, net::CraftC2S,
                     net::VehicleMoveC2S>(packet);
}

}  // namespace stonebreak::server
