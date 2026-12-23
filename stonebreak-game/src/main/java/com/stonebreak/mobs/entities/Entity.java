package com.stonebreak.mobs.entities;

import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import com.stonebreak.rendering.Renderer;
import com.stonebreak.world.World;

/**
 * Base class for all living entities in the game world.
 * Provides fundamental properties and behaviors that all entities share.
 */
public abstract class Entity implements com.stonebreak.mobs.sbe.MountHost {
    /** What hangs on this entity's sockets (#459); created on first use. */
    private volatile com.stonebreak.mobs.sbe.BodyMounts mounts;

    @Override
    public com.stonebreak.mobs.sbe.BodyMounts mounts() {
        com.stonebreak.mobs.sbe.BodyMounts m = mounts;
        if (m == null) {
            synchronized (this) {
                m = mounts;
                if (m == null) mounts = m = new com.stonebreak.mobs.sbe.BodyMounts();
            }
        }
        return m;
    }

    /** This entity's mounts if any were ever made (null otherwise); never creates them. */
    public com.stonebreak.mobs.sbe.BodyMounts mountsIfAny() {
        return mounts;
    }

    // Transform and physics. World positions are double (#445: 64-bit worlds); velocity is a
    // relative quantity and stays float, like the engine's PhysicsBody.
    protected Vector3d position;
    protected Vector3f velocity;
    protected Vector3f rotation;
    protected Vector3f scale;
    
    // Entity properties
    protected float health;
    protected float maxHealth;
    protected boolean onGround;
    protected boolean inWater;
    /**
     * How much of the entity is under water, 0..1. Measured once per physics step and read by
     * everything that cares (buoyancy, steering speed, footsteps) rather than each of them
     * re-scanning the water column for itself.
     */
    protected float submersion;
    protected boolean alive;
    protected float age;
    
    // Physics constants
    protected static final float GRAVITY = -40.0f;
    protected static final float FRICTION = 0.95f;
    protected static final float AIR_RESISTANCE = 0.98f;
    protected static final float BOUNCE_DAMPENING = 0.6f;
    
    // World reference
    protected World world;
    
    // Entity dimensions (bounding box)
    protected float width;
    protected float height;
    protected float length;

    // Multiplayer replication metadata. networkId < 0 means "not registered with the sync layer";
    // networkShadow=true means a remote-owned entity that should skip local AI/physics.
    private int networkId = -1;
    private boolean networkShadow = false;
    /**
     * True when this entity was placed by the /spawn chat command (or another explicit
     * command/test spawn) rather than by natural world generation or the passive-mob spawn cycle.
     * Command-spawned mobs still count toward EntitySpawner's dynamic population cap (reducing
     * headroom for future natural spawns), but they are exempt from the cap-driven despawn cull;
     * ordinary distance-based despawn still applies to them. Not persisted across save/load —
     * resets to false on reload.
     */
    private boolean commandSpawned = false;
    private com.stonebreak.network.client.NetworkInterpolator interpolator;
    /**
     * This entity's handle in its {@link EntityManager}'s native entity world (OpenMason #114), or 0
     * while it is in none. Set when the manager queues it; the manager clears it when it leaves.
     */
    private volatile long entityHandle;
    /** The native world {@link #entityHandle} belongs to (handles are only unique per world). */
    private volatile com.openmason.engine.entity.EntityWorld entityWorld;
    
    /**
     * Creates a new entity at the specified position.
     */
    public Entity(World world, Vector3dc position) {
        this.world = world;
        this.position = new Vector3d(position);
        this.velocity = new Vector3f(0, 0, 0);
        this.rotation = new Vector3f(0, 0, 0);
        this.scale = new Vector3f(1, 1, 1);
        this.health = 10.0f;
        this.maxHealth = 10.0f;
        this.onGround = false;
        this.inWater = false;
        this.alive = true;
        this.age = 0.0f;
        this.width = 1.0f;
        this.height = 1.0f;
        this.length = 1.0f;
    }
    
    /**
     * Updates the entity's state, physics, and behavior.
     */
    public abstract void update(float deltaTime);
    
    /**
     * Renders the entity using the provided renderer.
     */
    public abstract void render(Renderer renderer);
    
    /**
     * Gets the entity's type identifier.
     */
    public abstract EntityType getType();
    
