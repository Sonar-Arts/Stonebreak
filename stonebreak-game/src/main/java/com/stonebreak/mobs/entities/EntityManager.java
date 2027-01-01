package com.stonebreak.mobs.entities;

import com.stonebreak.abi.GameAbi;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.LivingAbi;
import com.stonebreak.abi.LivingAbi.sbg_entities_host;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.WorldAbi;
import com.stonebreak.blocks.WorldCells;
import com.stonebreak.world.World;
import com.stonebreak.world.chunk.Cube;
import com.stonebreak.world.voxel.CubeEvents;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.ref.Reference;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;

/**
 * All entities of one world. Who is in it, in which order, their tick, who is pushed by whom, questions about places, and which of them are kept with
 * which cube is libstonebreak's ({@code sbg_entities}); this makes them, keeps their objects, and passes on what the world tells.
 *
 * <p>Adding, removing and asking is for any thread; {@link #update} for the one that ticks the world.
 */
public class EntityManager {

    private static final Logger LOGGER = LoggerFactory.getLogger(EntityManager.class);

    private static final Map<Long, WeakReference<EntityManager>> OPEN = new ConcurrentHashMap<>();
    private static final AtomicLong NEXT = new AtomicLong(1);
    private static final MemorySegment HOST = functions();

    private final World world;
    /** {@code sbg_entities*}; it goes with this object. */
    private final MemorySegment handle;
    /** Its place has to outlive it. */
    @SuppressWarnings({"unused", "FieldCanBeLocal"})
    private final Place place;
    private final CubeWatch cubes;

    /**
     * Those that are in it or about to come: libstonebreak knows them by number, and somebody has to hold on to the objects. One goes from here when it
     * has left and everybody was told, or when libstonebreak lets go of it, which may be in any thread.
     */
    private final Map<Long, Entity> held = new ConcurrentHashMap<>();

    private record Live(long version, List<Entity> all) {}
    private volatile Live live = new Live(-1, List.of());

    /** Lifecycle listener — used by the network sync layer to replicate entities. */
    public interface Listener {
        default void onEntityAdded(Entity entity)   {}
        default void onEntityRemoved(Entity entity) {}
    }
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    public void addListener(Listener l) { listeners.add(l); }
    public void removeListener(Listener l) { listeners.remove(l); }

