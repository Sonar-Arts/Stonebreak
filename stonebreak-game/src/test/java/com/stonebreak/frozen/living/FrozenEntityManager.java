package com.stonebreak.frozen.living;

import com.openmason.engine.entity.EntityFilter;
import com.openmason.engine.entity.EntityWorld;
import com.openmason.engine.entity.HandleList;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import com.stonebreak.world.World;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/** {@code EntityManager} as it was in Java (#481), without how entities are made, rays, drops, routes and seats. Never edit. */
public class FrozenEntityManager {

    /** Body flags this game pushes to the native world (the engine treats them as opaque bits). */
    static final int BODY_ALIVE = 1;
    static final int BODY_LIVING = 2;
    static final int BODY_SHADOW = 4;
    static final int BODY_PERSISTENT = 8;

    private static final EntityFilter ALIVE = EntityFilter.requiring(BODY_ALIVE);

    // The native entity world and the objects behind its handles (index = EntityWorld.slotOf).
    private final EntityWorld nativeWorld;
    private FrozenEntity[] bySlot = new FrozenEntity[256];
    private final HandleList commitBuffer = new HandleList(64);
    private final HandleList queryBuffer = new HandleList(64);

    /** The entities in the world, in the native live order; replaced (never mutated) on commits. */
    private volatile List<FrozenEntity> entities = new CopyOnWriteArrayList<>();

    // World and collision system
    private final World world;
    private final FrozenEntityCollision collision;

    // Update tracking
    private float totalTime;

    /** Persistent entities saved with / restored from / unloaded with their cubes (null without a world). */
    private final FrozenCubeEntityStore cubeStore;

    /** Lifecycle listener — used by the network sync layer to replicate entities. */
    public interface Listener {
        default void onEntityAdded(FrozenEntity entity)   {}
        default void onEntityRemoved(FrozenEntity entity) {}
    }
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    public void addListener(Listener l) { listeners.add(l); }
    public void removeListener(Listener l) { listeners.remove(l); }

    /**
     * Creates a new entity manager for the specified world.
     *
     * @throws IllegalStateException when the engine's native entity model is unavailable (the
     *         Cenda library is missing or fails its handshake); there is no Java fallback
     */
    public FrozenEntityManager(World world) {
        this.world = world;
        this.nativeWorld = EntityWorld.create(8);
        for (FrozenEntityType type : FrozenEntityType.values()) {
            nativeWorld.defineType(type.ordinal(), type.descriptor());
        }
        this.collision = new FrozenEntityCollision(world);
        this.totalTime = 0.0f;
        this.cubeStore = world != null ? new FrozenCubeEntityStore(this, world) : null;
        if (cubeStore != null) {
            cubeStore.register();
        }

    }

    /**
     * Updates all entities and handles entity management.
     */
    public void update(float deltaTime) {
        totalTime += deltaTime;

        // Add new entities
        for (FrozenEntity e : commitSpawns()) fireAdded(e);
        if (cubeStore != null) {
            cubeStore.invalidate(); // positions move below
        }

        // Update all entities
        for (FrozenEntity entity : entities) {
            if (entity.isAlive()) {
                // Network shadows are driven by inbound state packets — skip local
                // AI/physics. Apply network interpolation each frame so motion is
                // smooth between snapshots, and advance client-only visual clocks so
                // animations play (the discrete animation state is replicated).
                if (entity.isNetworkShadow()) {
                    entity.updateClientVisuals(deltaTime);
                    continue;
                }

                // Frozen where the world around it is not known yet (or any more): no AI, no
                // physics, no ageing, until its cube neighbourhood is resident again.
                if (!canSimulate(entity)) {
                    continue;
                }

                entity.update(deltaTime);

                // Fell out of the world: below the bedrock floor (the world spans MIN_Y..MAX_Y).
                if (entity.position.y < com.stonebreak.world.operations.WorldConfiguration.MIN_Y - 16) {
                    entity.setAlive(false);
                    continue;
                }

                // Apply physics and collision
                // Self-propelled projectiles (e.g. the fire bolt) move themselves
                // in update() and must skip the external physics step.
                if (entity.isSelfPropelled()) {
                    // self-managed projectile, no external physics
                } else if (entity.isRiding()) {
                    // seated: RiderSystem carries it to its seat below
                } else if (entity instanceof FrozenLivingEntity livingEntity) {
                    collision.applyLivingEntityPhysics(livingEntity, deltaTime);
                } else {
                    collision.applyEntityPhysics(entity, deltaTime);
                }
                if (world != null && world.isScene() && entity.isAlive()) {
                    entity.updateSceneVisuals(deltaTime);
                }
            } else {
                // Dead entities leave at the end of this update (removal is deferred natively).
                removeEntity(entity);
            }
        }

        // Handle entity-entity collisions
        handleEntityCollisions();

        // Remove dead entities
        for (FrozenEntity e : commitDespawns()) fireRemoved(e);
    }

