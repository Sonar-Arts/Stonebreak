package com.stonebreak.frozen;

import com.stonebreak.blocks.BlockShape;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.waterSystem.WaterFlowPhysics;
import com.stonebreak.blocks.waterSystem.WaterSubmersion;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.ai.MobBehaviorState;
import com.stonebreak.network.packet.vehicle.VehicleActionC2S;
import com.stonebreak.network.packet.vehicle.VehicleMoveC2S;
import com.stonebreak.player.PlayerConstants;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.joml.Vector3fc;
import org.joml.Vector3i;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;

/**
 * Seats, the dinghy and riding as they were in Java, one class in the other so that they keep their names (commit f86c07ad9). Never edit them. What they
 * asked of the rest of the game is small stand-ins at the end.
 */
public final class FrozenVehicles {

    private FrozenVehicles() {
    }

    /**
     * Base class for all living entities in the game world.
     * Provides fundamental properties and behaviors that all entities share.
     */
    public static abstract class Entity implements com.stonebreak.mobs.sbe.MountHost {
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
        private final long randomSeed;
        private java.util.Random random;

        // Physics constants
        protected static final float GRAVITY = -40.0f;
        protected static final float FRICTION = 0.95f;
        protected static final float AIR_RESISTANCE = 0.98f;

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
        /** What scripts keep with this entity, as its save has it ({@code stonebreak/saves.h}, {@code sbg_blob_*}); null for nothing. Handed on as it is. */
        private String scriptData;
        private NetworkInterpolator interpolator;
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
            this.randomSeed = com.stonebreak.world.WorldRandom.of(world).nextEntitySeed();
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

        /** This entity's own chance ({@link com.stonebreak.world.WorldRandom}): its thinking, its drops, its blows. */
        public java.util.Random random() {
            if (random == null) {
                random = new java.util.Random(randomSeed);
            }
            return random;
        }