    public EntityManager(World world) {
        this.world = world;
        place = Place.of(world);
        long number = NEXT.getAndIncrement();
        OPEN.put(number, new WeakReference<>(this));
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment host = sbg_entities_host.allocate(arena).copyFrom(HOST);
            sbg_entities_host.set_user(host, MemorySegment.ofAddress(number));
            MemorySegment made = LivingAbi.sbg_entities_create(place.handle(), host);
            if (made.address() == 0) throw new IllegalStateException(GameLibrary.error());
            handle = made.reinterpret(Arena.ofAuto(), all -> {
                OPEN.remove(number);
                LivingAbi.sbg_entities_destroy(all);
            });
        }
        cubes = world != null ? new CubeWatch() : null;
        if (cubes != null) cubes.register();
    }

    /** {@code sbg_entities*}; null only on a stub of this class. */
    public MemorySegment handle() {
        return handle;
    }

    /** One tick of everybody. */
    public void update(float deltaTime) {
        if (world != null && world.isRenderOnly()) LivingAbi.sbg_entities_me(handle, com.stonebreak.network.MultiplayerSession.localPlayerId());
        called(LivingAbi.sbg_entities_tick(handle, deltaTime));
    }

    /** {@link EntityHost#check}, which also keeps this object until the call is back: what asks for it meanwhile has only its number. */
    private int called(int result) {
        Reference.reachabilityFence(this);
        return EntityHost.check(result);
    }

    // ---- What libstonebreak asks and tells ---------------------------------------------------------------------------------------------------

    private static MemorySegment functions() {
        Arena forever = Arena.global();
        MemorySegment host = sbg_entities_host.allocate(forever);
        sbg_entities_host.set_joined(host, LivingAbi.sbg_entities_host_joined.pointer((user, who) -> tell(user, m -> m.joined(EntityHost.of(who))), forever));
        sbg_entities_host.set_left(host, LivingAbi.sbg_entities_host_left.pointer((user, who) -> tell(user, m -> m.left(who)), forever));
        sbg_entities_host.set_aimed(host, LivingAbi.sbg_entities_host_aimed.pointer(user -> tell(user, m -> {
            for (Entity e : m.live()) if (e instanceof LivingEntity living) living.tellHitBox();
        }), forever));
        sbg_entities_host.set_restore(host, LivingAbi.sbg_entities_host_restore.pointer((user, saved, made) -> tell(user, m -> {
            Entity entity = SavedEntities.make(saved, m.world);
            if (entity == null) return;
            entity.tellTraits();
            m.held.put(entity.who(), entity);
            made.reinterpret(ValueLayout.ADDRESS.byteSize()).set(ValueLayout.ADDRESS, 0, entity.handle());
        }), forever));
        sbg_entities_host.set_settle(host, LivingAbi.sbg_entities_host_settle.pointer((user, cx, cz) -> tell(user, m -> m.firstAnimals(cx, cz)), forever));
        sbg_entities_host.set_let_go(host, LivingAbi.sbg_entities_host_let_go.pointer((user, who) -> tell(user, m -> m.held.remove(who)), forever));
        return host;
    }

    private interface Ask {
        int of(EntityManager all);
    }

    private interface Tell {
        void of(EntityManager all);
    }

    private static int ask(MemorySegment user, Ask what) {
        return EntityHost.answer(() -> {
            WeakReference<EntityManager> open = OPEN.get(user.address());
            EntityManager all = open == null ? null : open.get();
            return all == null ? GameAbi.SBG_OK : what.of(all);
        });
    }

    private static int tell(MemorySegment user, Tell what) {
        return ask(user, all -> {
            what.of(all);
            return GameAbi.SBG_OK;
        });
    }

    private void joined(Entity e) {
        for (Listener l : listeners) {
            try { l.onEntityAdded(e); } catch (Exception ex) { LOGGER.error("A listener failed when {} came", e.getType(), ex); }
        }
    }

    private void left(long who) {
        Entity e = held.get(who);
        if (e == null) return; // whoever was told before closed the world
        for (Listener l : listeners) {
            try { l.onEntityRemoved(e); } catch (Exception ex) { LOGGER.error("A listener failed when {} left", e.getType(), ex); }
        }
        try { e.onRemovedFromWorld(); } catch (Exception ex) { LOGGER.error("{} failed when it left", e.getType(), ex); }
        if (state(e) != LivingAbi.SBG_ENTITY_OUT) return; // one of them put it back
        held.remove(who);
        if (state(e) != LivingAbi.SBG_ENTITY_OUT) held.put(who, e); // ... or another thread did meanwhile
    }

    private void firstAnimals(long cx, long cz) {
        try {
            EntitySpawner.spawnFirstAnimals(world, this, cx, cz);
        } catch (RuntimeException e) {
            LOGGER.warn("The first animals of column {} {} failed", cx, cz, e);
        }
    }

    /** Passes on what happens to cubes: entities are saved, go and come back with them. */
    final class CubeWatch implements CubeEvents.InstallListener, CubeEvents.SaveHook, CubeEvents.UnloadPendingHook, CubeEvents.ColumnReadinessListener {
        void register() {
            world.addInstallListener(this);
            world.addSaveHook(this);
            world.addUnloadPendingHook(this);
            world.addColumnReadinessListener(this);
        }

        void unregister() {
            world.removeInstallListener(this);
            world.removeSaveHook(this);
            world.removeUnloadPendingHook(this);
            world.removeColumnReadinessListener(this);
        }

        private void pass(int what, Cube cube) {
            called(LivingAbi.sbg_entities_cube(handle, what, cube.handle(), cube.pos().x(), cube.pos().y(), cube.pos().z()));
        }

        @Override
        public void onCubeInstalled(World w, Cube cube) { pass(WorldAbi.SBG_CUBE_INSTALLED, cube); }
        @Override
        public void onCubeSave(World w, Cube cube) { pass(WorldAbi.SBG_CUBE_SAVING, cube); }
        @Override
        public void onCubeUnloadPending(World w, Cube cube) { pass(WorldAbi.SBG_CUBE_PENDING, cube); }
        @Override
        public void onCubeUnloadCancelled(World w, Cube cube) { pass(WorldAbi.SBG_CUBE_STAYS, cube); }
        @Override
        public void onColumnReady(World w, long cx, long cz) {
            called(LivingAbi.sbg_entities_cube(handle, WorldAbi.SBG_COLUMN_READY, MemorySegment.NULL, cx, 0, cz));
        }
        @Override
        public void onColumnUnready(World w, long cx, long cz) { } // they go with their cubes
    }

    /** For tests. */
    boolean holds(Entity entity) {
        return held.containsKey(entity.who());
    }

    /** For tests: what the world tells of its cubes. */
    CubeWatch cubeWatch() {
        return cubes;
    }

    // ---- The objects behind the numbers -----------------------------------------------------------------------------------------------------

    private static List<Entity> named(MemorySegment who, int count) {
        List<Entity> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            Entity e = EntityHost.of(who.getAtIndex(ValueLayout.JAVA_LONG, i));
            if (e != null) out.add(e);
        }
        return out;
    }

    private interface Numbers {
        int into(MemorySegment out, int cap);
    }

    private static List<Entity> found(Numbers question) {
        try (Scratch s = Scratch.open()) {
            int room = 256;
            MemorySegment out = s.bytes(8L * room);
            int n = EntityHost.check(question.into(out, room));
            while (n > room) { // once more when some came meanwhile
                room = n + 16;
                out = s.bytes(8L * room);
                n = EntityHost.check(question.into(out, room));
            }
            return named(out, n);
        }
    }

    /** Those in the world, in the order they came; not to be changed. */
    private List<Entity> live() {
        long version = LivingAbi.sbg_entities_version(handle);
        Live known = live;
        if (known.version != version) live = known = new Live(version, List.copyOf(found((out, cap) -> LivingAbi.sbg_entities_all(handle, 0, out, cap))));
        return known.all;
    }

    /**
     * Spawns a new entity of the specified type at the given position, or
     * returns null when the target chunk isn't loaded yet.
     */
    public Entity spawnEntity(EntityType type, Vector3dc position) {
        if (!isChunkReadyForSpawn(position)) {
            return null;
        }
        Entity entity = createEntity(type, position);
        if (entity != null) {
            makeRoom(entity);
            queue(entity);
        }
        return entity;
    }

    /**
     * Spawns a cow entity with a specific texture variant, or returns null
     * when the target chunk isn't loaded yet.
     */
    public Entity spawnCowWithVariant(Vector3dc position, String textureVariant) {
        if (!isChunkReadyForSpawn(position)) {
            return null;
        }
        Entity entity = new com.stonebreak.mobs.cow.Cow(world, position, textureVariant);
        makeRoom(entity);
        queue(entity);
        return entity;
    }

    /**
     * Mobs may only spawn into chunks that are resident and fully generated —
     * placing one on missing or half-baked terrain drops it through the world.
     * This gates every spawn entry point (spawner cycle, commands, herd/test
     * helpers); entities restored with their chunk or replicated as network
     * shadows go through {@link #addEntity} and are exempt.
     */
    private boolean isChunkReadyForSpawn(Vector3dc position) {
        // A column is READY once its band cubes are installed, populated and meshed (CV_EV_COLUMN_READY).
        return world.isColumnReadyAt((long) Math.floor(position.x()), (long) Math.floor(position.z()))
            && world.isAreaReadyAt((long) Math.floor(position.x()), (long) Math.floor(position.y()),
                (long) Math.floor(position.z()));
    }

    /**
     * Adds an existing entity to the manager.
     * This is used for entities created outside the spawn system, like drops.
     */
    public void addEntity(Entity entity) {
        queue(entity);
    }

    private void queue(Entity entity) {
        if (entity == null) return;
        entity.tellTraits();
        LivingAbi.sbg_entity_state.set_type(entity.state(), entity.getType().ordinal()); // some know what they are only once they are made
        held.put(entity.who(), entity);
        called(LivingAbi.sbg_entities_add(handle, entity.handle()));
        held.put(entity.who(), entity); // again: it may have been leaving until now (left)
    }

    /**
     * Creates an entity instance based on the entity type.
     * This method will be expanded in future phases as new entity types are added.
     */
    private Entity createEntity(EntityType type, Vector3dc position) {
        return switch (type) {
            case COW -> {
                String[] variants = type.getTextureVariants();
                String textureVariant = variants[com.stonebreak.world.WorldRandom.of(world).stream("variants").nextInt(variants.length)];
                yield new com.stonebreak.mobs.cow.Cow(world, position, textureVariant);
            }
            case CHICKEN -> new com.stonebreak.mobs.chicken.Chicken(world, position);
            case GOOSE -> new com.stonebreak.mobs.goose.Goose(world, position);
            case SHEEP -> new com.stonebreak.mobs.sheep.Sheep(world, position);
            case GOBLIN -> new com.stonebreak.mobs.goblin.Goblin(world, position);
            case VESTIGE -> new com.stonebreak.mobs.vestige.Vestige(world, position);
            case DIRE_VULTURE -> new com.stonebreak.mobs.vulture.DireVulture(world, position);
            case DIRE_VULTURE_CHICK -> new com.stonebreak.mobs.vulture.VultureChick(world, position);
            case BASS -> new com.stonebreak.mobs.bass.Bass(world, position);
            // Sheep always spawn with wool (the "default" fallback): unlike cows, a
            // random variant pick here would spawn ~half of them already sheared
            // now that "Sheared" is a registered appearance variant.
            // Projectiles (FIRE_BOLT, ARROW, BOBBER) require a launch direction and
            // are spawned via their dedicated spawn* methods, not this generic path.
            default -> {
                System.err.println("Unknown entity type: " + type);
                yield null;
            }
        };
    }

    /**
     * Spawns a fire bolt projectile aimed in the given direction.
     */
    public FireBolt spawnFireBolt(Vector3dc position, Vector3f direction) {
        FireBolt bolt = new FireBolt(world, position, direction);
        queue(bolt);
        return bolt;
    }

    /**
     * Spawns an arrow projectile with the given initial velocity.
     */
    public Arrow spawnArrow(Vector3dc position, Vector3f velocity) {
        Arrow arrow = new Arrow(world, position, velocity);
        queue(arrow);
        return arrow;
    }

    /** Spawns one bolt of a runic spell; every number is precomputed by the cast ({@code RuneEffectCompiler}). */
    public RuneBolt spawnRuneBolt(Vector3dc position, Vector3f direction,
            com.stonebreak.player.combat.magic.runes.RuneEffect effect) {
        RuneBolt bolt = new RuneBolt(world, position, direction, effect);
        queue(bolt);
        return bolt;
    }

    /** Summons the Glint cantrip's orb of light at {@code position}, following its caster's {@code anchor}. */
    public LightOrb spawnLightOrb(Vector3dc position, LightOrb.Anchor anchor) {
        LightOrb orb = new LightOrb(world, position, anchor);
        queue(orb);
        return orb;
    }

    /** The live, unshattered orb of light {@code playerId} has out (pending spawns included), or null. */
    public LightOrb lightOrbOf(int playerId) {
        for (Entity e : getAllEntitiesIncludingPending()) {
            if (e instanceof LightOrb orb && orb.isAlive() && !orb.isShattered() && orb.getOwnerPlayerId() == playerId) {
                return orb;
            }
        }
        return null;
    }

    /**
     * Spawns a Rogue caltrop cluster at a ground position that flat-foots the first creature to step
     * on it, expiring after {@code duration} seconds if untriggered.
     */
    public CaltropCluster spawnCaltropCluster(Vector3dc position, float duration) {
        CaltropCluster cluster = new CaltropCluster(world, position, duration);
        queue(cluster);
        return cluster;
    }

    /**
     * Places a dinghy with its bow toward {@code yawDeg}, or returns null when the target
     * chunk isn't loaded yet.
     */
    public com.stonebreak.vehicles.Dinghy spawnDinghy(Vector3dc position, float yawDeg) {
        if (!isChunkReadyForSpawn(position)) {
            return null;
        }
        com.stonebreak.vehicles.Dinghy dinghy = new com.stonebreak.vehicles.Dinghy(world, position, yawDeg);
        queue(dinghy);
        return dinghy;
    }

    /**
     * Spawns a fishing bobber launched in the given direction.
     */
    public FishingBobber spawnBobber(Vector3dc position, Vector3f direction) {
        FishingBobber bobber = new FishingBobber(world, position, direction);
        queue(bobber);
        return bobber;
    }
    
    /** Out of the blocks it may have been put into. */
    private void makeRoom(Entity entity) {
        WorldCells.of(world).lend(cells -> EntityHost.check(LivingAbi.sbg_entity_make_room(entity.handle(), cells)));
    }

    /** It leaves at the end of the tick; at once when it had not come yet. */
    public void removeEntity(Entity entity) {
        if (entity == null) return;
        called(LivingAbi.sbg_entities_remove(handle, entity.handle()));
    }

    private int state(Entity entity) {
        return EntityHost.check(LivingAbi.sbg_entities_state(handle, entity.handle()));
    }

    /**
     * Whether enough around it is known to let it live: the cells it stands in and on, and one more on each side of its feet. So a bird flies on over the
     * hills, where air is known, and a cow at the edge of the loaded land waits. Worlds without a stream know all of their cells.
     */
    public boolean canSimulate(Entity entity) {
        return EntityHost.check(LivingAbi.sbg_entities_awake(handle, entity.handle())) != 0;
    }

    /** Those alive whose position is at most {@code radius} from {@code center}, in the order they came. */
    public List<Entity> getEntitiesInRange(Vector3dc center, double radius) {
        return found((out, cap) -> LivingAbi.sbg_entities_find(handle, -1, 0, center.x(), center.y(), center.z(), Math.abs(radius), out, cap));
    }

    /** The nearest one alive of a type, or null. */
    public Entity getNearestEntity(Vector3dc position, EntityType type) {
        long who = LivingAbi.sbg_entities_nearest(handle, type.ordinal(), position.x(), position.y(), position.z());
        if (who == GameAbi.SBG_ERROR) throw new IllegalStateException(GameLibrary.error());
        return who == GameAbi.SBG_NONE ? null : EntityHost.of(who);
    }

    /** Those alive of a type. */
    public List<Entity> getEntitiesByType(EntityType type) {
        return found((out, cap) -> LivingAbi.sbg_entities_find(handle, type.ordinal(), 0, 0, 0, 0, -1, out, cap));
    }

    /** The creatures alive, players' figures with them. */
    @SuppressWarnings({"unchecked", "rawtypes"})
    public List<LivingEntity> getLivingEntities() {
        return (List) found((out, cap) -> LivingAbi.sbg_entities_find(handle, -1, 1, 0, 0, 0, -1, out, cap));
    }

    /** The world goes: who was coming does not come, the dead go, and nobody is told. */
    public void cleanup() {
        if (cubes != null) cubes.unregister();
        called(LivingAbi.sbg_entities_end(handle));
    }

    public int getEntityCount() {
        return live().size();
    }

    /**
     * Removes those in a cube. Remote players and shadows are a server's, which would never send them again: they stay.
     */
    public void removeEntitiesInCube(long cx, long cy, long cz) {
        EntityHost.check(LivingAbi.sbg_entities_clear_cube(handle, cx, cy, cz));
    }

    /** Those kept with a cube: in it, or in the air over the highest cube of its column. Those about to come too. */
    List<Entity> ofCube(long cx, long cy, long cz) {
        return found((out, cap) -> LivingAbi.sbg_entities_of_cube(handle, cx, cy, cz, out, cap));
    }

    // Getters
    public World getWorld() { return world; }
    public List<Entity> getAllEntities() { return new ArrayList<>(live()); }
    /**
     * Whether {@code entity} is leaving at the end of this update ({@link #removeEntity} on a live entity): it is
     * still in the live list until then, but a save must not write it — a goblin frozen into its camp as its cube
     * unloads is saved with the camp, not also as a loose entity.
     */
    public boolean isLeaving(Entity entity) {
        return state(entity) == LivingAbi.SBG_ENTITY_LEAVING;
    }

    /** With those that were added and come at the next tick. */
    public List<Entity> getAllEntitiesIncludingPending() {
        return found((out, cap) -> LivingAbi.sbg_entities_all(handle, 1, out, cap));
    }
}
