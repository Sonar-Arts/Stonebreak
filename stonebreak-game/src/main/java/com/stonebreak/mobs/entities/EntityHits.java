package com.stonebreak.mobs.entities;

import com.openmason.engine.entity.EntityFilter;
import com.openmason.engine.entity.EntityWorld;
import com.openmason.engine.entity.HandleList;
import com.openmason.engine.entity.RayHits;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongFunction;

/**
 * Which living entities a ray enters, answered by the engine's native entity world (OpenMason #139,
 * {@code ce_query_ray}) against each one's {@linkplain LivingEntity#getHitBox() hitbox}. What the ray
 * means (a projectile's step, a swing, a shot) and who may be hit are the callers' ({@link ProjectileSweep}).
 */
final class EntityHits {

    private final EntityWorld world;
    private final Runnable sync;
    private final LongFunction<Entity> entityAt;
    private final EntityFilter targets;
    private final RayHits hits = new RayHits();

    /** {@code sync} pushes the bodies and hitboxes as they are now; {@code entityAt} gives the entity behind a handle. */
    EntityHits(EntityWorld world, Runnable sync, LongFunction<Entity> entityAt, EntityFilter targets) {
        this.world = world;
        this.sync = sync;
        this.entityAt = entityAt;
        this.targets = targets;
    }

    /**
     * The living entities of {@code em} whose hitbox, grown by {@code margin}, {@code origin + t * direction}
     * enters at {@code t <= maxT}, nearest first (ties: the one that entered the world first).
     */
    static List<ProjectileSweep.Crossing> along(EntityManager em, double ox, double oy, double oz,
                                                double dx, double dy, double dz, float maxT, float margin) {
        EntityHits own = em.hits();
        return own != null ? own.query(ox, oy, oz, dx, dy, dz, maxT, margin)
                : alongDetached(em.getLivingEntities(), ox, oy, oz, dx, dy, dz, maxT, margin);
    }

    private List<ProjectileSweep.Crossing> query(double ox, double oy, double oz, double dx, double dy, double dz,
                                                 float maxT, float margin) {
        synchronized (world) {
            sync.run();
            world.queryRay(ox, oy, oz, dx, dy, dz, maxT, margin, targets, hits);
            if (hits.isEmpty()) {
                return List.of();
            }
            List<ProjectileSweep.Crossing> out = new ArrayList<>(hits.size());
            for (int i = 0; i < hits.size(); i++) {
                if (entityAt.apply(hits.handle(i)) instanceof LivingEntity living) {
                    out.add(new ProjectileSweep.Crossing(living, hits.t(i)));
                }
            }
            return out;
        }
    }

    /** The same query for a manager with no native world of its own (a unit-test stub), as {@code WorldPhysics.of}. */
    private static List<ProjectileSweep.Crossing> alongDetached(List<LivingEntity> living,
            double ox, double oy, double oz, double dx, double dy, double dz, float maxT, float margin) {
        try (EntityWorld world = EntityWorld.create(8)) {
            world.defineType(0, EntityType.COW.descriptor()); // every body is pushed whole: the type's size is unused
            Map<Long, Entity> byHandle = new HashMap<>();
            int i = 0;
            for (LivingEntity e : living) {
                long handle = world.spawn(0, 0, e.position.x, e.position.y, e.position.z, 0f);
                byHandle.put(handle, e);
                push(world, i++, handle, e, 0, true);
            }
            world.commitSpawns(new HandleList(Math.max(1, i)));
            int count = i;
            return new EntityHits(world, () -> world.syncBodies(count), byHandle::get, EntityFilter.ANY)
                    .query(ox, oy, oz, dx, dy, dz, maxT, margin);
        }
    }

    /** Writes body {@code index} of the next sync: where {@code e} is, its movement box and, if asked, its hitbox. */
    static void push(EntityWorld world, int index, long handle, Entity e, int flags, boolean hitBox) {
        LivingEntity living = e instanceof LivingEntity l ? l : null;
        Vector3d p = e.position;
        world.body(index, handle, p.x, p.y, p.z, e.rotation.y, e.width, e.height, e.length,
                living != null ? living.getLegHeight() : 0.0f, flags);
        ModelBounds model = hitBox && living != null ? living.hitModel() : null;
        if (model != null) {
            Vector3f scale = e.scale;
            world.hitModel(index, model.minX(), model.minY(), model.minZ(), model.maxX(), model.maxY(), model.maxZ(),
                    scale.x, scale.y, scale.z, living.modelYaw(), living.renderLift());
        }
    }
}
