package com.stonebreak.network.server.handlers;

import com.openmason.engine.net.protocol.Packet;
import com.stonebreak.mobs.entities.status.StatusEffectBits;
import com.stonebreak.mobs.entities.status.StatusEffectType;
import com.stonebreak.network.packet.entity.DecoyCastC2S;
import com.stonebreak.network.packet.entity.EntityDamageC2S;
import com.stonebreak.network.packet.entity.EntityKnockbackC2S;
import com.stonebreak.network.packet.entity.EntityShearC2S;
import com.stonebreak.network.packet.entity.EntityStatusEffectC2S;
import com.stonebreak.network.packet.entity.ProjectileSpawnC2S;
import com.stonebreak.network.packet.entity.RuneCastC2S;
import com.stonebreak.network.packet.player.ConsumeHeldC2S;
import com.stonebreak.network.packet.player.ContainerActionC2S;
import com.stonebreak.network.packet.player.ContainerViewC2S;
import com.stonebreak.network.packet.player.CraftC2S;
import com.stonebreak.network.packet.player.DropItemC2S;
import com.stonebreak.network.packet.player.FishingRodC2S;
import com.stonebreak.network.packet.player.HotbarSelectC2S;
import com.stonebreak.network.packet.player.PlayerDamageC2S;
import com.stonebreak.network.packet.vehicle.VehicleActionC2S;
import com.stonebreak.network.packet.vehicle.VehicleMoveC2S;
import com.stonebreak.network.packet.world.BlockBreakStartC2S;
import com.stonebreak.network.packet.world.BlockChangeC2S;
import com.stonebreak.network.packet.world.BlockToggleC2S;
import com.stonebreak.network.packet.world.SnowLayerC2S;
import com.stonebreak.network.server.ServerPlayer;
import com.stonebreak.network.server.ServerWorldContext;
import com.stonebreak.player.combat.magic.runes.SpellGrammar;
import com.stonebreak.player.combat.magic.runes.SpellPattern;

/**
 * What a {@linkplain ServerPlayer#isConstrained() constrained} player may not do, refused in one place
 * before any handler sees it: swinging, shooting, casting anything but an area spell, touching blocks,
 * items, containers or vehicles. The client refuses the same first
 * ({@code player.combat.ConstrainedGuard}); what still arrives was sent before it knew, or by one that
 * does not ask, so every refusal undoes what the client may have predicted.
 */
public final class ConstrainedIntents {

    private final ServerBlockHandler blocks;
    private final ServerEntityHandler entities;
    private final ContainerActionProcessor containers;

    public ConstrainedIntents(ServerBlockHandler blocks, ServerEntityHandler entities,
                              ContainerActionProcessor containers) {
        this.blocks = blocks;
        this.entities = entities;
        this.containers = containers;
    }

    /** Whether {@code packet} is refused because {@code sp} is held; the client has been corrected then. */
    public boolean refuse(ServerPlayer sp, Packet packet, ServerWorldContext ctx) {
        if (!sp.isConstrained()) {
            return false;
        }
        switch (packet) {
            // What still goes through.
            case RuneCastC2S cast when isAreaSpell(cast) -> { return false; }
            case EntityStatusEffectC2S effect when comesFromZone(effect) -> { return false; }
            case HotbarSelectC2S select when select.slot() == sp.inventory().selectedHotbarSlot() -> { return false; }
            // Being seized closes the open screen, which puts the carried stack back.
            case ContainerActionC2S a when a.action() == ContainerActionC2S.Action.DEPOSIT_CARRIED -> { return false; }
            case ContainerViewC2S view when !view.open() -> { return false; }

            // Refused, and the prediction undone.
            case BlockChangeC2S c -> blocks.refuseChange(sp, c, ctx);
            case SnowLayerC2S s -> blocks.refuseSnowLayer(sp, s, ctx);
            case ContainerActionC2S a -> containers.refuse(sp, a, ctx);
            case EntityShearC2S s -> entities.echoVariant(sp, s.targetNetworkId());
            case ConsumeHeldC2S ignored -> {
                sp.vitals().markDirty(); // the client healed itself already
                sync(sp);
            }
            // The sync carries the slot the server holds selected, and whatever the intent spent.
            case HotbarSelectC2S ignored -> sync(sp);
            case DropItemC2S ignored -> sync(sp);
            case FishingRodC2S ignored -> sync(sp);
            case BlockToggleC2S ignored -> sync(sp);
            case ProjectileSpawnC2S ignored -> sync(sp);
            case VehicleActionC2S ignored -> sync(sp);

            // Refused; the client predicted nothing.
            case RuneCastC2S ignored -> { }
            case EntityStatusEffectC2S ignored -> { }
            case EntityDamageC2S ignored -> { }
            case EntityKnockbackC2S ignored -> { }
            case PlayerDamageC2S ignored -> { }
            case DecoyCastC2S ignored -> { }
            case BlockBreakStartC2S ignored -> { }
            case ContainerViewC2S ignored -> { }
            case CraftC2S ignored -> { }
            case VehicleMoveC2S ignored -> { }

            // Reports, streaming, settings, chat, giving up: not acts of the hands.
            default -> { return false; }
        }
        return true;
    }

    private static boolean isAreaSpell(RuneCastC2S cast) {
        return SpellPattern.validate(cast.runes()) == null
                && SpellGrammar.isAreaSpell(new SpellPattern(cast.runes()));
    }

    /**
     * An effect of something already lying on the ground (Rampage's burning trail, the Skull Crusher's
     * crater, a Snare), which its owner's client keeps reporting without lifting a finger.
     */
    private static boolean comesFromZone(EntityStatusEffectC2S effect) {
        StatusEffectType type = StatusEffectBits.fromWireId(effect.effectId());
        return type == StatusEffectType.BURNING || type == StatusEffectType.ARMOR_BREAK
                || type == StatusEffectType.ROOT || type == StatusEffectType.EXPOSED;
    }

    private static void sync(ServerPlayer sp) {
        sp.send(sp.inventorySync(), false);
    }
}
