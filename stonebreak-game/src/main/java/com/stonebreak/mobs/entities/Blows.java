package com.stonebreak.mobs.entities;

import com.stonebreak.abi.LivingAbi;
import com.stonebreak.abi.LivingAbi.sbg_blow;
import com.stonebreak.abi.Scratch;
import com.stonebreak.audio.EntitySounds;
import com.stonebreak.core.Game;
import com.stonebreak.items.weapon.DamageRoll;
import com.stonebreak.items.weapon.DamageType;
import com.stonebreak.mobs.entities.LivingEntity.DamageSource;
import com.stonebreak.network.MultiplayerSession;
import com.stonebreak.player.Player;
import com.stonebreak.ui.worldHud.DamageNumbers;
import org.joml.Vector3dc;

import java.lang.foreign.MemorySegment;

/** The blows a creature takes ({@code sbg_living_hit}): what they come to is libstonebreak's, who sees, hears and is credited is here. */
final class Blows {

    private static final DamageSource[] SOURCES = DamageSource.values();
    private static final DamageType[] TYPES = DamageType.values();
    private static final HitKind[] KINDS = HitKind.values();

    private Blows() {
    }

    /** Whether it counted: done to a creature here, or sent to the server for a shadow. */
    static boolean hit(LivingEntity victim, DamageRoll roll, DamageSource source, DamageType type, int weapon, Vector3dc attacker,
                       boolean localCredit, HitKind kind) {
        try (Scratch s = Scratch.open()) {
            MemorySegment blow = s.bytes(sbg_blow.BYTES);
            sbg_blow.set_amount(blow, roll.amount());
            sbg_blow.set_crit(blow, roll.crit() ? 1 : 0);
            sbg_blow.set_saved(blow, roll.saved() ? 1 : 0);
            sbg_blow.set_source(blow, source.ordinal());
            sbg_blow.set_damage_type(blow, type.ordinal());
            sbg_blow.set_weapon(blow, weapon);
            sbg_blow.set_kind(blow, kind.ordinal());
            sbg_blow.set_from_known(blow, attacker != null ? 1 : 0);
            sbg_blow.set_from_x(blow, attacker != null ? attacker.x() : 0);
            sbg_blow.set_from_y(blow, attacker != null ? attacker.y() : 0);
            sbg_blow.set_from_z(blow, attacker != null ? attacker.z() : 0);
            sbg_blow.set_local_credit(blow, localCredit ? 1 : 0);
            return victim.called(LivingAbi.sbg_living_hit(victim.handle(), blow)) != 0;
        }
    }

    private static DamageRoll roll(MemorySegment blow) {
        return new DamageRoll(sbg_blow.get_amount(blow), sbg_blow.get_crit(blow) != 0, sbg_blow.get_saved(blow) != 0);
    }

    /**
     * A shadow is hit: the server has to do it. Nothing is shown yet, because it may refuse; the number comes with its answer and the voice with the
     * hit itself. Whether it was sent.
     */
    static boolean send(LivingEntity victim, MemorySegment blow) {
        DamageSource source = SOURCES[sbg_blow.get_source(blow)];
        DamageType type = TYPES[sbg_blow.get_damage_type(blow)];
        HitKind kind = KINDS[sbg_blow.get_kind(blow)];
        boolean some = sbg_blow.get_amount(blow) > 0f;
        if (victim instanceof RemotePlayer player && player.isPlayerAttackable() && some) {
            MultiplayerSession.onLocalPlayerDamage(player.getPlayerId(), roll(blow), source, type, kind); // players have no number on the wire
            return true;
        }
        if (victim.getNetworkId() < 0 || !some) return false;
        MultiplayerSession.onLocalEntityDamage(victim, roll(blow), source, type, kind);
        return true;
    }

    /** It was hurt, maybe to death: its number, its voice and the credit for it. */
    static void struck(LivingEntity victim, MemorySegment blow) {
        float dealt = sbg_blow.get_dealt(blow);
        boolean alive = victim.isAlive();
        // Numbers are for the world that is drawn. From a server's they come with its answer.
        if (Game.getWorld() == victim.getWorld()) {
            DamageNumbers.getInstance().spawn(victim.getX(), victim.getY() + victim.getHeight() * 0.9f, victim.getZ(), dealt,
                sbg_blow.get_crit(blow) != 0, sbg_blow.get_saved(blow) != 0);
        }
        EntitySounds.emit(victim, alive ? EntitySounds.EVENT_HURT : EntitySounds.EVENT_DEATH); // everybody near hears it
        DamageSource source = SOURCES[sbg_blow.get_source(blow)];
        Player player = (source == DamageSource.PLAYER || source == DamageSource.ARCANE) && sbg_blow.get_local_credit(blow) != 0 ? Game.getPlayer() : null;
        if (player == null) return;
        player.getStats().addDamageDealt(dealt);
        if (alive) return;
        player.getStats().incrementEntitiesKilled();
        player.getStats().incrementKillsForType(victim.getType());
        int xp = victim.getXpReward();
        if (xp > 0) player.getCharacterStats().addXp(xp);
    }

    /** It knows who did it, and others have heard of it. */
    static void hurt(LivingEntity victim, MemorySegment blow) {
        victim.onDamage(sbg_blow.get_dealt(blow), SOURCES[sbg_blow.get_source(blow)]);
    }
}
