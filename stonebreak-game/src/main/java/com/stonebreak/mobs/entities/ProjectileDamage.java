package com.stonebreak.mobs.entities;

import com.stonebreak.abi.ItemsAbi.sbg_hit;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.ThingsAbi;
import com.stonebreak.core.Game;
import com.stonebreak.items.weapon.DamageRoll;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * The damage of spells that have no entity of their own or are still told here what they do. It is done as a shot's is ({@code sbg_thing_deal}): the
 * player who cast it gets the credit, through the server if there is one.
 */
public final class ProjectileDamage {

    private ProjectileDamage() {}

    /**
     * Deal {@code roll} to {@code target} in {@code world} from a spell with no entity of its own (the Ember
     * cantrip's flame sweep), crediting player {@code ownerPlayerId} (-1 = nobody). Returns the health it cost.
     */
    public static float deal(com.stonebreak.world.World world, int ownerPlayerId, LivingEntity target, DamageRoll roll,
                            LivingEntity.DamageSource source) {
        return deal(world, ownerPlayerId, target, roll, source, LivingEntity.NO_WEAPON);
    }

    /**
     * As {@link #deal(com.stonebreak.world.World, int, LivingEntity, DamageRoll, LivingEntity.DamageSource)}, with the
     * invulnerability window of {@code hitKey} (e.g. {@link LivingEntity#CHAIN_JUMP}) rather than a direct hit's.
     *
     * @return the health it cost; 0 when the target was still invulnerable
     */
    public static float deal(com.stonebreak.world.World world, int ownerPlayerId, LivingEntity target, DamageRoll roll,
                            LivingEntity.DamageSource source, int hitKey) {
        try (Scratch s = Scratch.open()) {
            MemorySegment hit = s.bytes(sbg_hit.BYTES), cost = s.bytes(4);
            sbg_hit.set_amount(hit, roll.amount());
            sbg_hit.set_crit(hit, roll.crit() ? 1 : 0);
            EntityHost.check(ThingsAbi.sbg_thing_deal(ThingHost.FUNCTIONS, ownerPlayerId, target.handle(), hit, roll.saved() ? 1 : 0, source.ordinal(), hitKey,
                Game.getWorld() == world ? 1 : 0, cost));
            return cost.get(ValueLayout.JAVA_FLOAT, 0);
        }
    }
}