    /**
     * Gets the entity's bounding box for collision detection.
     * For living entities, the position represents body bottom and collision starts from leg bottom.
     * For other entities, the position represents the bottom center.
     */
    public BoundingBox getBoundingBox() {
        double bottomY = position.y;
        
        // For living entities, start collision from bottom of legs
        if (this instanceof LivingEntity livingEntity) {
            bottomY = position.y - livingEntity.getLegHeight();
        }
        
        return new BoundingBox(
            position.x - width / 2.0f,
            bottomY, // Start from leg bottom for living entities
            position.z - length / 2.0f,
            position.x + width / 2.0f,
            position.y + height,
            position.z + length / 2.0f
        );
    }
    
    /**
     * Applies basic physics to the entity.
     */
    protected void applyPhysics(float deltaTime) {
        age += deltaTime;

        // Apply air resistance
        velocity.mul(AIR_RESISTANCE);

        // Apply friction if on ground
        if (onGround) {
            velocity.x *= FRICTION;
            velocity.z *= FRICTION;
        }

        // Stop very small movements
        if (Math.abs(velocity.x) < 0.01f) velocity.x = 0;
        if (Math.abs(velocity.z) < 0.01f) velocity.z = 0;
    }
    
    /**
     * Called when the entity takes damage.
     */
    public void damage(float amount) {
        if (!alive) return;
        
        health -= amount;
        if (health <= 0) {
            health = 0;
            alive = false;
            onDeath();
        }
    }
    
    /**
     * Heals the entity by the specified amount.
     */
    public void heal(float amount) {
        if (!alive) return;
        
        health = Math.min(health + amount, maxHealth);
    }
    
    /**
     * Called when the entity dies.
     */
    protected void onDeath() {
        // Override in subclasses
    }
    
    /**
     * Checks if the entity is at the specified position (within range).
     */
    public boolean isAt(Vector3dc targetPosition, float range) {
        return position.distance(targetPosition) <= range;
    }
    
    /**
     * Gets the distance to another entity.
     */
    public float distanceTo(Entity other) {
        return (float) position.distance(other.position);
    }
    
    /**
     * Gets the distance to a position.
     */
    public float distanceTo(Vector3dc targetPosition) {
        return (float) position.distance(targetPosition);
    }
    
    // Getters
    public Vector3d getPosition() { return new Vector3d(position); }
    public Vector3f getVelocity() { return new Vector3f(velocity); }
    public Vector3f getRotation() { return new Vector3f(rotation); }
    public Vector3f getScale() { return new Vector3f(scale); }
    public float getHealth() { return health; }
    public float getMaxHealth() { return maxHealth; }
    public boolean isOnGround() { return onGround; }
    public boolean isInWater() { return inWater; }

    /** How much of the entity is under water, 0..1, as of the last physics step. */
    public float getSubmersion() { return submersion; }
    public boolean isAlive() { return alive; }
    public float getAge() { return age; }
    public World getWorld() { return world; }
    public float getWidth() { return width; }
    public float getHeight() { return height; }
    public float getLength() { return length; }

    /**
     * Whether this entity drives its own movement inside {@link #update} and
     * should be skipped by the EntityManager's external physics/collision step.
     * Projectiles such as the fire bolt override this to return {@code true}.
     */
    public boolean isSelfPropelled() { return false; }

    /**
     * Whether this entity is part of the world's saved state. Transient
     * entities (projectiles such as the fire bolt, arrow, and fishing bobber)
     * override this to return {@code false} so they are skipped by the save
     * serializer instead of triggering an "unknown entity type" warning.
     */
    public boolean isPersistent() { return true; }

    /** Whether the hostile spawner may despawn this mob when no player is near. */
    public boolean despawnsWhenFar() { return true; }

    /**
     * Called on the first of a group the natural spawner brought in together, with the whole
     * group (this one included) — for mobs that band up, like a goblin pack.
     */
    public void onSpawnedWithGroup(java.util.List<Entity> group) { }

