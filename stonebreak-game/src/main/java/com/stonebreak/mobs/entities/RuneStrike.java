package com.stonebreak.mobs.entities;

import static com.stonebreak.player.PlayerConstants.RUNE_PUSH_LIFT;

import com.stonebreak.mobs.entities.runes.ElementEffects;
import com.stonebreak.player.combat.magic.runes.RuneType;
import org.joml.Vector3dc;
import org.joml.Vector3f;

import java.util.List;

/**
 * How a runic spell hurts: arcane damage credited to the caster, then each element's effect (its
 * damage over time credited to the caster too). Fused elements share the hit: each effect scales
 * from its part of the damage.
 * Shared by the bolt, the zone and the channelled cones ({@link RuneConeSweep}: flame, spray) so all hit the same way.
 */
final class RuneStrike {

    private RuneStrike() {
    }

    /**
     * Strikes one creature, if it may be struck.
     *
     * @param from where the hit comes from: pushes go away from it
     */
    static void hit(Entity source, LivingEntity target, List<RuneType> elements, float damage, Vector3dc from) {
        hit(source.getWorld(), source.getOwnerPlayerId(), target, elements, damage, from);
    }

    /** Strikes one creature for player {@code ownerPlayerId} (-1 = nobody) with no spell entity (a flame sweep). */
    static void hit(com.stonebreak.world.World world, int ownerPlayerId, LivingEntity target, List<RuneType> elements,
                    float damage, Vector3dc from) {
        if (!strikes(target) || damage <= 0f) return;
        ProjectileDamage.deal(world, ownerPlayerId, target, damage, LivingEntity.DamageSource.ARCANE);
        for (RuneType element : elements) {
            ElementEffects.of(element).apply(target, damage / elements.size(), ownerPlayerId, from);
        }
    }

    /** Strikes every creature within {@code radius} of {@code center}, throwing it back by {@code knockback}. */
    static void area(Entity source, EntityManager em, Vector3dc center, float radius,
                     List<RuneType> elements, float damage, float knockback) {
        if (em == null) return;
        for (LivingEntity le : em.getLivingEntities()) {
            if (le.getPosition().distance(center) > radius || !strikes(le)) continue;
            hit(source, le, elements, damage, center);
            if (knockback > 0f) {
                le.applyKnockback(new Vector3f((float) (le.getPosition().x - center.x()), 0f,
                        (float) (le.getPosition().z - center.z())), knockback, knockback * RUNE_PUSH_LIFT);
            }
        }
    }

    /** Whether a spell may strike {@code target}. */
    static boolean strikes(LivingEntity target) {
        return target != null && target.isAlive() && target.isPlayerAttackable();
    }
}
