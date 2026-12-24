package com.stonebreak.mobs.entities;

import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3fc;

import java.util.List;
import java.util.function.Predicate;

/**
 * Hit detection for projectiles, swings and shots: which living entity the segment a projectile
 * travelled this step, or a ray from the eye, passes through. The engine finds them ({@link EntityHits}).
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
        Crossing first = first(EntityHits.along(em, from.x(), from.y(), from.z(), dir.x, dir.y, dir.z, 1.0f, margin),
                hittable);
        return first == null ? null : first.entity();
    }

    /**
     * The living entity {@code hittable} accepts whose hitbox the ray from {@code origin} along the unit
     * vector {@code direction} enters first, nearer than {@code range} blocks, and how many blocks out;
     * null for none.
     */
    public static Crossing firstWithin(EntityManager em, Vector3dc origin, Vector3fc direction, float range,
                                       Predicate<LivingEntity> hittable) {
        // Nearer than the range, not at it: the engine's bound is inclusive.
        return first(EntityHits.along(em, origin.x(), origin.y(), origin.z(),
                direction.x(), direction.y(), direction.z(), Math.nextDown(range), 0f), hittable);
    }

    private static Crossing first(List<Crossing> nearestFirst, Predicate<LivingEntity> hittable) {
        for (Crossing c : nearestFirst) {
            if (hittable.test(c.entity())) {
                return c;
            }
        }
        return null;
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
        return EntityHits.along(em, from.x(), from.y(), from.z(), dir.x, dir.y, dir.z, 1.0f, margin).stream()
                .filter(c -> hittable.test(c.entity())).toList();
    }
}