    // ---- native entity world -------------------------------------------------------------------

    private static int bodyFlags(FrozenEntity e) {
        int flags = 0;
        if (e.isAlive()) flags |= BODY_ALIVE;
        if (e instanceof FrozenLivingEntity) flags |= BODY_LIVING;
        if (e.isNetworkShadow()) flags |= BODY_SHADOW;
        if (e.isPersistent()) flags |= BODY_PERSISTENT;
        return flags;
    }

    /** The entity behind a handle of this world, or null. Caller holds the native monitor. */
    private FrozenEntity entityAt(long handle) {
        int slot = EntityWorld.slotOf(handle);
        return slot >= 0 && slot < bySlot.length ? bySlot[slot] : null;
    }

    /** Brings queued entities into the world; returns them in commit order. */
    private List<FrozenEntity> commitSpawns() {
        synchronized (nativeWorld) {
            nativeWorld.commitSpawns(commitBuffer);
            if (commitBuffer.isEmpty()) {
                return List.of();
            }
            List<FrozenEntity> added = new ArrayList<>(commitBuffer.size());
            for (int i = 0; i < commitBuffer.size(); i++) {
                long handle = commitBuffer.get(i);
                FrozenEntity e = entityAt(handle);
                if (e == null) continue;
                if (e instanceof FrozenLivingEntity living) {
                    living.getClipClock().attach(nativeWorld, handle);
                }
                added.add(e);
            }
            refreshLiveList();
            return added;
        }
    }

    /** Takes despawned entities out of the world; returns them in despawn order. */
    private List<FrozenEntity> commitDespawns() {
        synchronized (nativeWorld) {
            nativeWorld.commitDespawns(commitBuffer);
            if (commitBuffer.isEmpty()) {
                return List.of();
            }
            List<FrozenEntity> removed = new ArrayList<>(commitBuffer.size());
            for (int i = 0; i < commitBuffer.size(); i++) {
                long handle = commitBuffer.get(i);
                FrozenEntity e = entityAt(handle);
                if (e == null) continue;
                // A retired handle still has its clock until the next despawn commit: copy it out.
                if (e instanceof FrozenLivingEntity living) {
                    living.getClipClock().detach();
                }
                bySlot[EntityWorld.slotOf(handle)] = null;
                e.setEntityHandle(null, 0L);
                removed.add(e);
            }
            refreshLiveList();
            return removed;
        }
    }

    /** Rebuilds {@link #entities} from the native live order. Caller holds the native monitor. */
    private void refreshLiveList() {
        nativeWorld.live(queryBuffer);
        FrozenEntity[] live = new FrozenEntity[queryBuffer.size()];
        int n = 0;
        for (int i = 0; i < queryBuffer.size(); i++) {
            FrozenEntity e = entityAt(queryBuffer.get(i));
            if (e != null) live[n++] = e;
        }
        entities = new CopyOnWriteArrayList<>(n == live.length ? live : Arrays.copyOf(live, n));
    }

    /** Pushes every live entity's body (position, yaw, size, flags). Caller holds the native monitor. */
    private void syncBodies() {
        int i = 0;
        for (FrozenEntity e : entities) {
            long handle = e.getEntityHandle();
            if (handle == 0L || e.getEntityWorld() != nativeWorld) continue;
            Vector3d p = e.position;
            nativeWorld.body(i++, handle, p.x, p.y, p.z, e.rotation.y, e.width, e.height, e.length,
                e instanceof FrozenLivingEntity living ? living.getLegHeight() : 0.0f, bodyFlags(e));
        }
        nativeWorld.syncBodies(i);
    }

