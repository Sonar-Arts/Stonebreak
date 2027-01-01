package com.stonebreak.mobs.entities;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.LivingAbi;
import com.stonebreak.abi.LivingAbi.sbg_entity_desc;
import com.stonebreak.abi.LivingAbi.sbg_entity_state;
import com.stonebreak.abi.Scratch;
import com.stonebreak.world.World;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.ref.Reference;
import java.util.Random;

/**
 * Anything in a world besides its blocks: creatures, drops, projectiles, boats. Its values and the rules all of them share are libstonebreak's
 * ({@code stonebreak/living.h}); this is its handle, and what a kind of entity does its own way is in the classes under it. The values are read and
 * written where they are, by the thread that ticks the world.
 */
public abstract class Entity implements com.stonebreak.mobs.sbe.MountHost {

    /** {@code sbg_entity*}; a world has its own hold on it, this one goes with the object. */
    private final MemorySegment handle;
    /** {@code sbg_entity_state}, in the entity. */
    private final MemorySegment state;
    private final long who;
    /** As long as the entity. */
    private final Arena with = Arena.ofAuto();

    protected World world;

    /** What hangs on its sockets; made when somebody asks. */
    private volatile com.stonebreak.mobs.sbe.BodyMounts mounts;
    private final Random random;
    private com.stonebreak.network.client.NetworkInterpolator interpolator;
    private com.stonebreak.vehicles.Rideable vehicle;

    public Entity(World world, Vector3dc position) {
        this(world, position, (EntityType) null);
    }

    /** {@code creature}: the type of a creature, which begins with that one's health, speed and size; null for anything else. */
    Entity(World world, Vector3dc position, EntityType creature) {
        this(world, position, creature, LivingAbi::sbg_entity_create);
    }

    /** Makes the {@code sbg_entity} of a description: another function for the kinds that are C++ altogether. */
    @FunctionalInterface
    protected interface Maker {
        MemorySegment make(MemorySegment desc);
    }

    protected Entity(World world, Vector3dc position, Maker maker) {
        this(world, position, null, maker);
    }

    private Entity(World world, Vector3dc position, EntityType creature, Maker maker) {
        this.world = world;
        who = EntityHost.number(this);
        long number = who;
        try (Scratch s = Scratch.open()) {
            MemorySegment desc = s.bytes(sbg_entity_desc.BYTES);
            EntityType type = creature != null ? creature : getType();
            sbg_entity_desc.set_host(desc, EntityHost.FUNCTIONS);
            sbg_entity_desc.set_place(desc, Place.of(world).handle());
            sbg_entity_desc.set_who(desc, who);
            sbg_entity_desc.set_chance(desc, com.stonebreak.world.WorldRandom.of(world).nextEntitySeed());
            sbg_entity_desc.set_x(desc, position.x());
            sbg_entity_desc.set_y(desc, position.y());
            sbg_entity_desc.set_z(desc, position.z());
            sbg_entity_desc.set_type(desc, type == null ? 0 : type.ordinal());
            sbg_entity_desc.set_as(desc, creature == null ? 0
                : LivingAbi.SBG_AS_CREATURE | (((LivingEntity) this).isAquatic() ? LivingAbi.SBG_AS_WATER_ANIMAL : 0));
            MemorySegment made = maker.make(desc);
            if (made.address() == 0) {
                EntityHost.forget(who);
                throw new IllegalStateException(GameLibrary.error());
            }
            handle = made.reinterpret(with, e -> {
                EntityHost.forget(number);
                LivingAbi.sbg_entity_drop(e);
            });
            state = LivingAbi.sbg_entity_values(handle).reinterpret(sbg_entity_state.BYTES, with, null);
        }
        random = new Chance(state);
    }

    /** Its own {@link Random}, whose seed is in the entity: both sides roll from one row. */
    private static final class Chance extends Random {
        private static final long MULTIPLIER = 0x5DEECE66DL, MASK = (1L << 48) - 1;
        private final transient MemorySegment state;

        Chance(MemorySegment state) {
            super(0);
            this.state = state;
        }

        @Override
        public synchronized void setSeed(long seed) {
            super.setSeed(seed); // forgets half of a pair of nextGaussian
            if (state != null) sbg_entity_state.set_chance(state, (seed ^ MULTIPLIER) & MASK); // null while Random makes itself
        }

