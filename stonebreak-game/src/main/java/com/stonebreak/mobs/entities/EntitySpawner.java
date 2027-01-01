package com.stonebreak.mobs.entities;

import com.stonebreak.abi.Dice;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.GenerationAbi;
import com.stonebreak.abi.GenerationAbi.sbg_creature;
import com.stonebreak.abi.GenerationAbi.sbg_spawn_host;
import com.stonebreak.abi.GenerationAbi.sbg_spawn_player;
import com.stonebreak.assets.GameContent;
import com.stonebreak.core.Game;
import com.stonebreak.mobs.goblin.camp.CampRegistry;
import com.stonebreak.world.TimeOfDay;
import com.stonebreak.world.World;
import com.stonebreak.world.WorldRandom;
import com.stonebreak.world.spawn.Land;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.Vector3f;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The creatures that come to a world by themselves, and go again: animals, the goblins and Vestiges of the night, bass, and the herds new land begins
 * with. Who comes when, where and how many is libstonebreak's ({@code sbg_spawner}, {@code stonebreak/generation.h}); this class tells it where the
 * players and the creatures are, and makes and removes them for it.
 *
 * <p>Server-side: only the spawner of an authoritative world is ticked ({@code ServerLevel.tick}).
 */
public class EntitySpawner {

    private static final Logger LOGGER = LoggerFactory.getLogger(EntitySpawner.class);

    /** What a {@code SBG_MOB_*} is here, by its number. */
    private static final EntityType[] KINDS = {null, EntityType.COW, EntityType.CHICKEN, EntityType.SHEEP, EntityType.GOOSE, EntityType.GOBLIN,
        EntityType.VESTIGE, EntityType.BASS};

    private final World world;
    private final EntityManager entityManager;
    private final Random random;
    /** {@code sbg_spawner*}; it goes with this object. */
    private final MemorySegment spawner;

    /**
     * Where the players are and how far they see. Nobody until an owner says so — never the client's {@code Game.getPlayer()}, which is another
     * thread's state on the server tick (#340).
     */
    private volatile Supplier<List<SpawnAnchor>> anchorSource = List::of;
    private volatile BooleanSupplier night = EntitySpawner::clientNight;

    /**
     * A player's position and the view distance (in chunks of 16 blocks) they have loaded around it. {@code spawnsMobs} is false for a dead player:
     * nothing comes for them, but nothing goes because of them either. {@code playerId} tells
     * one player's anchor from the next across snapshots ({@link #NO_PLAYER} when nobody owns it).
     */
    public record SpawnAnchor(Vector3dc position, int viewDistanceChunks, boolean spawnsMobs, int playerId) {
        public static final int NO_PLAYER = -1;

        public SpawnAnchor(Vector3dc position, int viewDistanceChunks) {
            this(position, viewDistanceChunks, true, NO_PLAYER);
        }
    }

    public EntitySpawner(World world, EntityManager entityManager) {
        this.world = world;
        this.entityManager = entityManager;
        this.random = WorldRandom.of(world).stream("spawner");
        MemorySegment made = GenerationAbi.sbg_spawner_create();
        if (made.equals(MemorySegment.NULL)) throw new IllegalStateException(GameLibrary.error());
        spawner = made.reinterpret(Arena.ofAuto(), GenerationAbi::sbg_spawner_destroy);
    }

    /** Whether it is night: the server's own clock; the default reads the client's. */
    public void setNightSource(BooleanSupplier isNight) {
        night = isNight != null ? isNight : EntitySpawner::clientNight;
    }

    private static boolean clientNight() {
        TimeOfDay time = Game.getTimeOfDay();
        return time != null && time.isNight();
    }

    /** Who says where the players are: the integrated server names everybody connected with their reported view distance. */
    public void setSpawnAnchorSource(Supplier<List<SpawnAnchor>> source) {
        anchorSource = source != null ? source : List::of;
    }

    /** So many seconds pass. */
    public void update(float deltaTime) {
        Host.lend(this, host -> Dice.lend(random, dice -> Land.lend(world,
            land -> GameLibrary.check(GenerationAbi.sbg_spawner_tick(spawner, GameContent.handle(), land, host, dice, deltaTime)))));
    }