    // Setters
    public void setPosition(Vector3dc position) { this.position.set(position); }
    public void setVelocity(Vector3f velocity) { this.velocity.set(velocity); }
    public void setRotation(Vector3f rotation) { this.rotation.set(rotation); }
    /** Allocation-free forms for per-frame writers (the network interpolator). */
    public void setPosition(double x, double y, double z) { this.position.set(x, y, z); }
    public void setYaw(float yawDeg) { this.rotation.y = yawDeg; }
    public float getYaw() { return rotation.y; }
    /** Allocation-free position reads for per-tick readers (entity replication). */
    public double getX() { return position.x; }
    public double getY() { return position.y; }
    public double getZ() { return position.z; }
    public void setScale(Vector3f scale) { this.scale.set(scale); }
    public void setHealth(float health) { this.health = Math.min(health, maxHealth); }
    public void setMaxHealth(float maxHealth) { this.maxHealth = maxHealth; }
    public void setOnGround(boolean onGround) { this.onGround = onGround; }
    /**
     * Records how deep the entity is; {@link #isInWater()} follows from it, so the two can never
     * disagree.
     */
    public void setSubmersion(float submersion) {
        this.submersion = submersion;
        this.inWater = submersion > 0.0f;
    }
    public void setAlive(boolean alive) { this.alive = alive; }

    /**
     * Called once when this entity has left its {@link EntityManager} (death, despawn, a shadow the server
     * dropped), after the manager's update: let go of anything held for it outside the entity, such as a
     * playing FX, or whatever it is part of (a goblin, its pack). Not called when the whole world is torn down.
     * No-op by default.
     */
    public void onRemovedFromWorld() {
    }

    /** The native entity-world handle, or 0 while this entity is in no {@link EntityManager}. */
    public long getEntityHandle() { return entityHandle; }
    /** The native entity world this entity's handle belongs to, or null. */
    com.openmason.engine.entity.EntityWorld getEntityWorld() { return entityWorld; }
    void setEntityHandle(com.openmason.engine.entity.EntityWorld world, long handle) {
        this.entityWorld = world;
        this.entityHandle = handle;
    }

    public int getNetworkId() { return networkId; }
    public void setAge(float age) { this.age = age; }
    public void setNetworkId(int networkId) { this.networkId = networkId; }

    /** Player id that launched/owns this entity (projectiles), or -1. Server-side only —
     *  used to route kill/damage credit back to the right client. */
    private int ownerPlayerId = -1;
    public int getOwnerPlayerId() { return ownerPlayerId; }
    public void setOwnerPlayerId(int ownerPlayerId) { this.ownerPlayerId = ownerPlayerId; }
    /** The vehicle this entity sits in, or null; while seated it skips its own movement. */
    private com.stonebreak.vehicles.Rideable vehicle;
    private int seatIndex = -1;
    public com.stonebreak.vehicles.Rideable getVehicle() { return vehicle; }
    public int getSeatIndex() { return seatIndex; }
    public boolean isRiding() { return vehicle != null; }
    /** Seats this entity ({@code vehicle} null, or seat &lt; 0, stands it up). */
    public void setVehicle(com.stonebreak.vehicles.Rideable vehicle, int seat) {
        this.vehicle = seat >= 0 ? vehicle : null;
        this.seatIndex = this.vehicle != null ? seat : -1;
    }

    /**
     * True while this client simulates the entity itself instead of following the network
     * interpolator — a dinghy rowed by the local player. Shadows only.
     */
    public boolean isLocallyControlled() { return false; }

    public boolean isNetworkShadow() { return networkShadow; }
    public void setNetworkShadow(boolean shadow) { this.networkShadow = shadow; }
    public boolean isCommandSpawned() { return commandSpawned; }
    public void setCommandSpawned(boolean commandSpawned) { this.commandSpawned = commandSpawned; }
    public com.stonebreak.network.client.NetworkInterpolator getInterpolator() { return interpolator; }
    public void setInterpolator(com.stonebreak.network.client.NetworkInterpolator interp) { this.interpolator = interp; }

    /**
     * Apply a server-replicated animation/behavior state to this client shadow (two-world model),
     * given as an SBE state name. The base entity has no behavior state; mobs override this to map
     * the name back onto their AI so the renderer and debug views reflect the authoritative state.
     * Never called on the authoritative server (shadows exist only on the client).
     */
    public void applyNetworkState(String sbeStateName) { }

    /**
     * Discrete visual state a non-mob entity replicates through {@code EntityAnimS2C} (a fire
     * bolt's impact), or null. Mobs replicate their AI behaviour state instead, unless they say more here.
     */
    public String networkVisualState() { return null; }

