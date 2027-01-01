package com.stonebreak.frozen.things;

import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.LivingEntity;
import com.stonebreak.world.World;
import org.joml.Vector3dc;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/** Where the frozen drops, shots and areas of a world find each other, and the living creatures of the real manager that they hit. */
public final class FrozenEntityManager {

    private static final Map<World, FrozenEntityManager> OF = Collections.synchronizedMap(new WeakHashMap<>());

    /** Those of this world that were added, in that order. */
    public final List<FrozenEntity> all = new ArrayList<>();
    /** They come at the beginning of the next tick. */
    public final List<FrozenEntity> coming = new ArrayList<>();
    /** The creatures there are to hit. */
    public final EntityManager living;
    private final WeakReference<World> world;

    public FrozenEntityManager(World world, EntityManager living) {
        this.world = new WeakReference<>(world);
        this.living = living;
        OF.put(world, this);
    }

    /** Null for a world that has none. */
    public static FrozenEntityManager of(World world) {
        return world == null ? null : OF.get(world);
    }

    public World getWorld() {
        return world.get();
    }

    public void addEntity(FrozenEntity entity) {
        coming.add(entity);
    }

    public List<FrozenEntity> getAllEntities() {
        return new ArrayList<>(all);
    }

    public List<LivingEntity> getLivingEntities() {
        return living.getLivingEntities();
    }

    public List<FrozenEntity> getEntitiesInRange(Vector3dc center, double radius) {
        return all.stream().filter(e -> e.isAlive() && e.getPosition().distance(center) <= radius).toList();
    }

    public List<FrozenEntity> getEntitiesByType(EntityType type) {
        return all.stream().filter(e -> e.isAlive() && e.getType() == type).toList();
    }
}