    /** The entities behind {@link #queryBuffer}, in its (live) order. Caller holds the native monitor. */
    private <T extends FrozenEntity> List<T> queryResults(Class<T> type) {
        List<T> out = new ArrayList<>(queryBuffer.size());
        for (int i = 0; i < queryBuffer.size(); i++) {
            FrozenEntity e = entityAt(queryBuffer.get(i));
            if (type.isInstance(e)) out.add(type.cast(e));
        }
        return out;
    }

    private void fireAdded(FrozenEntity e) {
        for (Listener l : listeners) {
            try { l.onEntityAdded(e); } catch (Exception ex) {
                System.err.println("[FrozenEntityManager] Listener.onEntityAdded threw: " + ex);
            }
        }
    }
    private void fireRemoved(FrozenEntity e) {
        // A persistent entity leaving the world (death/despawn) changes what its cube saves: the cube
        // entity store rewrites the cube's "entities" section from the live world at every save point
        // and at unload, so nothing needs marking here.
        for (Listener l : listeners) {
            try { l.onEntityRemoved(e); } catch (Exception ex) {
                System.err.println("[FrozenEntityManager] Listener.onEntityRemoved threw: " + ex);
            }
        }
        try { e.onRemovedFromWorld(); } catch (Exception ex) {
            System.err.println("[FrozenEntityManager] onRemovedFromWorld threw: " + ex);
        }
    }
    
    /**
     * Adds an existing entity to the manager.
     * This is used for entities created outside the spawn system, like drops.
     */
    public void addEntity(FrozenEntity entity) {
        queue(entity);
    }

    /**
     * Queues an entity into the native world (it joins at the next update). The spawn helpers use
     * this directly, as they always queued without going through {@link #addEntity}.
     */
    private void queue(FrozenEntity entity) {
        if (entity == null) {
            return;
        }
        synchronized (nativeWorld) {
            // Already queued or in this world: adding twice must not list it twice.
            if (entity.getEntityWorld() == nativeWorld
                    && nativeWorld.state(entity.getEntityHandle()) != EntityWorld.STATE_NONE) {
                return;
            }
            Vector3d p = entity.position;
            long handle = nativeWorld.spawn(entity.getType().ordinal(), bodyFlags(entity),
                    p.x, p.y, p.z, entity.rotation.y);
            if (handle == 0L) {
                throw new IllegalStateException("native entity world refused " + entity.getType());
            }
            int slot = EntityWorld.slotOf(handle);
            if (slot >= bySlot.length) {
                bySlot = Arrays.copyOf(bySlot, Math.max(bySlot.length * 2, slot + 1));
            }
            bySlot[slot] = entity;
            entity.setEntityHandle(nativeWorld, handle);
        }
        if (cubeStore != null) {
            cubeStore.invalidate();
        }
    }
    
    /**
     * Finds a safe spawn position for an entity, moving it out of blocks if necessary.
     */
    public Vector3d findSafeSpawnPosition(Vector3dc originalPosition, FrozenEntity entity) {
        Vector3d safePosition = new Vector3d(originalPosition);

        // Water is where a fish belongs, not a block to be pushed out of.
        if (entity instanceof FrozenLivingEntity living && living.isAquatic() && world.getWaterLevelAt(
                (long) Math.floor(originalPosition.x()), (long) Math.floor(originalPosition.y()),
                (long) Math.floor(originalPosition.z())) >= 0) {
            return safePosition;
        }

        // Check if the entity is inside a block
        if (!isPositionSafe(safePosition, entity)) {
            // Try to find a safe position by searching in expanding radius
            Vector3d foundPosition = searchForSafePosition(safePosition, entity);
            if (foundPosition != null) {
                return foundPosition;
            }
            
            // If no safe position found, try pushing up
            safePosition = pushEntityUp(safePosition, entity);
        }
        
        return safePosition;
    }
    