    /** The animals {@code world}'s column of cubes (cx, cz) begins with. In a world without a spawner they come however crowded a place is. */
    static void spawnFirstAnimals(World world, EntityManager entityManager, long cx, long cz) {
        EntitySpawner own = world.getEntitySpawner();
        EntitySpawner spawner = own != null ? own : new EntitySpawner(world, entityManager);
        try (Arena arena = Arena.ofConfined()) {
            Host.lend(spawner, host -> Land.lend(world, land -> {
                MemorySegment asked = host;
                if (own == null) {
                    asked = sbg_spawn_host.allocate(arena).copyFrom(host);
                    sbg_spawn_host.set_crowd(asked, MemorySegment.NULL);
                }
                return GameLibrary.check(GenerationAbi.sbg_animals_begin(GameContent.handle(), land, asked, world.getSeed(), cx, cz));
            }));
        }
    }

    /** How many animals the land the players see may have. */
    int animalLimit() {
        return Host.lend(this, host -> Land.lend(world, land -> GameLibrary.check(GenerationAbi.sbg_spawner_most(spawner, land, host))));
    }

    /** What the library asks and tells: one set of functions for the process, over the spawner this thread has lent. */
    private static final class Host {
        private static final ThreadLocal<Host> NOW = new ThreadLocal<>();
        private static final MemorySegment FUNCTIONS = functions();

        private final EntitySpawner of;
        /** As the library was told last. */
        private List<Entity> creatures = List.of();
        private final List<Entity> placed = new ArrayList<>();
        private RuntimeException failure;

        private Host(EntitySpawner of) {
            this.of = of;
        }

        static <T> T lend(EntitySpawner spawner, Function<MemorySegment, T> call) {
            Host before = NOW.get(), now = new Host(spawner);
            NOW.set(now);
            T result;
            try {
                result = call.apply(FUNCTIONS);
            } finally {
                NOW.set(before);
            }
            if (now.failure != null) throw now.failure;
            return result;
        }

        private static MemorySegment functions() {
            Arena forever = Arena.global();
            MemorySegment host = sbg_spawn_host.allocate(forever);
            sbg_spawn_host.set_players(host, GenerationAbi.sbg_spawn_host_players.pointer((user, out, cap) -> ask(0, h -> h.players(out, cap)), forever));
            sbg_spawn_host.set_creatures(host, GenerationAbi.sbg_spawn_host_creatures.pointer((user, out, cap) -> ask(0, h -> h.creatures(out, cap)), forever));
            sbg_spawn_host.set_crowd(host, GenerationAbi.sbg_spawn_host_crowd.pointer(
                (user, x, y, z) -> ask(0, h -> h.of.entityManager.getEntitiesInRange(new Vector3d(x, y, z), 5.0f).size()), forever));
            sbg_spawn_host.set_night(host, GenerationAbi.sbg_spawn_host_night.pointer(user -> ask(0, h -> h.of.night.getAsBoolean() ? 1 : 0), forever));
            sbg_spawn_host.set_fog(host, GenerationAbi.sbg_spawn_host_fog.pointer(user -> ask(0f, h -> h.of.world.getNightFog()), forever));
            sbg_spawn_host.set_camp(host, GenerationAbi.sbg_spawn_host_camp.pointer((user, x, y, z) -> ask(0, h -> {
                CampRegistry camps = h.of.world.goblinCamps();
                return camps != null && camps.campWithin(new Vector3d(x, y, z), CampRegistry.TERRITORY) ? 1 : 0;
            }), forever));
            sbg_spawn_host.set_place(host, GenerationAbi.sbg_spawn_host_place.pointer(
                (user, kind, look, x, y, z) -> ask(-1, h -> h.place(KINDS[kind], look, new Vector3d(x, y, z))), forever));
            sbg_spawn_host.set_turn(host, GenerationAbi.sbg_spawn_host_turn.pointer((user, number, yaw) -> ask(null, h -> {
                h.placed.get(number).setRotation(new Vector3f(0f, yaw, 0f));
                return null;
            }), forever));
            sbg_spawn_host.set_group(host, GenerationAbi.sbg_spawn_host_group.pointer((user, numbers, count) -> ask(null, h -> {
                MemorySegment all = numbers.reinterpret(4L * count);
                List<Entity> group = new ArrayList<>(count);
                for (int i = 0; i < count; i++) group.add(h.placed.get(all.getAtIndex(java.lang.foreign.ValueLayout.JAVA_INT, i)));
                group.get(0).onSpawnedWithGroup(group); // a goblin band becomes one pack, bass a school
                return null;
            }), forever));
            sbg_spawn_host.set_remove(host, GenerationAbi.sbg_spawn_host_remove.pointer((user, creature) -> ask(null, h -> {
                h.of.entityManager.removeEntity(h.creatures.get(creature));
                return null;
            }), forever));
            return host;
        }