        @Override
        protected int next(int bits) {
            long seed = (sbg_entity_state.get_chance(state) * MULTIPLIER + 0xBL) & MASK;
            sbg_entity_state.set_chance(state, seed);
            return (int) (seed >>> (48 - bits));
        }
    }

    /** {@code sbg_entity*}, for the calls of what an entity is part of besides: who asks with it holds on to this object. */
    public final MemorySegment handle() {
        return handle;
    }

    /** Memory in the entity itself, of a kind that has more there; good as long as anybody has it. */
    protected final MemorySegment own(MemorySegment inside, long bytes) {
        return inside.reinterpret(bytes, with, null);
    }

    /** {@link EntityHost#check}, which also keeps this object until the call is back: what asks for it meanwhile has only its number. */
    protected final int called(int result) {
        Reference.reachabilityFence(this);
        return EntityHost.check(result);
    }

    MemorySegment state() {
        return state;
    }

    /** Its number there. */
    public final long who() {
        return who;
    }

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

    /** What hangs on it, if anything ever did, else null; makes nothing. */
    public com.stonebreak.mobs.sbe.BodyMounts mountsIfAny() {
        return mounts;
    }

    /** This entity's own chance ({@link com.stonebreak.world.WorldRandom}): its thinking, its drops, its blows. */
    public Random random() {
        return random;
    }

    /** One tick of its life. The world moves it afterwards, unless it {@link #isSelfPropelled moves itself}. */
    public abstract void update(float deltaTime);

    public abstract EntityType getType();

    /**
     * The body that walks into walls and is pushed: {@link #getWidth} along x, {@link #getLength} along z, from the ground under a creature's legs to
     * {@link #getHeight} over its position.
     */
    public BoundingBox getBoundingBox() {
        return box((h, out) -> LivingAbi.sbg_entity_box(h, out));
    }

    interface BoxCall {
        void run(MemorySegment entity, MemorySegment out);
    }