    /**
     * Checks if a position is safe for an entity (not inside blocks).
     */
    private boolean isPositionSafe(Vector3dc position, FrozenEntity entity) {
        float entityHeight = entity.getHeight();
        float entityWidth = entity.getWidth();
        float entityLength = entity.getLength();
        
        // Add small buffer to prevent edge collision issues
        float buffer = 0.1f;
        float halfWidth = (entityWidth + buffer) / 2;
        float halfLength = (entityLength + buffer) / 2;
        
        // Check the entity's bounding box with buffer
        long minX = (long) Math.floor(position.x() - halfWidth);
        long maxX = (long) Math.ceil(position.x() + halfWidth);
        long minY = (long) Math.floor(position.y());
        long maxY = (long) Math.ceil(position.y() + entityHeight);
        long minZ = (long) Math.floor(position.z() - halfLength);
        long maxZ = (long) Math.ceil(position.z() + halfLength);
        
        // Check all blocks the entity would occupy
        for (long x = minX; x <= maxX; x++) {
            for (long y = minY; y <= maxY; y++) {
                for (long z = minZ; z <= maxZ; z++) {
                    var block = world.getBlockAt(x, y, z);
                    if (block != null && block != com.stonebreak.blocks.BlockType.AIR) {
                        return false;
                    }
                }
            }
        }
        
        // For living entities, also check leg space
        if (entity instanceof FrozenLivingEntity livingEntity) {
            float legHeight = livingEntity.getLegHeight();
            long legMinY = (long) Math.floor(position.y() - legHeight);
            long legMaxY = (long) Math.floor(position.y());
            
            for (long x = minX; x <= maxX; x++) {
                for (long y = legMinY; y <= legMaxY; y++) {
                    for (long z = minZ; z <= maxZ; z++) {
                        var block = world.getBlockAt(x, y, z);
                        if (block != null && block != com.stonebreak.blocks.BlockType.AIR) {
                            return false;
                        }
                    }
                }
            }
        }
        
        return true;
    }
    
    /**
     * Searches for a safe position around the original position.
     */
    private Vector3d searchForSafePosition(Vector3dc originalPosition, FrozenEntity entity) {
        int maxRadius = 5; // Search within 5 blocks
        
        for (int radius = 1; radius <= maxRadius; radius++) {
            // Check positions in a cube around the original position
            for (int dx = -radius; dx <= radius; dx++) {
                for (int dy = -radius; dy <= radius; dy++) {
                    for (int dz = -radius; dz <= radius; dz++) {
                        // Only check positions on the current radius boundary
                        if (Math.abs(dx) == radius || Math.abs(dy) == radius || Math.abs(dz) == radius) {
                            Vector3d testPosition = new Vector3d(
                                originalPosition.x() + dx,
                                originalPosition.y() + dy,
                                originalPosition.z() + dz
                            );
                            
                            if (isPositionSafe(testPosition, entity)) {
                                return testPosition;
                            }
                        }
                    }
                }
            }
        }
        
        return null; // No safe position found
    }
    
    /**
     * Pushes an entity up until it finds a safe position.
     */
    private Vector3d pushEntityUp(Vector3d position, FrozenEntity entity) {
        Vector3d newPosition = new Vector3d(position);
        int maxPushUp = 10; // Don't push more than 10 blocks up
        
        for (int i = 0; i < maxPushUp; i++) {
            newPosition.y += 1.0f;
            if (isPositionSafe(newPosition, entity)) {
                return newPosition;
            }
        }
        
        // If we can't find a safe position by pushing up, return original position
        return position;
    }
    
    /**
     * Removes an entity from the world.
     */
    public void removeEntity(FrozenEntity entity) {
        if (entity == null) {
            return;
        }
        synchronized (nativeWorld) {
            if (entity.getEntityWorld() != nativeWorld) {
                return;
            }
            long handle = entity.getEntityHandle();
            // A live entity leaves at the end of the update; a queued one is cancelled outright.
            if (nativeWorld.despawn(handle) && nativeWorld.state(handle) == EntityWorld.STATE_NONE) {
                bySlot[EntityWorld.slotOf(handle)] = null;
                entity.setEntityHandle(null, 0L);
            }
        }
        if (cubeStore != null) {
            cubeStore.invalidate();
        }
    }

    /**
     * Whether {@code entity}'s surroundings are known well enough to simulate it: the cells it stands
     * in and on, and one cell out on every horizontal side at its feet. Known means loaded or KNOWN AIR
     * (never-loaded cells above a column's top), so a bird over the hills flies on while a cow at the
     * edge of the loaded area waits for its neighbour cube instead of walking into nothing. Detached
     * worlds (tests, the battle arena) know every cell.
     */
    public boolean canSimulate(FrozenEntity entity) {
        if (world == null) {
            return true;
        }
        World.Mode mode = world.mode();
        if (mode == null || mode == World.Mode.DETACHED) {
            return true; // no stream (tests, the battle arena, stubbed worlds): every cell is known
        }
        long x = (long) Math.floor(entity.getX());
        long y = (long) Math.floor(entity.getY());
        long z = (long) Math.floor(entity.getZ());
        long feet = entity instanceof FrozenLivingEntity living
                ? (long) Math.floor(entity.getY() - living.getLegHeight()) : y;
        return world.isKnown(x, feet - 1, z) && world.isKnown(x, y, z)
                && world.isKnown(x + 1, feet, z) && world.isKnown(x - 1, feet, z)
                && world.isKnown(x, feet, z + 1) && world.isKnown(x, feet, z - 1);
    }
    
