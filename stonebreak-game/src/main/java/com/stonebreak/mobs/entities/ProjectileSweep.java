package com.stonebreak.mobs.entities;

import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;

/**
 * Hit detection for projectiles: which living entity the segment a projectile travelled
 * this step passes through.
 *
 * <p>Tested against each entity's {@linkplain LivingEntity#getHitBox() hitbox} rather than a
 * radius around its position. The position is the feet (or the underside of a cow's body), so a
 * radius test could only ever hit the bottom of a mob — a goblin's chest was unhittable. Sweeping the whole segment also
 * stops fast projectiles skipping past a mob between ticks: a full-draw arrow covers 2.25
 * blocks per 20 Hz server tick, far more than any mob is wide.
 */
public final class ProjectileSweep {

    private ProjectileSweep() {}

    /**
     * The living entity whose hitbox, grown by {@code margin}, the segment
     * {@code from → to} enters first; null when it enters none.
     */
    public static LivingEntity firstHit(EntityManager em, Vector3dc from, Vector3dc to, float margin) {
        return firstHit(em, from, to, margin, le -> true);
    }

    /** As {@link #firstHit(EntityManager, Vector3dc, Vector3dc, float)}, among entities {@code hittable} accepts. */
    public static LivingEntity firstHit(EntityManager em, Vector3dc from, Vector3dc to, float margin,
                                        Predicate<LivingEntity> hittable) {
        Vector3d dir = new Vector3d(to).sub(from);
        LivingEntity closest = null;
        float closestT = Float.MAX_VALUE;
        for (LivingEntity le : em.getLivingEntities()) {
            if (!hittable.test(le)) {
                continue;
            }
            float t = le.getHitBox().expand(margin).rayIntersect(from, dir);
            if (t <= 1.0f && t < closestT) {
                closestT = t;
                closest = le;
            }
        }
        return closest;
    }

    /** A living entity a segment passes through, and how far along it the segment enters it (0 = start, 1 = end). */
    public record Crossing(LivingEntity entity, float t) {}

    /**
     * Every living entity {@code hittable} accepts whose hitbox, grown by {@code margin}, the segment
     * {@code from → to} enters, nearest first: for a projectile that punches through some of them.
     */
    public static List<Crossing> along(EntityManager em, Vector3dc from, Vector3dc to, float margin,
                                       Predicate<LivingEntity> hittable) {
        Vector3d dir = new Vector3d(to).sub(from);
        List<Crossing> crossings = new ArrayList<>();
        for (LivingEntity le : em.getLivingEntities()) {
            if (!hittable.test(le)) {
                continue;
            }
            float t = le.getHitBox().expand(margin).rayIntersect(from, dir);
            if (t <= 1.0f) {
                crossings.add(new Crossing(le, t));
            }
        }
        crossings.sort(Comparator.comparingDouble(Crossing::t));
        return crossings;
    }
}