    final BoundingBox box(BoxCall call) {
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(48);
            call.run(handle, out);
            return new BoundingBox(out.getAtIndex(ValueLayout.JAVA_DOUBLE, 0), out.getAtIndex(ValueLayout.JAVA_DOUBLE, 1), out.getAtIndex(ValueLayout.JAVA_DOUBLE, 2),
                out.getAtIndex(ValueLayout.JAVA_DOUBLE, 3), out.getAtIndex(ValueLayout.JAVA_DOUBLE, 4), out.getAtIndex(ValueLayout.JAVA_DOUBLE, 5));
        }
    }

    /** A tick's part of age, air and ground, which slow it. A kind that moves by itself has its own. */
    protected void applyPhysics(float deltaTime) {
        called(LivingAbi.sbg_entity_slow(handle, deltaTime));
    }

    /** Plain harm, without any rule; {@link #onDeath} when it was the last. */
    public void damage(float amount) {
        called(LivingAbi.sbg_entity_wound(handle, amount));
    }

    /** It just died. */
    protected void onDeath() {
    }

    public float distanceTo(Vector3dc targetPosition) {
        return (float) targetPosition.distance(getX(), getY(), getZ());
    }

    // ---- Its values -------------------------------------------------------------------------------------------------------------------------

    /** A copy, as all of these are. */
    public Vector3d getPosition() { return new Vector3d(getX(), getY(), getZ()); }
    public double getX() { return sbg_entity_state.get_x(state); }
    public double getY() { return sbg_entity_state.get_y(state); }
    public double getZ() { return sbg_entity_state.get_z(state); }
    public void setPosition(Vector3dc position) { setPosition(position.x(), position.y(), position.z()); }
    public void setPosition(double x, double y, double z) {
        sbg_entity_state.set_x(state, x);
        sbg_entity_state.set_y(state, y);
        sbg_entity_state.set_z(state, z);
    }

    public Vector3f getVelocity() { return new Vector3f(velocityX(), velocityY(), velocityZ()); }
    public float velocityX() { return sbg_entity_state.get_vx(state); }
    public float velocityY() { return sbg_entity_state.get_vy(state); }
    public float velocityZ() { return sbg_entity_state.get_vz(state); }
    public void setVelocity(Vector3f velocity) { setVelocity(velocity.x, velocity.y, velocity.z); }
    public void setVelocity(float x, float y, float z) {
        sbg_entity_state.set_vx(state, x);
        sbg_entity_state.set_vy(state, y);
        sbg_entity_state.set_vz(state, z);
    }
    public void setVelocityY(float y) { sbg_entity_state.set_vy(state, y); }

    /** Degrees about x, y and z. */
    public Vector3f getRotation() {
        return new Vector3f(sbg_entity_state.get_pitch(state), sbg_entity_state.get_yaw(state), sbg_entity_state.get_roll(state));
    }
    public void setRotation(Vector3f rotation) {
        sbg_entity_state.set_pitch(state, rotation.x);
        sbg_entity_state.set_yaw(state, rotation.y);
        sbg_entity_state.set_roll(state, rotation.z);
    }
    public float getYaw() { return sbg_entity_state.get_yaw(state); }
    public void setYaw(float yawDeg) { sbg_entity_state.set_yaw(state, yawDeg); }

    public Vector3f getScale() {
        return new Vector3f(sbg_entity_state.get_scale_x(state), sbg_entity_state.get_scale_y(state), sbg_entity_state.get_scale_z(state));
    }
    protected void setScale(float x, float y, float z) {
        sbg_entity_state.set_scale_x(state, x);
        sbg_entity_state.set_scale_y(state, y);
        sbg_entity_state.set_scale_z(state, z);
    }

    public float getHealth() { return sbg_entity_state.get_health(state); }
    public void setHealth(float health) { sbg_entity_state.set_health(state, Math.min(health, getMaxHealth())); }
    public float getMaxHealth() { return sbg_entity_state.get_max_health(state); }
    public void setMaxHealth(float maxHealth) { sbg_entity_state.set_max_health(state, maxHealth); }
    public boolean isAlive() { return sbg_entity_state.get_alive(state) != 0; }
    public void setAlive(boolean alive) { sbg_entity_state.set_alive(state, alive ? 1 : 0); }

    public boolean isOnGround() { return sbg_entity_state.get_on_ground(state) != 0; }
    public void setOnGround(boolean onGround) { sbg_entity_state.set_on_ground(state, onGround ? 1 : 0); }
    public boolean isInWater() { return sbg_entity_state.get_in_water(state) != 0; }
    /** How much of it is under water, 0..1, as of its last step. */
    public float getSubmersion() { return sbg_entity_state.get_submersion(state); }
    /** {@link #isInWater} follows from it. */
    public void setSubmersion(float submersion) {
        sbg_entity_state.set_submersion(state, submersion);
        sbg_entity_state.set_in_water(state, submersion > 0.0f ? 1 : 0);
    }
    /** For what is in water or not, however deep. */
    protected void setInWater(boolean inWater) { sbg_entity_state.set_in_water(state, inWater ? 1 : 0); }

    public float getAge() { return sbg_entity_state.get_age(state); }
    public void setAge(float age) { sbg_entity_state.set_age(state, age); }
    public World getWorld() { return world; }

    public float getWidth() { return sbg_entity_state.get_width(state); }
    public float getHeight() { return sbg_entity_state.get_height(state); }
    public float getLength() { return sbg_entity_state.get_length(state); }
    protected void setSize(float width, float height, float length) {
        sbg_entity_state.set_width(state, width);
        sbg_entity_state.set_height(state, height);
        sbg_entity_state.set_length(state, length);
    }
    /** As its type is: size and health. */
    protected void setTypeBody(EntityType type) {
        setSize(type.getWidth(), type.getHeight(), type.getLength());
        setMaxHealth(type.getMaxHealth());
        sbg_entity_state.set_health(state, type.getMaxHealth());
    }

    // ---- What kind of entity it is ----------------------------------------------------------------------------------------------------------

    /** It moves itself in {@link #update}, and the world's gravity and friction are not for it: projectiles, whatever flies. */
    public boolean isSelfPropelled() { return false; }

    /** Whether the world moves it after its tick; asked right after {@link #update}. */
    boolean movesItself() { return isSelfPropelled(); }

    /** What it is like now, for the rules that are not here; after each tick, and before anything asks those rules. */
    void tellTraits() {
    }

    /** Part of what is saved. Projectiles and the like are not. */
    public boolean isPersistent() { return true; }

    /** Whether it may go when no player is near. */
    public boolean despawnsWhenFar() { return true; }

    /** On the first of those that came together, with all of them, this one too: for those that band up, like goblins. */
    public void onSpawnedWithGroup(java.util.List<Entity> group) { }

    /**
     * It left its {@link EntityManager}: it died, went, or a server dropped its shadow. Lets go of what is held for it elsewhere, such as an effect that
     * plays, or the pack it is in. Not when the whole world goes.
     */
    public void onRemovedFromWorld() {
    }

    /** Not 0 while it is in an {@link EntityManager}, or about to be. */
    public long getEntityHandle() { return sbg_entity_state.get_handle(state); }

    /** What scripts keep with it, as its save has it ({@code stonebreak/saves.h}, {@code sbg_blob_*}); null for nothing. */
    public String getScriptData() {
        try (Scratch s = Scratch.open()) {
            String kept = s.text((out, cap) -> LivingAbi.sbg_entity_blobs(handle, out, cap));
            return kept.isEmpty() ? null : kept;
        }
    }
    public void setScriptData(String scriptData) {
        try (Scratch s = Scratch.open()) {
            GameLibrary.check(LivingAbi.sbg_entity_blobs_set(handle, s.of(scriptData)));
        }
    }

    /** The player who shot, cast or owns it, or -1. Server: gets the credit for what it does. */
    public int getOwnerPlayerId() { return sbg_entity_state.get_owner(state); }
    public void setOwnerPlayerId(int ownerPlayerId) { sbg_entity_state.set_owner(state, ownerPlayerId); }

    /** What carries it, or null; then it does not move itself. */
    public com.stonebreak.vehicles.Rideable getVehicle() { return isRiding() ? vehicle : null; }
    public int getSeatIndex() { return sbg_entity_state.get_seat(state); }
    public boolean isRiding() { return sbg_entity_state.get_riding(state) != 0; }
    /** Seats it ({@code vehicle} null, or a seat below 0: it stands up). */
    public void setVehicle(com.stonebreak.vehicles.Rideable vehicle, int seat) {
        Entity carrier = seat >= 0 ? (Entity) vehicle : null;
        called(com.stonebreak.abi.VehiclesAbi.sbg_vehicle_sit(handle, carrier == null ? MemorySegment.NULL : carrier.handle, seat));
        sits(vehicle);
    }
    /** Holds on to what it sits in: libstonebreak goes on asking that where its seats are. */
    void sits(com.stonebreak.vehicles.Rideable vehicle) {
        this.vehicle = vehicle;
    }

    // ---- On a client, and on the wire -------------------------------------------------------------------------------------------------------

    /** Its number on the wire; below 0 for none. */
    public int getNetworkId() { return sbg_entity_state.get_network(state); }
    public void setNetworkId(int networkId) { sbg_entity_state.set_network(state, networkId); }
    /** A client's copy of a server's entity: it does not live here, it is shown. */
    public boolean isNetworkShadow() { return sbg_entity_state.get_shadow(state) != 0; }
    public void setNetworkShadow(boolean shadow) { sbg_entity_state.set_shadow(state, shadow ? 1 : 0); }
    /**
     * A command or a test called it. It counts among those that are there, but never goes because there are too many; far from everybody it goes as
     * others do. Not saved.
     */
    public boolean isCommandSpawned() { return sbg_entity_state.get_called(state) != 0; }
    public void setCommandSpawned(boolean commandSpawned) { sbg_entity_state.set_called(state, commandSpawned ? 1 : 0); }
    public com.stonebreak.network.client.NetworkInterpolator getInterpolator() { return interpolator; }
    public void setInterpolator(com.stonebreak.network.client.NetworkInterpolator interp) { this.interpolator = interp; }

    /** A shadow this client moves itself: the boat the local player rows. */
    public boolean isLocallyControlled() { return false; }

    /** A shadow gets the state of animation the server sent, by the name the model has for it. */
    public void applyNetworkState(String sbeStateName) { }

    /** What is sent as its state of animation when it is no creature, or more than its behaviour says: a bolt's impact; or null. */
    public String networkVisualState() { return null; }

    /** A shadow's frame: clocks and poses, which {@link #update} would do. */
    public void updateClientVisuals(float deltaTime) { }

    /** The same after {@link #update}, in a world that is simulated where it is drawn ({@link World#isScene}). */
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