    /**
     * Gets all living (alive) entities whose position lies within {@code radius} of the center, in
     * live order. Answered by the native spatial index from the bodies as they are right now.
     */
    public List<FrozenEntity> getEntitiesInRange(Vector3dc center, double radius) {
        synchronized (nativeWorld) {
            syncBodies();
            nativeWorld.queryRadius(center.x(), center.y(), center.z(), radius, ALIVE, queryBuffer);
            return queryResults(FrozenEntity.class);
        }
    }

    /**
     * Gets the nearest alive entity of a specific type to a position (ties: the one that entered
     * the world first), or null.
     */
    public FrozenEntity getNearestEntity(Vector3dc position, FrozenEntityType type) {
        synchronized (nativeWorld) {
            syncBodies();
            long handle = nativeWorld.queryNearest(position.x(), position.y(), position.z(),
                    Float.POSITIVE_INFINITY, ALIVE.withType(type.ordinal()));
            return handle == 0L ? null : entityAt(handle);
        }
    }

    /**
     * Gets all alive entities of a specific type.
     */
    public List<FrozenEntity> getEntitiesByType(FrozenEntityType type) {
        synchronized (nativeWorld) {
            syncBodies();
            nativeWorld.queryAll(ALIVE.withType(type.ordinal()), queryBuffer);
            return queryResults(FrozenEntity.class);
        }
    }

    /**
     * Gets all alive living entities.
     */
    public List<FrozenLivingEntity> getLivingEntities() {
        synchronized (nativeWorld) {
            syncBodies();
            nativeWorld.queryAll(EntityFilter.requiring(BODY_ALIVE | BODY_LIVING), queryBuffer);
            return queryResults(FrozenLivingEntity.class);
        }
    }
    
    /** Reused per update: the bodies {@link #handleEntityCollisions} separates. */
    private final List<FrozenLivingEntity> collisionBodies = new ArrayList<>();

    /**
     * Pushes overlapping simulated mobs apart. Only {@link FrozenLivingEntity} bodies take part:
     * drops, projectiles, caltrops and ability zones are not bodies (a pulled mob used to drag
     * a Leyline Breach zone off its cast point, and mobs shoved drops around). Network shadows
     * are skipped too — the interpolator owns their position, so a render-only world does no
     * pair work at all.
     */
    private void handleEntityCollisions() {
        List<FrozenLivingEntity> bodies = collisionBodies;
        bodies.clear();
        for (FrozenEntity e : entities) {
            if (e instanceof FrozenLivingEntity living && e.isAlive() && !e.isNetworkShadow() && !e.isRiding()) {
                bodies.add(living);
            }
        }
        int n = bodies.size();
        for (int i = 0; i < n; i++) {
            FrozenLivingEntity a = bodies.get(i);
            Vector3d pa = a.position;
            for (int j = i + 1; j < n; j++) {
                FrozenLivingEntity b = bodies.get(j);
                Vector3d pb = b.position;
                // Cheap reject before building bounding boxes: horizontally farther apart
                // than their combined half-extents (box is width on x, length on z) can't overlap.
                float reach = (Math.max(a.getWidth(), a.getLength()) + Math.max(b.getWidth(), b.getLength())) * 0.5f;
                if (Math.abs(pa.x - pb.x) > reach || Math.abs(pa.z - pb.z) > reach) continue;
                if (collision.checkEntityCollision(a, b)) {
                    collision.resolveEntityCollision(a, b);
                }
            }
        }
        bodies.clear();
    }