        /**
         * Updates the entity's state, physics, and behavior.
         */
        public abstract void update(float deltaTime);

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
         * Called when the entity dies.
         */
        protected void onDeath() {
            // Override in subclasses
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

        public String getScriptData() { return scriptData; }
        public void setScriptData(String scriptData) { this.scriptData = scriptData; }

        /** Player id that launched/owns this entity (projectiles), or -1. Server-side only —
         *  used to route kill/damage credit back to the right client. */
        private int ownerPlayerId = -1;
        public int getOwnerPlayerId() { return ownerPlayerId; }
        public void setOwnerPlayerId(int ownerPlayerId) { this.ownerPlayerId = ownerPlayerId; }
        /** The vehicle this entity sits in, or null; while seated it skips its own movement. */
        private Rideable vehicle;
        private int seatIndex = -1;
        public Rideable getVehicle() { return vehicle; }
        public int getSeatIndex() { return seatIndex; }
        public boolean isRiding() { return vehicle != null; }
        /** Seats this entity ({@code vehicle} null, or seat &lt; 0, stands it up). */
        public void setVehicle(Rideable vehicle, int seat) {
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
        public NetworkInterpolator getInterpolator() { return interpolator; }
        public void setInterpolator(NetworkInterpolator interp) { this.interpolator = interp; }

        /**
         * Apply a server-replicated animation/behavior state to this client shadow (two-world model),
         * given as an SBE state name. The base entity has no behavior state; mobs override this to map
         * the name back onto their AI so the renderer and debug views reflect the authoritative state.
         * Never called on the authoritative server (shadows exist only on the client).
         */
        public void applyNetworkState(String sbeStateName) { }

        /**
         * Discrete visual state a non-mob entity replicates as its animation state (a fire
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

    /**
     * An entity others can sit in. Seats are fixed points on the vehicle; whoever sits in one is
     * carried to it every tick ({@link RiderSystem}) and skips its own movement.
     */
    public static interface Rideable {

        int seatCount();

        /** World position of the top of {@code seat}'s bench (what a rider sits on), into {@code dest}. */
        Vector3d seatPosition(int seat, Vector3d dest);

        /** World yaw (degrees, model-forward convention of the vehicle) a rider in {@code seat} faces. */
        float seatYaw(int seat);

        boolean isAlive();

        /** Client: the replicated token ({@link SeatToken}) of who is in {@code seat}. */
        String seatToken(int seat);

        /**
         * Whether riders are held here against their will (a Dire Vulture's talons). A captive cannot get
         * out, hangs below the seat point rather than sitting on it, and is let go in place, falling.
         * It is what makes a player <em>constrained</em>.
         */
        default boolean isCaptor() {
            return false;
        }

        /** Server: the player a {@linkplain #isCaptor captor} holds, or -1. */
        default int heldPlayer() {
            return -1;
        }

        /**
         * How far from its captor a captive can be and still be the one it holds; further off, they were
         * moved away by something else (a teleport command) and are free.
         */
        double CAPTIVE_RANGE = 32.0;

        /** Whether {@code (x, y, z)} is out of {@code captor}'s {@link #CAPTIVE_RANGE}. */
        static boolean isBeyond(Rideable captor, double x, double y, double z) {
            return captor.seatPosition(0, new Vector3d()).distanceSquared(x, y, z) > CAPTIVE_RANGE * CAPTIVE_RANGE;
        }

        /** The seat of {@code vehicle} whose replicated token names player {@code playerId}, or -1. */
        static int seatNaming(Rideable vehicle, int playerId) {
            if (playerId < 0) {
                return -1;
            }
            for (int seat = 0; seat < vehicle.seatCount(); seat++) {
                if (SeatToken.playerId(vehicle.seatToken(seat)) == playerId) {
                    return seat;
                }
            }
            return -1;
        }
    }

    /**
     * Wire form of who sits in a replicated seat: {@code "-"} empty, {@code "p<playerId>"} a player,
     * {@code "e<networkId>"} a replicated entity (a mob).
     */
    public static final class SeatToken {

        public static final String EMPTY = "-";
        public static final int NONE = -1;

        private SeatToken() {
            throw new UnsupportedOperationException("Utility class");
        }

        public static String player(int playerId) {
            return "p" + playerId;
        }

        public static String entity(int networkId) {
            return "e" + networkId;
        }

        /** The player id in {@code token}, or {@link #NONE}. */
        public static int playerId(String token) {
            return idWithPrefix(token, 'p');
        }

        /** The entity network id in {@code token}, or {@link #NONE}. */
        public static int entityId(String token) {
            return idWithPrefix(token, 'e');
        }

        private static int idWithPrefix(String token, char prefix) {
            if (token == null || token.length() < 2 || token.charAt(0) != prefix) {
                return NONE;
            }
            try {
                return Integer.parseInt(token.substring(1));
            } catch (NumberFormatException e) {
                return NONE;
            }
        }
    }

    /**
     * How hard each oar is pulling, -1..1 (negative backs water). One value drives both the boat's
     * motion ({@link DinghyPhysics}) and the oar animation ({@link OarStroke}), so what the rower sees
     * is what moves the boat.
     *
     * <p>Steering is physically correct: the boat turns AWAY from the harder-pulling oar, so a right
     * turn works the left oar. Keys are on/off, so the key combo picks how hard to turn:
     * <pre>
     *   W        L 1    R 1        S        L -1    R -1
     *   W+D      L 1    R 0.5      S+D      L -0.5  R -1
     *   D        L 1    R 0        (A mirrors D)
     * </pre>
     * Backing water turns the bow the same way as pulling, so D always swings the bow right.
     */
    public static record OarInput(float left, float right) {

        public static final OarInput IDLE = new OarInput(0f, 0f);

        /** The inner oar's share of a gentle (drive + turn) stroke. */
        static final float GENTLE_INNER = 0.5f;

        public OarInput {
            left = clamp(left);
            right = clamp(right);
        }

        public static OarInput fromKeys(boolean forward, boolean backward, boolean turnLeft, boolean turnRight) {
            int drive = (forward ? 1 : 0) - (backward ? 1 : 0);
            int turn = (turnRight ? 1 : 0) - (turnLeft ? 1 : 0);
            if (drive == 0 && turn == 0) {
                return IDLE;
            }
            if (drive == 0) {
                // Hard turn: only the outer oar pulls.
                return turn > 0 ? new OarInput(1f, 0f) : new OarInput(0f, 1f);
            }
            float full = drive;
            float inner = drive * GENTLE_INNER;
            if (turn == 0) {
                return new OarInput(full, full);
            }
            // Pulling: the right turn works the left oar. Backing: the right turn backs the right oar.
            boolean leftWorks = (turn > 0) == (drive > 0);
            return leftWorks ? new OarInput(full, inner) : new OarInput(inner, full);
        }

        public boolean isIdle() {
            return left == 0f && right == 0f;
        }

        /** Forward drive, -1..1: the mean of both strokes. */
        public float thrust() {
            return (left + right) * 0.5f;
        }

        /**
         * Turn toward the bow's right, -1..1: the left side driven forward harder than the right.
         * Holds for backing too (backing the right oar harder drives the right side astern).
         */
        public float turnRight() {
            return left - right;
        }

        /** Wire form: each oar in half steps, packed into one byte per oar. */
        public byte encodeLeft() {
            return (byte) Math.round(left * 2f);
        }

        public byte encodeRight() {
            return (byte) Math.round(right * 2f);
        }

        public static OarInput decode(byte left, byte right) {
            return new OarInput(left / 2f, right / 2f);
        }

        private static float clamp(float v) {
            return Float.isNaN(v) ? 0f : Math.max(-1f, Math.min(1f, v));
        }
    }

    /**
     * Client-side rowing animation for a dinghy's two oars, driven by the replicated
     * {@link OarInput}. Each oar runs its own stroke cycle at a rate proportional to how hard it is
     * pulling, so a gentle turn visibly rows the inner oar slower and a hard turn rows one oar only.
     *
     * <p>One cycle, by phase {@code φ} (pulling advances φ, backing water runs it backwards):
     * <ul>
     *   <li>sweep (about the oarlock's vertical axis) = {@code SWEEP · cos φ} — catch at the bow
     *       (φ = 0), finish at the stern (φ = π);</li>
     *   <li>dip (about the oar's long-axis normal) = {@code DIP · sin φ} — the blade is buried on the
     *       drive (0..π) and feathered clear on the recovery (π..2π).</li>
     * </ul>
     * With no input the stroke fades out to the model's rest pose instead of snapping.
     */
    public static final class OarStroke {

        /** Half the fore-aft swing of the blade, degrees. */
        static final float SWEEP_DEG = 30f;
        /** How far the blade dips on the drive / lifts on the recovery, degrees. */
        static final float DIP_DEG = 10f;
        /** Stroke rate at full power, radians per second (~1.1 s per stroke). */
        static final float ROW_RATE = (float) (2.0 * Math.PI / 1.1);
        /** How fast a stroke fades in/out when an oar starts/stops, per second. */
        static final float FADE_RATE = 4f;
        /** How fast equal-power oars pull back into step, per second. */
        static final float SYNC_RATE = 3f;

        public static final String LEFT_OAR_PART = "oar_l";
        public static final String RIGHT_OAR_PART = "oar_r";

        private final Oar left = new Oar(-1f);
        private final Oar right = new Oar(1f);

        public void update(OarInput input, float dt) {
            left.update(input.left(), dt);
            right.update(input.right(), dt);
            // Straight rowing: two rowers' worth of oars fall back into step after a turn.
            if (input.left() != 0f && input.left() == input.right()) {
                float diff = wrap(right.phase - left.phase);
                float pull = Math.min(1f, SYNC_RATE * dt) * 0.5f;
                left.phase += diff * pull;
                right.phase -= diff * pull;
            }
        }

        /** Extra Euler degrees for {@code partName}, or null when it is not an oar. */
        public Vector3f extraRotationDeg(String partName) {
            if (LEFT_OAR_PART.equals(partName)) {
                return left.rotation();
            }
            if (RIGHT_OAR_PART.equals(partName)) {
                return right.rotation();
            }
            return null;
        }

        float leftPhase() { return left.phase; }
        float rightPhase() { return right.phase; }
        float leftAmount() { return left.amount; }

        private static float wrap(float a) {
            double twoPi = 2.0 * Math.PI;
            double w = (a + Math.PI) % twoPi;
            if (w < 0) {
                w += twoPi;
            }
            return (float) (w - Math.PI);
        }

        private static final class Oar {
            /** +1 for the right oar (extends along +X), -1 for the mirrored left oar. */
            private final float side;
            private float phase;
            private float amount;
            private final Vector3f rotation = new Vector3f();

            Oar(float side) {
                this.side = side;
            }

            void update(float power, float dt) {
                phase = wrap(phase + power * ROW_RATE * dt);
                float target = power != 0f ? 1f : 0f;
                float step = FADE_RATE * dt;
                amount = amount < target ? Math.min(target, amount + step) : Math.max(target, amount - step);
            }

            Vector3f rotation() {
                if (amount <= 0f) {
                    return null;
                }
                // A +Y turn swings a +X oar's blade toward the bow (-Z); a -Z turn dips it.
                float sweep = SWEEP_DEG * (float) Math.cos(phase) * amount;
                float dip = DIP_DEG * (float) Math.sin(phase) * amount;
                return rotation.set(0f, side * sweep, -side * dip);
            }
        }
    }

    /**
     * A two-seat rowing boat ({@code SB_Dinghy.sbe}). Seat 0 is the rower's thwart beside the
     * oarlocks — only a player there can row; seat 1 is the stern seat, for a second player or a mob
     * that bumps into the boat.
     *
     * <p>Authority: the server owns the boat and its seats. While a player rows it, that player's
     * client simulates the boat ({@link DinghyPhysics}) and reports where it is, the same way players
     * report their own movement; otherwise the server simulates it (drifting, settling on the bank).
     * Seats and the oars cross the wire as this entity's visual state ({@link #networkVisualState}),
     * so every client rows the oars and places the riders the same way.
     *
     * <p>Model space: the bow points to -Z at yaw 0, so the boat's forward is {@code (-sin yaw, -cos yaw)}.
     */
    public static class Dinghy extends Entity implements Rideable {

        public static final int DRIVER_SEAT = 0;
        public static final int PASSENGER_SEAT = 1;
        /** Bench tops in model space: the thwart and the stern seat (from SB_Dinghy's mesh). */
        private static final float[][] SEATS = {{0f, 0.406f, -0.25f}, {0f, 0.406f, 0.84f}};

        /** The entity type's maxHealth is the hit count. */
        public static final int HITS_TO_BREAK = (int) EntityType.DINGHY.getMaxHealth();
        /** Hits closer together than this count once (a held swing, a lagged double packet). */
        private static final float HIT_COOLDOWN = 0.25f;

        /** Hull extents in model space, for hit tests: beam, gunwale height, stem to transom. */
        private static final float HIT_HALF_BEAM = 0.75f;
        private static final float HIT_TOP = 0.65f;
        private static final float HIT_BOW_Z = -1.9f;
        private static final float HIT_STERN_Z = 1.25f;

        private OarInput oars = OarInput.IDLE;
        private int hits;
        private float sinceHit = HIT_COOLDOWN;

        /** Server: where the boat was last tick, and how fast it has been moving, whoever moves it. */
        private final Vector3d lastPosition = new Vector3d();
        private float speedOverWater;
        /** Share of a tick's own speed in {@link #speedOverWater}: a rowed boat moves in steps, as its reports arrive. */
        private static final float SPEED_SMOOTHING = 0.2f;

        /** Server: who sits where — a player id, or a seated entity. */
        private final int[] seatPlayer = {-1, -1};
        private final Entity[] seatEntity = new Entity[2];
        /** Client shadow: the replicated seat tokens ({@link SeatToken}) awaiting resolution. */
        private final String[] seatTokens = {SeatToken.EMPTY, SeatToken.EMPTY};

        private final OarStroke stroke = new OarStroke();
        private boolean locallyControlled;

        public Dinghy(World world, Vector3dc position, float yawDeg) {
            super(world, position);
            this.width = EntityType.DINGHY.getWidth();
            this.length = EntityType.DINGHY.getLength();
            this.height = EntityType.DINGHY.getHeight();
            this.maxHealth = HITS_TO_BREAK;
            this.health = HITS_TO_BREAK;
            this.rotation.y = yawDeg;
            this.lastPosition.set(position);
        }

        // ─── Simulation ──────────────────────────────────────────────────────────

        @Override
        public void update(float deltaTime) {
            age += deltaTime;
            sinceHit += deltaTime;
            // A rowing player's client moves the boat; the server only simulates it unmanned.
            if (driverPlayerId() < 0) {
                oars = OarInput.IDLE;
                DinghyPhysics.step(world, this, OarInput.IDLE, 1f, deltaTime);
            }
            if (deltaTime > 0f) {
                float moved = (float) Math.hypot(position.x - lastPosition.x, position.z - lastPosition.z);
                speedOverWater += (moved / deltaTime - speedOverWater) * SPEED_SMOOTHING;
                lastPosition.set(position);
            }
        }

        /** Server: how fast the boat is moving level, in blocks per second, rowed or adrift. */
        public float speedOverWater() {
            return speedOverWater;
        }

        /**
         * Client: one predicted rowing step of the boat the local player is driving, at the rower's
         * {@link DinghyPhysics#rowingPower}.
         */
        public void stepLocal(OarInput input, float rowingPower, float deltaTime) {
            oars = input;
            DinghyPhysics.step(world, this, input, rowingPower, deltaTime);
            stroke.update(input, deltaTime);
        }

        /** Server: the rowing player's client reports where the boat is now. */
        public void applyDriverMove(double x, double y, double z, float yawDeg, OarInput input) {
            position.set(x, y, z);
            rotation.y = yawDeg;
            oars = input;
        }

        @Override
        public boolean isSelfPropelled() {
            return true; // DinghyPhysics runs inside update()
        }

        @Override
        public boolean isLocallyControlled() {
            return locallyControlled;
        }

        /** Client: take the boat off the interpolator while the local player rows it (and back). */
        public void setLocallyControlled(boolean locallyControlled) {
            this.locallyControlled = locallyControlled;
            if (!locallyControlled && getInterpolator() != null) {
                getInterpolator().seed(position.x, position.y, position.z, rotation.y, 0f);
            }
        }

        public OarInput getOars() {
            return oars;
        }

        public OarStroke getStroke() {
            return stroke;
        }

        // ─── Seats ───────────────────────────────────────────────────────────────

        @Override
        public int seatCount() {
            return SEATS.length;
        }

        @Override
        public Vector3d seatPosition(int seat, Vector3d dest) {
            float[] s = SEATS[seat];
            Vector3f offset = rotateY(s[0], s[1], s[2], rotation.y, new Vector3f());
            return dest.set(position).add(offset.x, offset.y, offset.z);
        }

        /** Both riders face the bow: the oar handles sit just bow-ward of the thwart. */
        @Override
        public float seatYaw(int seat) {
            return rotation.y;
        }

        /** {@code (x, y, z)} turned by Ry({@code yawDeg}), as the renderer's base matrix does; -yaw undoes it. */
        static Vector3f rotateY(float x, float y, float z, float yawDeg, Vector3f dest) {
            double yawRad = Math.toRadians(yawDeg);
            float cos = (float) Math.cos(yawRad);
            float sin = (float) Math.sin(yawRad);
            return dest.set(x * cos + z * sin, y, -x * sin + z * cos);
        }

        /** Server: seats player {@code playerId}, rower's seat first; the seat taken, or -1 when full. */
        public int boardPlayer(int playerId) {
            int current = seatOfPlayer(playerId);
            if (current >= 0) {
                return current;
            }
            for (int seat = 0; seat < SEATS.length; seat++) {
                if (isSeatFree(seat)) {
                    seatPlayer[seat] = playerId;
                    return seat;
                }
            }
            return -1;
        }

        /** Server: seats a mob on the stern seat — the oars are for players. False when taken. */
        public boolean boardMob(Entity mob) {
            if (!isSeatFree(PASSENGER_SEAT) || mob.isRiding()) {
                return false;
            }
            seatEntity[PASSENGER_SEAT] = mob;
            mob.setVehicle(this, PASSENGER_SEAT);
            return true;
        }

        /** Server: frees whatever seat player {@code playerId} holds. */
        public void dismountPlayer(int playerId) {
            int seat = seatOfPlayer(playerId);
            if (seat >= 0) {
                seatPlayer[seat] = -1;
                if (seat == DRIVER_SEAT) {
                    oars = OarInput.IDLE;
                }
            }
        }

        /** Server: stands every rider up (the boat broke or unloaded); mobs climb out over the side. */
        public void dismountAll() {
            seatPlayer[0] = seatPlayer[1] = -1;
            for (int seat = 0; seat < seatEntity.length; seat++) {
                Entity rider = seatedEntity(seat);
                if (rider != null) {
                    rider.setVehicle(null, -1);
                    rider.setPosition(position.x, position.y + 0.6, position.z);
                }
                seatEntity[seat] = null;
            }
            oars = OarInput.IDLE;
        }

        public boolean isSeatFree(int seat) {
            return seatPlayer[seat] < 0 && seatedEntity(seat) == null;
        }

        /** The mob in {@code seat}, or null — its claim lapses once it dies or is carried off. */
        private Entity seatedEntity(int seat) {
            Entity e = seatEntity[seat];
            return e != null && e.isAlive() && e.getVehicle() == this ? e : null;
        }

        public int seatOfPlayer(int playerId) {
            for (int seat = 0; seat < seatPlayer.length; seat++) {
                if (playerId >= 0 && seatPlayer[seat] == playerId) {
                    return seat;
                }
            }
            return -1;
        }

        /** Server: whether a player is in any of its seats. */
        public boolean carriesPlayer() {
            return seatPlayer[DRIVER_SEAT] >= 0 || seatPlayer[PASSENGER_SEAT] >= 0;
        }

        public int driverPlayerId() {
            return seatPlayer[DRIVER_SEAT];
        }

        /** Client shadow: the replicated token for {@code seat} ({@link SeatToken}). */
        public String seatToken(int seat) {
            return seatTokens[seat];
        }

        // ─── Breaking ────────────────────────────────────────────────────────────

        /** Server: one hit; true when this one breaks the boat. */
        public boolean hit() {
            if (sinceHit < HIT_COOLDOWN) {
                return false;
            }
            sinceHit = 0f;
            hits++;
            health = Math.max(0f, HITS_TO_BREAK - hits);
            return hits >= HITS_TO_BREAK;
        }

        public void setHits(int hits) {
            this.hits = Math.max(0, Math.min(HITS_TO_BREAK - 1, hits));
            this.health = HITS_TO_BREAK - this.hits;
        }

        /**
         * Distance along the ray to the hull, or {@link Float#MAX_VALUE} on a miss: a slab test in
         * the boat's own frame, so the long hull is hit where it is drawn whatever its heading.
         */
        public float rayIntersect(Vector3dc origin, Vector3f dir) {
            // Inverse of Ry(yaw): into model space (the offset from the hull taken in double, then local floats).
            Vector3f lo = rotateY((float) (origin.x() - position.x), (float) (origin.y() - position.y),
                    (float) (origin.z() - position.z), -rotation.y, new Vector3f());
            Vector3f ld = rotateY(dir.x, dir.y, dir.z, -rotation.y, new Vector3f());
            float[] o = {lo.x, lo.y, lo.z};
            float[] d = {ld.x, ld.y, ld.z};
            float[] min = {-HIT_HALF_BEAM, -0.15f, HIT_BOW_Z};
            float[] max = {HIT_HALF_BEAM, HIT_TOP, HIT_STERN_Z};
            float tNear = 0f, tFar = Float.MAX_VALUE;
            for (int axis = 0; axis < 3; axis++) {
                if (Math.abs(d[axis]) < 1.0e-6f) {
                    if (o[axis] < min[axis] || o[axis] > max[axis]) {
                        return Float.MAX_VALUE;
                    }
                    continue;
                }
                float t1 = (min[axis] - o[axis]) / d[axis];
                float t2 = (max[axis] - o[axis]) / d[axis];
                tNear = Math.max(tNear, Math.min(t1, t2));
                tFar = Math.min(tFar, Math.max(t1, t2));
                if (tNear > tFar) {
                    return Float.MAX_VALUE;
                }
            }
            return tNear;
        }

        // ─── Entity plumbing ─────────────────────────────────────────────────────

        @Override
        public EntityType getType() {
            return EntityType.DINGHY;
        }

        // ─── Replication: "<left>,<right>;<seat0>;<seat1>" ───────────────────────

        @Override
        public String networkVisualState() {
            StringBuilder sb = new StringBuilder(24)
                    .append(oars.encodeLeft()).append(',').append(oars.encodeRight());
            for (int seat = 0; seat < SEATS.length; seat++) {
                Entity mob = seatedEntity(seat);
                sb.append(';');
                if (seatPlayer[seat] >= 0) {
                    sb.append(SeatToken.player(seatPlayer[seat]));
                } else if (mob != null && mob.getNetworkId() >= 0) {
                    sb.append(SeatToken.entity(mob.getNetworkId()));
                } else {
                    sb.append(SeatToken.EMPTY);
                }
            }
            return sb.toString();
        }

        @Override
        public void applyNetworkState(String state) {
            if (state == null) {
                return;
            }
            String[] parts = state.split(";", -1);
            String[] oarParts = parts[0].split(",", -1);
            if (oarParts.length == 2 && !locallyControlled) {
                try {
                    oars = OarInput.decode(Byte.parseByte(oarParts[0].trim()), Byte.parseByte(oarParts[1].trim()));
                } catch (NumberFormatException ignored) {
                    oars = OarInput.IDLE;
                }
            }
            for (int seat = 0; seat < SEATS.length; seat++) {
                seatTokens[seat] = seat + 1 < parts.length ? parts[seat + 1] : SeatToken.EMPTY;
            }
        }

        /** Shadows skip {@link #update}: row the oars from the replicated input. */
        @Override
        public void updateClientVisuals(float deltaTime) {
            age += deltaTime;
            if (!locallyControlled) {
                stroke.update(oars, deltaTime);
            }
        }
    }

    /**
     * One tick of dinghy motion, shared by the server (an undriven or mob-crewed boat) and the
     * rowing client (its own boat, predicted). The oars are the only engine: thrust is their mean
     * pull, yaw their difference ({@link OarInput}), and the rower's strength sets how hard that
     * pull drives the hull ({@link #rowingPower}). Afloat, a spring holds the hull at
     * {@link #WATERLINE}; aground, gravity and heavy friction leave only a slow crawl.
     *
     * <p>Block collision uses a square footprint (the hull's beam) so it does not change with the
     * boat's heading — the bow may overhang a bank slightly, but the boat never wedges on turning.
     */
    public static final class DinghyPhysics {

        /** Model height (above the entity position) that sits at the water surface. Just under the floorboards' top. */
        static final float WATERLINE = 0.1f;
        /** Forward acceleration at full pull, blocks/s². With {@link #WATER_DRAG} it tops out near 5 b/s. */
        static final float ACCEL = 6.5f;
        static final float WATER_DRAG = 1.3f;
        static final float LAND_DRAG = 6.0f;
        /** Thrust and turn rate on land, as a share of afloat. */
        static final float LAND_FACTOR = 0.15f;
        /** Share of {@link #ACCEL} gained (or lost) per point of STR above (below) 10. */
        static final float POWER_PER_STR = 0.05f;
        /** Rowing power cap, so a mighty rower cannot plane the boat. (STR 1 still rows at 0.55.) */
        static final float MAX_POWER = 2.0f;
        /** Turn rate at full differential pull, degrees per second. */
        static final float TURN_RATE = 75f;
        static final float BUOY_SPRING = 35f;
        static final float BUOY_DAMPING = 7f;
        /** A boat out of the water falls slower than a body (35) — it is light and broad. */
        static final float GRAVITY = -20f;
        /** The square collision footprint and hull height: {@link EntityType#DINGHY}'s box. */
        static final float HALF_BEAM = EntityType.DINGHY.getWidth() / 2f;
        static final float HULL_HEIGHT = EntityType.DINGHY.getHeight();
        private static final float EPS = 1.0e-3f;

        private DinghyPhysics() {
            throw new UnsupportedOperationException("Utility class");
        }

        /**
         * Thrust multiplier for a rower with this STR score: 1 at STR 10, {@link #POWER_PER_STR} per
         * point either side, capped at {@link #MAX_POWER}. Drag is linear, so
         * top speed scales the same way (STR 20 rows ~7.5 b/s against ~5 at STR 10).
         */
        public static float rowingPower(int strength) {
            float power = 1f + POWER_PER_STR * (strength - 10);
            return Math.min(MAX_POWER, power);
        }

        public static void step(World world, Dinghy boat, OarInput oars, float power, float dt) {
            if (world == null || dt <= 0f) {
                return;
            }
            Vector3d pos = boat.getPosition();
            Vector3f vel = boat.getVelocity();

            double surface = waterSurfaceY(world, pos.x, pos.y, pos.z);
            boolean afloat = !Double.isNaN(surface) && surface - WATERLINE > pos.y - 0.5;
            boat.setSubmersion(afloat ? 1f : 0f);
            float authority = afloat ? 1f : (boat.isOnGround() ? LAND_FACTOR : 0f);

            float yaw = boat.getYaw() - oars.turnRight() * TURN_RATE * authority * dt;
            boat.setYaw(yaw);
            Vector3f bow = com.openmason.engine.model.ModelFacing.forward(yaw, new Vector3f());
            float fx = bow.x;
            float fz = bow.z;
            float push = oars.thrust() * ACCEL * power * authority * dt;
            vel.x += fx * push;
            vel.z += fz * push;

            float drag = (float) Math.exp(-(afloat ? WATER_DRAG : LAND_DRAG) * dt);
            vel.x *= drag;
            vel.z *= drag;

            if (afloat) {
                double target = surface - WATERLINE;
                vel.y += (float) (((target - pos.y) * BUOY_SPRING - vel.y * BUOY_DAMPING) * dt);
                WaterFlowPhysics.applyWaterFlowForce(world, pos, vel, dt, HALF_BEAM * 2f, HULL_HEIGHT);
            } else {
                vel.y += GRAVITY * dt;
            }

            boat.setOnGround(false);
            moveX(world, pos, vel, dt);
            moveZ(world, pos, vel, dt);
            moveY(world, boat, pos, vel, dt);

            boat.setPosition(pos);
            boat.setVelocity(vel);
        }

        /**
         * Y of the water surface in the column at (x, z) near a hull at {@code y}, or NaN when there
         * is no water there. A hull dragged fully under rises toward a surface up to two blocks up.
         */
        static double waterSurfaceY(World world, double x, double y, double z) {
            double feet = y - 1.0;
            float span = 3f;
            float fraction = WaterSubmersion.fractionAt(world, x, feet, z, span);
            if (fraction <= 0f) {
                return Double.NaN;
            }
            return feet + fraction * span;
        }

        private static void moveX(World world, Vector3d pos, Vector3f vel, float dt) {
            double nx = pos.x + vel.x * dt;
            if (blocked(world, nx, pos.y, pos.z)) {
                vel.x = 0f;
            } else {
                pos.x = nx;
            }
        }

        private static void moveZ(World world, Vector3d pos, Vector3f vel, float dt) {
            double nz = pos.z + vel.z * dt;
            if (blocked(world, pos.x, pos.y, nz)) {
                vel.z = 0f;
            } else {
                pos.z = nz;
            }
        }

        private static void moveY(World world, Dinghy boat, Vector3d pos, Vector3f vel, float dt) {
            double ny = pos.y + vel.y * dt;
            if (vel.y < 0f) {
                double floor = floorTop(world, pos.x, ny, pos.y, pos.z);
                if (!Double.isNaN(floor)) {
                    pos.y = floor + EPS;
                    vel.y = 0f;
                    boat.setOnGround(true);
                    return;
                }
            } else if (vel.y > 0f && blocked(world, pos.x, ny, pos.z)) {
                vel.y = 0f;
                return;
            }
            pos.y = ny;
        }

        /** True when a hull footprint at (x, y, z) overlaps solid collision. */
        static boolean blocked(World world, double x, double y, double z) {
            double minX = x - HALF_BEAM, maxX = x + HALF_BEAM;
            double minZ = z - HALF_BEAM, maxZ = z + HALF_BEAM;
            double minY = y + EPS, maxY = y + HULL_HEIGHT;
            for (long bx = (long) Math.floor(minX); bx <= (long) Math.floor(maxX - EPS); bx++) {
                for (long bz = (long) Math.floor(minZ); bz <= (long) Math.floor(maxZ - EPS); bz++) {
                    for (long by = (long) Math.floor(minY); by <= (long) Math.floor(maxY); by++) {
                        float h = BlockShape.collisionHeight(world, bx, by, bz, minX, minZ, maxX, maxZ);
                        if (h > 0f && minY < by + h && maxY > by) {
                            return true;
                        }
                    }
                }
            }
            return false;
        }

        /** Highest solid top in [newY, oldY] under the footprint, or NaN when the drop is clear. */
        private static double floorTop(World world, double x, double newY, double oldY, double z) {
            double minX = x - HALF_BEAM, maxX = x + HALF_BEAM;
            double minZ = z - HALF_BEAM, maxZ = z + HALF_BEAM;
            double best = Double.NaN;
            for (int bx = (int) Math.floor(minX); bx <= (int) Math.floor(maxX - EPS); bx++) {
                for (int bz = (int) Math.floor(minZ); bz <= (int) Math.floor(maxZ - EPS); bz++) {
                    for (int by = (int) Math.floor(newY); by <= (int) Math.floor(oldY); by++) {
                        float h = BlockShape.collisionHeight(world, bx, by, bz,
                            (float) minX, (float) minZ, (float) maxX, (float) maxZ);
                        double top = by + h;
                        if (h > 0f && top >= newY && top <= oldY + EPS && (Double.isNaN(best) || top > best)) {
                            best = top;
                        }
                    }
                }
            }
            return best;
        }
    }

    /**
     * Per-tick seat bookkeeping, run by the EntityManager after every entity has moved:
     * <ul>
     *   <li><b>Server</b> — a mob that bumps into a dinghy with a free stern seat climbs in;</li>
     *   <li><b>Client</b> — the replicated seat tokens are bound to the shadows they name (mob
     *       shadows, remote players), and unbound when they leave;</li>
     *   <li><b>Both</b> — every seated entity is carried to its seat and faces the way it does.</li>
     * </ul>
     * The local player is not an entity; {@link PlayerRiding} seats it.
     */
    public static final class RiderSystem {

        /**
         * How far below the bench top a seated player's position (its feet) sits: on the dinghy's
         * floorboards (bench 0.406, floor 0.125). The sitting clip drops the hips to match.
         */
        public static final float PLAYER_SIT_DROP = 0.28f;

        /** A seated rider's velocity (setVelocity copies it). */
        private static final Vector3f AT_REST = new Vector3f();

        private RiderSystem() {
            throw new UnsupportedOperationException("Utility class");
        }

        /** Server tick: mobs bumping into a boat board it, then riders are seated. */
        public static void updateServer(List<Entity> entities) {
            for (Entity e : entities) {
                if (e instanceof Dinghy boat && boat.isAlive() && !boat.isNetworkShadow()
                        && boat.isSeatFree(Dinghy.PASSENGER_SEAT)) {
                    boardBumpingMob(boat, entities);
                }
            }
            placeRiders(entities);
        }

        /**
         * Client tick: bind the shadows named by each vehicle's seat tokens, then seat them.
         * {@code entityByNetworkId} resolves a replicated entity's shadow; {@code localPlayerId}
         * is skipped (the local player seats itself).
         */
        public static void updateClient(List<Entity> entities, IntFunction<Entity> entityByNetworkId,
                                        int localPlayerId) {
            for (Entity e : entities) {
                if (e.getVehicle() != null && !stillNamedBy(e.getVehicle(), e)) {
                    e.setVehicle(null, -1);
                }
            }
            for (Entity e : entities) {
                if (!(e instanceof Rideable vehicle) || !vehicle.isAlive()) {
                    continue;
                }
                for (int seat = 0; seat < vehicle.seatCount(); seat++) {
                    Entity rider = resolve(vehicle.seatToken(seat), entities, entityByNetworkId, localPlayerId);
                    if (rider != null && rider.getVehicle() != vehicle) {
                        rider.setVehicle(vehicle, seat);
                    }
                }
            }
            placeRiders(entities);
        }

        /** Carries every seated entity to its seat; stands up riders of a vanished vehicle. */
        static void placeRiders(List<Entity> entities) {
            Vector3d seatPos = new Vector3d();
            for (Entity rider : entities) {
                Rideable vehicle = rider.getVehicle();
                if (vehicle == null) {
                    continue;
                }
                if (!vehicle.isAlive() || !rider.isAlive()) {
                    rider.setVehicle(null, -1);
                    continue;
                }
                int seat = rider.getSeatIndex();
                vehicle.seatPosition(seat, seatPos);
                rider.setPosition(seatPos.x, seatPos.y + seatOffset(vehicle, rider), seatPos.z);
                rider.setVelocity(AT_REST);
                if (!(rider instanceof RemotePlayer)) {
                    // A player's yaw is its look; its figure takes the body facing from the seat.
                    rider.setYaw(riderYaw(rider, vehicle.seatYaw(seat)));
                }
            }
        }

        /**
         * Vertical offset from the seat point to a rider's position. On a bench players sit and mobs
         * stand; in a captor's grip both hang below it by their own height.
         */
        static float seatOffset(Rideable vehicle, Entity rider) {
            if (rider instanceof RemotePlayer) {
                return playerOffset(vehicle);
            }
            // A mob's position is its hip, a leg above its feet.
            float feetToPosition = rider instanceof LivingEntity living ? living.getLegHeight() : 0f;
            return vehicle.isCaptor() ? feetToPosition - rider.getHeight() : feetToPosition;
        }

        /** Vertical offset from {@code vehicle}'s seat point to a player's feet. */
        static float playerOffset(Rideable vehicle) {
            return vehicle.isCaptor() ? -PlayerConstants.PLAYER_HEIGHT : -PLAYER_SIT_DROP;
        }

        /**
         * Entity yaw that faces a rider the seat's way: the boat and every rider are models facing -Z
         * (the model standard), so a rider sits at the seat's own yaw.
         */
        static float riderYaw(Entity rider, float seatYaw) {
            return seatYaw;
        }

        private static void boardBumpingMob(Dinghy boat, List<Entity> entities) {
            Entity.BoundingBox hull = boat.getBoundingBox();
            for (Entity e : entities) {
                if (!(e instanceof LivingEntity mob) || e instanceof RemotePlayer || !mob.isAlive()
                        || mob.isRiding() || mob.isNetworkShadow() || mob.getAI() == null || mob.isAquatic()) {
                    continue;
                }
                if (overlaps(hull, mob.getBoundingBox()) && boat.boardMob(mob)) {
                    mob.getAI().setState(MobBehaviorState.IDLE);
                    return;
                }
            }
        }

        private static boolean overlaps(Entity.BoundingBox a, Entity.BoundingBox b) {
            return a.minX < b.maxX && a.maxX > b.minX
                    && a.minY < b.maxY && a.maxY > b.minY
                    && a.minZ < b.maxZ && a.maxZ > b.minZ;
        }

        private static boolean stillNamedBy(Rideable vehicle, Entity rider) {
            int seat = rider.getSeatIndex();
            if (!vehicle.isAlive() || seat < 0 || seat >= vehicle.seatCount()) {
                return false;
            }
            String token = vehicle.seatToken(seat);
            if (rider instanceof RemotePlayer rp) {
                return SeatToken.playerId(token) == rp.getPlayerId();
            }
            return SeatToken.entityId(token) == rider.getNetworkId();
        }

        private static Entity resolve(String token, List<Entity> entities,
                                      IntFunction<Entity> entityByNetworkId, int localPlayerId) {
            int entityId = SeatToken.entityId(token);
            if (entityId != SeatToken.NONE) {
                return entityByNetworkId.apply(entityId);
            }
            int playerId = SeatToken.playerId(token);
            if (playerId == SeatToken.NONE || playerId == localPlayerId) {
                return null;
            }
            for (Entity e : entities) {
                if (e instanceof RemotePlayer rp && rp.getPlayerId() == playerId
                        && !(e instanceof IllusionDecoy)) {
                    return rp;
                }
            }
            return null;
        }
    }

    /**
     * The local player's side of riding. Boarding is the server's call: a right-click asks for a
     * seat, and the player sits once the boat's replicated seats name it. While seated the player
     * is carried to the seat every tick instead of running its own physics; in the rower's seat its
     * WASD becomes {@link OarInput}, the boat is simulated here (like the player's own body) and
     * reported to the server at the player-state rate.
     *
     * <p>Getting out is predicted: the player stands up at once and the stale seat token that may
     * still name it for a moment is ignored.
     *
     * <p>A {@linkplain Rideable#isCaptor() captor} asks nobody: once its seat names the player they hang
     * from it, whatever they were doing, until the seat names them no more or the captor is gone. They
     * are let go where they are, falling.
     */
    public static final class PlayerRiding {

        /** A board request the server has not answered within this long is dropped. */
        private static final float BOARD_TIMEOUT = 1.5f;
        /** How long a just-left boat's seat may still name the player before it is believed again. */
        private static final float LEAVE_GRACE = 1.5f;
        /** Rower's report period — the player-state rate. */
        private static final float SEND_PERIOD = 0.05f;
        /** Once the ground has streamed in, how long a saved seat waits for its boat to replicate. */
        private static final float RESUME_TIMEOUT = 5f;
        /** How far the boat may lie from where the save had it (it drifts while unmanned). */
        private static final float RESUME_RADIUS = 2f;
        /** How much lower the eyes are seated than standing (the sitting clip's hip drop). */
        public static final float EYE_DROP = 0.6f;

        private Dinghy boat;
        private int seat = -1;
        private Dinghy pending;
        private float pendingAge;
        private Dinghy leftBoat;
        private float leftAge;
        private OarInput input = OarInput.IDLE;
        private float sendTimer;
        /** A loaded save's boat position, until that boat is found (or given up on). */
        private Vector3d resumeAt;
        private float resumeAge;
        /** The pending board request is the saved seat's: hold still until it is answered. */
        private boolean resumedBoard;
        /** What holds the player against their will, or null. */
        private Rideable captor;
        /** The captor they got away from before its seat stopped naming them (death, a teleport). */
        private Rideable escapedFrom;
        private float escapedAge;

        /** Seated in a boat. */
        public boolean isRiding() {
            return boat != null;
        }

        /** Held in something's talons: the one source of truth for the local player being constrained. */
        public boolean isCaptive() {
            return captor != null;
        }

        public Dinghy getVehicle() {
            return boat;
        }

        /** Body facing (model space) while seated or held. */
        public float seatYaw() {
            if (captor != null) {
                return captor.seatYaw(0);
            }
            return boat != null ? boat.seatYaw(seat) : 0f;
        }

        /** Ask the server for a seat in {@code dinghy}. */
        public void requestBoard(Dinghy dinghy) {
            if (boat != null || captor != null || dinghy == null || dinghy.getNetworkId() < 0) {
                return;
            }
            pending = dinghy;
            pendingAge = 0f;
            MultiplayerSession.sendVehicleAction(VehicleActionC2S.BOARD, dinghy.getNetworkId());
        }

        /**
         * The save had the player seated in the boat at {@code boatPosition} (null: on foot). Once
         * that boat replicates they ask for a seat in it as a right-click would, sitting still on
         * the saved seat meanwhile instead of dropping into the water.
         */
        public void resumeSeat(Vector3dc boatPosition) {
            resumeAt = boatPosition == null ? null : new Vector3d(boatPosition);
            resumeAge = 0f;
            resumedBoard = false;
        }

        /** This frame's oar keys (W/S drive, A/D turn). */
        public void setKeys(boolean forward, boolean backward, boolean left, boolean right) {
            input = OarInput.fromKeys(forward, backward, left, right);
        }

        /** Get out (sneak): tells the server and stands up beside the boat at once. */
        public void requestDismount(Player player) {
            if (boat == null) {
                return;
            }
            MultiplayerSession.sendVehicleAction(VehicleActionC2S.DISMOUNT, boat.getNetworkId());
            standUp(player);
        }

        /**
         * One tick, before the player's own physics. Returns true while seated or held — the caller
         * then skips gravity/collision; the player is already on its seat.
         */
        public boolean tick(Player player, float dt) {
            int me = MultiplayerSession.localPlayerId();
            EntityManager entities = Game.getEntityManager();
            if (tickHeld(player, entities != null ? entities.getAllEntities() : List.of(), me, dt)) {
                return true;
            }
            if (leftBoat != null) {
                leftAge += dt;
                if (leftAge > LEAVE_GRACE || Rideable.seatNaming(leftBoat, me) < 0) {
                    leftBoat = null;
                }
            }
            if (resumeAt != null) {
                resumeAge += dt;
                Dinghy saved = nearestDinghy(resumeAt);
                if (saved != null || resumeAge > RESUME_TIMEOUT) {
                    resumeAt = null;
                    requestBoard(saved);
                    resumedBoard = pending != null;
                }
            }
            if (pending != null) {
                pendingAge += dt;
                int s = Rideable.seatNaming(pending, me);
                if (s >= 0 && pending != leftBoat) {
                    boat = pending;
                    seat = s;
                    pending = null;
                } else if (pendingAge > BOARD_TIMEOUT || !pending.isAlive()) {
                    pending = null;
                }
            }
            if (pending == null) {
                resumedBoard = false;
            }
            if (boat == null) {
                if (resumeAt != null || resumedBoard) {
                    player.getVelocity().zero(); // still on the saved seat, waiting for the boat
                    player.setOnGround(true);
                    return true;
                }
                return false;
            }
            if (player.isDead()) {
                requestDismount(player);
                return false;
            }
            int s = Rideable.seatNaming(boat, me);
            if (!boat.isAlive() || s < 0) {
                standUp(player); // the server stood us up: the boat broke, or someone else took the seat
                return false;
            }
            seat = s;

            if (seat == Dinghy.DRIVER_SEAT) {
                if (!boat.isLocallyControlled()) {
                    boat.setLocallyControlled(true);
                }
                float power = DinghyPhysics.rowingPower(player.getCharacterStats().getStrength());
                boat.stepLocal(input, power, dt);
                sendTimer += dt;
                if (sendTimer >= SEND_PERIOD) {
                    sendTimer = 0f;
                    Vector3d p = boat.getPosition();
                    OarInput oars = boat.getOars();
                    MultiplayerSession.sendVehicleMove(new VehicleMoveC2S(boat.getNetworkId(),
                            p.x, p.y, p.z, boat.getYaw(), oars.encodeLeft(), oars.encodeRight()));
                }
            } else {
                if (boat.isLocallyControlled()) {
                    boat.setLocallyControlled(false);
                }
                // Bring the boat to this frame before sitting on it (the manager interpolates later).
                if (boat.getInterpolator() != null) {
                    boat.getInterpolator().apply(boat);
                }
            }

            Vector3d seatPos = boat.seatPosition(seat, new Vector3d());
            player.setPosition(seatPos.x, seatPos.y - RiderSystem.PLAYER_SIT_DROP, seatPos.z);
            player.getVelocity().zero();
            player.setOnGround(true);
            return true;
        }

        // ─── Held against their will ─────────────────────────────────────────────

        /**
         * Follows the captors' replicated seats: hangs the player from the one that names them, lets
         * them drop when none does. Returns whether they are held.
         */
        boolean tickHeld(Player player, List<Entity> entities, int me, float dt) {
            if (escapedFrom != null) {
                escapedAge += dt;
                if (escapedAge > LEAVE_GRACE || Rideable.seatNaming(escapedFrom, me) < 0) {
                    escapedFrom = null;
                }
            }
            Rideable holder = captorNaming(entities, me, escapedFrom);
            if (holder == null) {
                if (captor != null) {
                    drop(player);
                }
                return false;
            }
            if (captor == null) {
                if (boat != null) {
                    leaveBoat();
                }
                pending = null;
                resumeAt = null;
                captor = holder;
                player.getConstrained().onSeized(player);
            }
            captor = holder;
            // Bring the captor to this frame first (the manager interpolates later), or the player trails it.
            if (captor instanceof Entity body && body.getInterpolator() != null) {
                body.getInterpolator().apply(body);
            }
            Vector3d grip = captor.seatPosition(0, new Vector3d());
            player.setPosition(grip.x, grip.y + RiderSystem.playerOffset(captor), grip.z);
            player.getVelocity().zero();
            player.setOnGround(false);
            return true;
        }

        /**
         * The player is out of the captor's hold before its seat says so: they died, or something else
         * moved them. Its stale seat is not believed again for a moment. Nothing when they are not held.
         */
        public void escape(Player player) {
            if (captor == null) {
                return;
            }
            escapedFrom = captor;
            escapedAge = 0f;
            drop(player);
        }

        /** The player is being moved to {@code (x, y, z)}: far enough away, that ends any hold on them. */
        public void onTeleport(Player player, double x, double y, double z) {
            if (captor != null && Rideable.isBeyond(captor, x, y, z)) {
                escape(player);
            }
        }

        /** Lets the player go in place: they fall from here. */
        private void drop(Player player) {
            captor = null;
            player.getVelocity().zero();
            // A slot picked just as the talons closed was refused by the server: say which one it is.
            MultiplayerSession.sendHotbarSelect(player.getInventory().getSelectedHotbarSlotIndex());
        }

        /** The captor among {@code entities} whose seat names player {@code me}, {@code ignored} aside, or null. */
        private static Rideable captorNaming(List<Entity> entities, int me, Rideable ignored) {
            if (me < 0) {
                return null;
            }
            for (Entity e : entities) {
                if (e instanceof Rideable r && r.isCaptor() && r != ignored && r.isAlive()
                        && Rideable.seatNaming(r, me) >= 0) {
                    return r;
                }
            }
            return null;
        }

        /** Leaves the seat locally and puts the player beside the boat (or on it, when walled in). */
        private void standUp(Player player) {
            Vector3d spot = exitSpot(leaveBoat(), Game.getWorld());
            player.teleport(spot.x, spot.y, spot.z);
        }

        /** Gives the seat up locally; returns the boat left. */
        private Dinghy leaveBoat() {
            Dinghy from = boat;
            if (from.isLocallyControlled()) {
                from.setLocallyControlled(false);
            }
            boat = null;
            seat = -1;
            input = OarInput.IDLE;
            leftBoat = from;
            leftAge = 0f;
            return from;
        }

        /** Beside the hull (left, then right), else standing on it. */
        static Vector3d exitSpot(Dinghy boat, World world) {
            Vector3d base = boat.getPosition();
            for (float side : new float[]{-1.4f, 1.4f}) {
                Vector3f off = Dinghy.rotateY(side, 0.6f, 0f, boat.getYaw(), new Vector3f());
                Vector3d spot = new Vector3d(base).add(off.x, off.y, off.z);
                if (world != null && isClear(world, spot)) {
                    return spot;
                }
            }
            return new Vector3d(base.x, base.y + DinghyPhysics.HULL_HEIGHT + 0.1, base.z);
        }

        private static boolean isClear(World world, Vector3dc feet) {
            long x = (long) Math.floor(feet.x()), y = (long) Math.floor(feet.y()), z = (long) Math.floor(feet.z());
            for (int dy = 0; dy <= 1; dy++) {
                var block = world.getBlockAt(x, y + dy, z);
                if (block != null && block.isSolid()) {
                    return false;
                }
            }
            return true;
        }

        /** The replicated dinghy nearest {@code at} within {@link #RESUME_RADIUS}, or null. */
        private static Dinghy nearestDinghy(Vector3dc at) {
            EntityManager em = Game.getEntityManager();
            if (em == null) {
                return null;
            }
            Dinghy best = null;
            float bestDist = RESUME_RADIUS * RESUME_RADIUS;
            for (Entity e : em.getAllEntities()) {
                if (e instanceof Dinghy d && d.isAlive() && d.getNetworkId() >= 0) {
                    float dist = (float) d.getPosition().distanceSquared(at);
                    if (dist <= bestDist) {
                        bestDist = dist;
                        best = d;
                    }
                }
            }
            return best;
        }
    }

    public static final class VehicleInteraction {

        /** Where a dinghy goes for a crosshair hit on {@code hit}: afloat on water, else on top. */
        static org.joml.Vector3d placement(World world, Vector3i hit) {
            BlockType block = world.getBlockAt(hit.x, hit.y, hit.z);
            if (block == null) {
                return null;
            }
            double x = hit.x + 0.5, z = hit.z + 0.5;
            if (block == BlockType.WATER) {
                double surface = DinghyPhysics.waterSurfaceY(world, x, hit.y + 0.5, z);
                double y = Double.isNaN(surface) ? hit.y + 1.0 : surface;
                return new org.joml.Vector3d(x, y - DinghyPhysics.WATERLINE, z);
            }
            double y = hit.y + 1.0;
            return DinghyPhysics.blocked(world, x, y, z) ? null : new org.joml.Vector3d(x, y, z);
        }
    }

    // ---- What the tests reach of it from outside --------------------------------------------------------------------------------------------

    public static Vector3d placement(World world, Vector3i hit) { return VehicleInteraction.placement(world, hit); }
    public static float[] phases(OarStroke s) { return new float[] {s.leftPhase(), s.rightPhase(), s.leftAmount(), s.right.amount}; }
    public static int seat(PlayerRiding riding) { return riding.seat; }

    // ---- Stand-ins --------------------------------------------------------------------------------------------------------------------------

    public abstract static class LivingEntity extends Entity {
        public static final class Mind {
            public MobBehaviorState state;
            public void setState(MobBehaviorState s) { state = s; }
        }

        private final EntityType type;
        private final Mind mind = new Mind();

        protected LivingEntity(World world, Vector3dc position, EntityType type) {
            super(world, position);
            this.type = type;
            width = type.getWidth();
            height = type.getHeight();
            length = type.getLength();
            health = maxHealth = type.getMaxHealth();
        }

        public float getLegHeight() { return type.getLegHeight(); }
        public boolean isAquatic() { return type == EntityType.BASS; }
        public Mind getAI() { return mind; }
        @Override public EntityType getType() { return type; }
        @Override public void update(float deltaTime) { }
    }

    public static final class Mob extends LivingEntity {
        public Mob(World world, Vector3dc position, EntityType type) { super(world, position, type); }
    }

    public static class RemotePlayer extends LivingEntity {
        private final int playerId;
        public RemotePlayer(Vector3dc position, int playerId, EntityType type) {
            super(null, position, type);
            this.playerId = playerId;
        }
        public int getPlayerId() { return playerId; }
    }

    public static final class IllusionDecoy extends RemotePlayer {
        public IllusionDecoy(Vector3dc position) { super(position, -7, EntityType.ILLUSION_DECOY); }
    }

    /** A creature that carries others off: its seat is where it is told. */
    public static final class Captor extends LivingEntity implements Rideable {
        public String token = SeatToken.EMPTY;
        public java.util.function.Function<Captor, Vector3d> grip;

        public Captor(World world, Vector3dc position, EntityType type) { super(world, position, type); }
        @Override public int seatCount() { return 1; }
        @Override public boolean isCaptor() { return true; }
        @Override public Vector3d seatPosition(int seat, Vector3d dest) { return dest.set(grip.apply(this)); }
        @Override public float seatYaw(int seat) { return getRotation().y; }
        @Override public String seatToken(int seat) { return token; }
    }

    public interface NetworkInterpolator {
        void seed(double x, double y, double z, float yawDeg, float pitchDeg);
        void apply(Entity entity);
    }

    public interface EntityManager {
        List<Entity> getAllEntities();
    }

    public static final class Game {
        public static EntityManager entities;
        public static World world;
        static EntityManager getEntityManager() { return entities; }
        static World getWorld() { return world; }
    }

    public static final class MultiplayerSession {
        public static int me;
        public static final List<String> sent = new ArrayList<>();
        static int localPlayerId() { return me; }
        static void sendVehicleAction(byte action, int networkId) { sent.add("action " + action + " " + networkId); }
        static void sendVehicleMove(VehicleMoveC2S move) { sent.add(move.toString()); }
        static void sendHotbarSelect(int slot) { sent.add("hotbar " + slot); }
    }

    public static final class Player {
        public final PlayerRiding riding = new PlayerRiding();
        public final Vector3d position = new Vector3d();
        public final Vector3f velocity = new Vector3f();
        public boolean onGround, dead;
        public int strength = 10;

        boolean isDead() { return dead; }
        Vector3f getVelocity() { return velocity; }
        void setOnGround(boolean on) { onGround = on; }
        void setPosition(double x, double y, double z) { position.set(x, y, z); }
        public void teleport(double x, double y, double z) {
            riding.onTeleport(this, x, y, z);
            position.set(x, y, z);
            velocity.zero();
        }
        Player getCharacterStats() { return this; }
        int getStrength() { return strength; }
        Player getConstrained() { return this; }
        void onSeized(Player player) { MultiplayerSession.sent.add("seized at " + position); }
        Player getInventory() { return this; }
        int getSelectedHotbarSlotIndex() { return 3; }
    }
}