    /**
     * Advance client-only visual clocks for a network shadow each frame. Shadows skip the full
     * {@link #update}, so mobs override this to keep their animation controller (and any one-shot
     * clip timers) running while the server drives position and discrete state. No-op by default.
     */
    public void updateClientVisuals(float deltaTime) { }

    /**
     * Plays what a client shadow would show of this entity ({@link #updateClientVisuals}, {@link #applyNetworkState}),
     * after {@link #update}, in a world that is simulated where it is drawn ({@link World#isScene}). No-op by default.
     */
    public void updateSceneVisuals(float deltaTime) { }

    /**
     * Simple bounding box class for collision detection.
     */
    public static class BoundingBox {
        public final double minX, minY, minZ;
        public final double maxX, maxY, maxZ;
        
        public BoundingBox(double minX, double minY, double minZ, double maxX, double maxY, double maxZ) {
            this.minX = minX;
            this.minY = minY;
            this.minZ = minZ;
            this.maxX = maxX;
            this.maxY = maxY;
            this.maxZ = maxZ;
        }
        
        /**
         * Checks if this bounding box intersects with another.
         */
        public boolean intersects(BoundingBox other) {
            return minX < other.maxX && maxX > other.minX &&
                   minY < other.maxY && maxY > other.minY &&
                   minZ < other.maxZ && maxZ > other.minZ;
        }
        
        /**
         * Checks if a point is within this bounding box.
         */
        public boolean contains(Vector3dc point) {
            return point.x() >= minX && point.x() <= maxX &&
                   point.y() >= minY && point.y() <= maxY &&
                   point.z() >= minZ && point.z() <= maxZ;
        }

        public boolean contains(Vector3fc point) {
            return point.x() >= minX && point.x() <= maxX &&
                   point.y() >= minY && point.y() <= maxY &&
                   point.z() >= minZ && point.z() <= maxZ;
        }

        /** How far {@code point} is from the nearest part of this box: 0 inside it. */
        public double distanceTo(Vector3dc point) {
            double dx = Math.max(0.0, Math.max(minX - point.x(), point.x() - maxX));
            double dy = Math.max(0.0, Math.max(minY - point.y(), point.y() - maxY));
            double dz = Math.max(0.0, Math.max(minZ - point.z(), point.z() - maxZ));
            return Math.sqrt(dx * dx + dy * dy + dz * dz);
        }

        /** This box grown by {@code margin} on every side. */
        public BoundingBox expand(double margin) {
            return new BoundingBox(minX - margin, minY - margin, minZ - margin,
                                   maxX + margin, maxY + margin, maxZ + margin);
        }

        /**
         * Slab test: the smallest {@code t >= 0} at which {@code origin + t * dir} is inside this
         * box (0 when {@code origin} already is), or {@link Float#MAX_VALUE} when the ray misses.
         * {@code t} is in units of {@code dir}, so with {@code dir = to - from} a hit on the
         * segment is {@code t <= 1}.
         */
        public float rayIntersect(Vector3dc origin, Vector3fc dir) {
            return rayIntersect(origin.x(), origin.y(), origin.z(), dir.x(), dir.y(), dir.z());
        }

        public float rayIntersect(Vector3dc origin, Vector3dc dir) {
            return rayIntersect(origin.x(), origin.y(), origin.z(), dir.x(), dir.y(), dir.z());
        }

        /** {@link #rayIntersect(Vector3dc, Vector3dc)} on raw components. */
        public float rayIntersect(double ox, double oy, double oz, double dx, double dy, double dz) {
            double tMin = 0.0;
            double tMax = Double.MAX_VALUE;
            double[] o = {ox, oy, oz};
            double[] d = {dx, dy, dz};
            double[] lo = {minX, minY, minZ};
            double[] hi = {maxX, maxY, maxZ};
            for (int axis = 0; axis < 3; axis++) {
                if (Math.abs(d[axis]) < 1e-6) {
                    if (o[axis] < lo[axis] || o[axis] > hi[axis]) return Float.MAX_VALUE;
                    continue;
                }
                double t1 = (lo[axis] - o[axis]) / d[axis];
                double t2 = (hi[axis] - o[axis]) / d[axis];
                tMin = Math.max(tMin, Math.min(t1, t2));
                tMax = Math.min(tMax, Math.max(t1, t2));
                if (tMin > tMax) return Float.MAX_VALUE;
            }
            return (float) tMin;
        }
    }
}