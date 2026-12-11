package com.stonebreak.mobs.entities;

import com.stonebreak.mobs.entities.runes.ElementEffects;
import com.stonebreak.player.combat.magic.runes.RuneType;
import org.joml.Vector3dc;

import java.util.Set;

/**
 * How a runic spell hurts: arcane damage credited to the caster, then the element's effect (its
 * damage over time credited to the caster too).
 * Shared by the bolt, the zone and the channelled cones ({@link RuneConeSweep}: flame, spray) so all hit the same way.
 */
final class RuneStrike {

    private RuneStrike() {
    }

    /** Strikes one creature, if it may be struck. */
    static void hit(Entity source, LivingEntity target, RuneType element, float damage) {
        hit(source.getWorld(), source.getOwnerPlayerId(), target, element, damage);
    }

    /** Strikes one creature for player {@code ownerPlayerId} (-1 = nobody) with no spell entity (a flame sweep). */
    static void hit(com.stonebreak.world.World world, int ownerPlayerId, LivingEntity target, RuneType element,
                    float damage) {
        if (target == null || !target.isAlive() || !target.isPlayerAttackable() || damage <= 0f) return;
        ProjectileDamage.deal(world, ownerPlayerId, target, damage, LivingEntity.DamageSource.ARCANE);
        ElementEffects.of(element).apply(target, damage, ownerPlayerId);
    }

    /** Strikes every creature within {@code radius} of {@code center}, except those in {@code skip}. */
    static void area(Entity source, EntityManager em, Vector3dc center, float radius,
                     RuneType element, float damage, Set<LivingEntity> skip) {
        if (em == null) return;
        for (LivingEntity le : em.getLivingEntities()) {
            if (skip != null && skip.contains(le)) continue;
            if (le.getPosition().distance(center) > radius) continue;
            hit(source, le, element, damage);
        }
    }
}