        private int players(MemorySegment out, int cap) {
            List<SpawnAnchor> anchors = of.anchorSource.get();
            if (anchors == null) return 0;
            MemorySegment all = out.reinterpret(cap * sbg_spawn_player.BYTES);
            for (int i = 0; i < Math.min(cap, anchors.size()); i++) {
                SpawnAnchor a = anchors.get(i);
                long at = i * sbg_spawn_player.BYTES;
                sbg_spawn_player.set_x(all, at, a.position().x());
                sbg_spawn_player.set_y(all, at, a.position().y());
                sbg_spawn_player.set_z(all, at, a.position().z());
                sbg_spawn_player.set_view(all, at, a.viewDistanceChunks());
                sbg_spawn_player.set_alive(all, at, a.spawnsMobs() ? 1 : 0);
                sbg_spawn_player.set_number(all, at, a.playerId());
            }
            return anchors.size();
        }

        /** Those that live and come by themselves, with the ones about to enter the world: a cycle must not count past what it has just made. */
        private int creatures(MemorySegment out, int cap) {
            creatures = new ArrayList<>();
            for (Entity e : of.entityManager.getAllEntitiesIncludingPending()) {
                if (e.isAlive() && kindOf(e.getType()) != GenerationAbi.SBG_MOB_OTHER) creatures.add(e);
            }
            MemorySegment all = out.reinterpret(cap * sbg_creature.BYTES);
            for (int i = 0; i < Math.min(cap, creatures.size()); i++) {
                Entity e = creatures.get(i);
                Vector3dc position = e.getPosition();
                long at = i * sbg_creature.BYTES;
                sbg_creature.set_x(all, at, position.x());
                sbg_creature.set_y(all, at, position.y());
                sbg_creature.set_z(all, at, position.z());
                sbg_creature.set_kind(all, at, kindOf(e.getType()));
                sbg_creature.set_called(all, at, e.isCommandSpawned() ? 1 : 0);
                sbg_creature.set_stays(all, at, e.despawnsWhenFar() ? 0 : 1);
            }
            return creatures.size();
        }

        private int place(EntityType type, int look, Vector3d at) {
            Entity made = type == EntityType.COW ? of.entityManager.spawnCowWithVariant(at, EntityType.COW.getTextureVariants()[look])
                : of.entityManager.spawnEntity(type, at);
            if (made == null) return -1;
            placed.add(made);
            return placed.size() - 1;
        }

        /** Nothing may be thrown into the native code. */
        private static <T> T ask(T otherwise, Function<Host, T> question) {
            Host now = NOW.get();
            if (now.failure != null) return otherwise; // it failed already: nothing more is made of wrong answers
            try {
                return question.apply(now);
            } catch (RuntimeException e) {
                if (now.failure == null) now.failure = e;
            } catch (Throwable t) {
                LOGGER.error("The spawner could not be answered", t);
            }
            return otherwise;
        }
    }

    private static int kindOf(EntityType type) {
        return switch (type) {
            case COW -> GenerationAbi.SBG_MOB_COW;
            case CHICKEN -> GenerationAbi.SBG_MOB_CHICKEN;
            case SHEEP -> GenerationAbi.SBG_MOB_SHEEP;
            case GOOSE -> GenerationAbi.SBG_MOB_GOOSE;
            case GOBLIN -> GenerationAbi.SBG_MOB_GOBLIN;
            case VESTIGE -> GenerationAbi.SBG_MOB_VESTIGE;
            case BASS -> GenerationAbi.SBG_MOB_BASS;
            default -> GenerationAbi.SBG_MOB_OTHER;
        };
    }
}