    /**
     * Cleans up dead entities and performs maintenance.
     */
    public void cleanup() {
        if (cubeStore != null) {
            cubeStore.unregister();
        }

        // Drop queued spawns, take dead entities (and any queued removals) out of the world.
        // Listeners are not told: the world is going away.
        synchronized (nativeWorld) {
            for (long handle : nativeWorld.pending()) {
                FrozenEntity e = entityAt(handle);
                if (e != null) {
                    removeEntity(e);
                } else {
                    nativeWorld.despawn(handle);
                }
            }
            for (FrozenEntity entity : entities) {
                if (!entity.isAlive()) {
                    removeEntity(entity);
                }
            }
            commitDespawns();
        }
    }
    
    /**
     * Gets the total number of entities currently managed.
     */
    public int getEntityCount() {
        return entities.size();
    }
    
    /**
     * Removes every non-network entity in cube ({@code cx}, {@code cy}, {@code cz}). Remote players and
     * replicated shadows belong to the host, not the local cube: removing them on unload would desync
     * them for good (the host never re-sends the spawn).
     */
    public void removeEntitiesInCube(long cx, long cy, long cz) {
        synchronized (nativeWorld) {
            for (FrozenEntity entity : inCube(cx, cy, cz, new EntityFilter(-1, BODY_ALIVE, BODY_SHADOW, 0L))) {
                if (entity.getType() != FrozenEntityType.REMOTE_PLAYER) {
                    removeEntity(entity);
                }
            }
        }
    }

    /**
     * Entities whose position lies in cube ({@code cx}, {@code cy}, {@code cz}) — half-open on every
     * axis — in live order, from the native index. Caller holds the native monitor.
     */
    private List<FrozenEntity> inCube(long cx, long cy, long cz, EntityFilter filter) {
        double minX = (double) (cx << com.stonebreak.world.operations.WorldConfiguration.CUBE_SHIFT);
        double minY = (double) (cy << com.stonebreak.world.operations.WorldConfiguration.CUBE_SHIFT);
        double minZ = (double) (cz << com.stonebreak.world.operations.WorldConfiguration.CUBE_SHIFT);
        double edge = com.stonebreak.world.operations.WorldConfiguration.CUBE_EDGE;
        syncBodies();
        nativeWorld.queryBox(minX, minY, minZ, minX + edge, minY + edge, minZ + edge, filter, queryBuffer);
        return queryResults(FrozenEntity.class);
    }

    // Getters
    public World getWorld() { return world; }
    public List<FrozenEntity> getAllEntities() { return new ArrayList<>(entities); }
    /** Snapshot of live entities + queued additions. Needed when callers
     *  inspect what was just queued via {@link #addEntity} before the next
     *  update tick promotes it into {@code entities}. */
    /**
     * Whether {@code entity} is leaving at the end of this update ({@link #removeEntity} on a live entity): it is
     * still in the live list until then, but a save must not write it — a goblin frozen into its camp as its cube
     * unloads is saved with the camp, not also as a loose entity.
     */
    public boolean isLeaving(FrozenEntity entity) {
        synchronized (nativeWorld) {
            return entity.getEntityWorld() == nativeWorld
                    && nativeWorld.state(entity.getEntityHandle()) == EntityWorld.STATE_REMOVING;
        }
    }

    public List<FrozenEntity> getAllEntitiesIncludingPending() {
        List<FrozenEntity> out = new ArrayList<>(entities);
        synchronized (nativeWorld) {
            for (long handle : nativeWorld.pending()) {
                FrozenEntity e = entityAt(handle);
                if (e != null) out.add(e);
            }
        }
        return out;
    }

    /** The cube entity store (null without a world); package-private for tests. */
    FrozenCubeEntityStore cubeStore() { return cubeStore; }

    // In place of what was cut from the store: a test writes and reads its entities itself.
    private final Set<com.openmason.engine.voxel.world.CubePos> generated = new java.util.HashSet<>();
    void generated(com.stonebreak.world.chunk.Cube cube, boolean is) { if (is) generated.add(cube.pos()); else generated.remove(cube.pos()); }
    boolean generated(com.stonebreak.world.chunk.Cube cube) { return generated.contains(cube.pos()); }
    protected void restore(com.openmason.engine.voxel.world.CubePos cube, byte[] section) { }
    protected byte[] keep(com.openmason.engine.voxel.world.CubePos cube, List<FrozenEntity> some) { return null; }
    protected void firstAnimals(long cx, long cz) { }
    public FrozenCubeEntityStore watch() { return cubeStore; }
}
