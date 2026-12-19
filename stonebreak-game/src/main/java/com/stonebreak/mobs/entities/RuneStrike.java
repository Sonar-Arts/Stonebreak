package com.stonebreak.mobs.entities;

import static com.stonebreak.player.PlayerConstants.RUNE_PUSH_LIFT;

import com.stonebreak.mobs.entities.runes.ElementEffects;
import com.stonebreak.mobs.entities.runes.RuneHit;
import com.stonebreak.mobs.entities.status.StatusEffectType;
import com.stonebreak.player.combat.magic.runes.RuneType;
import com.stonebreak.world.World;
import org.joml.Vector3dc;
import org.joml.Vector3f;

import java.util.List;

/**
 * How a runic spell hurts: arcane damage credited to the caster, then each element's effect (its
 * damage over time credited to the caster too). Fused elements share the hit: each effect scales
 * from its part of the damage.
 * Shared by the bolt, the zone and the channelled cones ({@link RuneConeSweep}: flame, spray) so all hit the same way.
 *
 * <p>A player or ally a spell may not strike it passes by, except that Fire burns the rot off them ({@link #cleanse}).
 */
public final class RuneStrike {

    /** What a hit deals to a creature this many blocks from where it goes off. */
    @FunctionalInterface
    interface HitDamage {
        float at(double distance);
    }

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
    static void hit(World world, int ownerPlayerId, LivingEntity target, List<RuneType> elements,
                    float damage, Vector3dc from) {
        if (!strikes(target) || damage <= 0f) return;
        ProjectileDamage.deal(world, ownerPlayerId, target, damage, LivingEntity.DamageSource.ARCANE);
        RuneHit hit = new RuneHit(world, ownerPlayerId, from);
        for (RuneType element : elements) {
            ElementEffects.of(element).apply(target, damage / elements.size(), hit);
        }
    }

    /**
     * Strikes every creature within {@code radius} of {@code center}, throwing it back by {@code knockback} - or, with
     * Kinetic, pulling it in by as much. Those it may not strike are {@link #cleanse cleansed}.
     */
    static void area(Entity source, EntityManager em, Vector3dc center, float radius,
                     List<RuneType> elements, HitDamage damage, float knockback) {
        if (em == null) return;
        double outward = elements.contains(RuneType.KINETIC) ? -1.0 : 1.0;
        for (LivingEntity le : em.getLivingEntities()) {
            double distance = le.getPosition().distance(center);
            if (distance > radius) continue;
            if (!strikes(le)) {
                cleanse(le, elements);
                continue;
            }
            hit(source, le, elements, damage.at(distance), center);
            if (knockback > 0f) {
                le.applyKnockback(new Vector3f((float) (outward * (le.getPosition().x - center.x())), 0f,
                        (float) (outward * (le.getPosition().z - center.z()))), knockback, knockback * RUNE_PUSH_LIFT);
            }
        }
    }

    /** A spell touching someone it may not strike: its Fire burns their rot away, and nothing else happens. */
    static void cleanse(LivingEntity touched, List<RuneType> elements) {
        if (touched.isAlive() && elements.contains(RuneType.FIRE)) touched.removeStatusEffect(StatusEffectType.BLIGHTED);
    }

    /** Whether a spell may strike {@code target}. */
    public static boolean strikes(LivingEntity target) {
        return target != null && target.isAlive() && target.isPlayerAttackable();
    }
}
