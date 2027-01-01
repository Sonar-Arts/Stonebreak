package com.stonebreak.network.server.recording;

import com.openmason.engine.net.NetAddress;
import com.openmason.engine.net.NetworkClient;
import com.openmason.engine.net.Packet;
import com.openmason.engine.voxel.world.StreamBudget;
import com.openmason.engine.voxel.world.StreamCenter;
import com.openmason.engine.voxel.world.StreamStats;
import com.stonebreak.core.Game;
import com.stonebreak.crafting.SmeltingManager;
import com.stonebreak.crafting.SmeltingRecipeLoader;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.network.EntityReplicationListener;
import com.stonebreak.network.ProtocolVersion;
import com.stonebreak.network.StonebreakProtocol;
import com.stonebreak.network.packet.handshake.HandshakeC2S;
import com.stonebreak.network.packet.handshake.WelcomeS2C;
import com.stonebreak.network.packet.player.CharacterCreationC2S;
import com.stonebreak.network.packet.player.ViewDistanceC2S;
import com.stonebreak.network.packet.world.CubeRequestC2S;
import com.stonebreak.network.server.HarnessClient;
import com.stonebreak.network.server.IntegratedServer;
import com.stonebreak.network.server.ServerLevel;
import com.stonebreak.util.SimClock;
import com.stonebreak.world.World;
import com.stonebreak.world.WorldRandom;
import com.stonebreak.world.save.WorldStorage;

import org.joml.Vector3fc;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.LongStream;

/**
 * Plays a {@link Scene} on a real headless server and writes down everything it did, tick by tick ({@link Recording}):
 * the reference that a ported system is held against. The same scene and seeds give the same text.
 *
 * <p>What a running server leaves to timing is taken away: one thread ticks the server and speaks for the client, the
 * {@link SimClock} moves 50 ms per tick, chance has a fixed seed ({@link WorldRandom}), and the land is loaded before the
 * first tick and stays as it is.
 */
final class SceneRecorder {

    static final long WORLD_SEED = 12L;
    static final long CHANCE_SEED = 478L;

    private static final long TICK_NANOS = 50_000_000L;
    private static final int VIEW_CHUNKS = 4;
    private static final int VIEW_BLOCKS_UP = 64;
    /** The land the client asks for: so many cubes to each side of the spawn's. */
    private static final int CLIENT_CUBES = 1;
    /** The land there is, in blocks from the spawn. The player has to stay well inside it. */
    private static final int LAND_RADIUS = 80;

    private long now = 1_000_000_000L;
    private final IntegratedServer server = new IntegratedServer();
    private final NetworkClient client = new NetworkClient(StonebreakProtocol.registry());
    private final List<Packet> received = new ArrayList<>();

    private SceneRecorder() {
    }

    /** Records {@code scene} into {@code out}; the world is made in {@code home}, an empty folder. */
    static void record(Scene scene, Path home, Appendable out) throws Exception {
        String dataDir = System.getProperty(WorldStorage.DATA_DIR_PROPERTY);
        String chance = System.getProperty(WorldRandom.SEED_PROPERTY);
        SceneRecorder recorder = new SceneRecorder();
        System.setProperty(WorldStorage.DATA_DIR_PROPERTY, home.toString());
        System.setProperty(WorldRandom.SEED_PROPERTY, Long.toString(CHANCE_SEED));
        SimClock.use(() -> recorder.now);
        smelting();
        try {
            recorder.run(scene, new Recording(out));
        } finally {
            SimClock.use(null);
            restore(WorldStorage.DATA_DIR_PROPERTY, dataDir);
            restore(WorldRandom.SEED_PROPERTY, chance);
        }
    }

    /** A running game knows what burns and cooks before it opens a world; a server alone would have cold furnaces. */
    private static void smelting() throws ReflectiveOperationException {
        Game game = Game.getInstance();
        if (game.getSmeltingManager() != null) return;
        SmeltingManager smelting = new SmeltingManager();
        SmeltingRecipeLoader.loadFromSBOs(smelting);
        java.lang.reflect.Field services = Game.class.getDeclaredField("services");
        services.setAccessible(true);
        ((com.stonebreak.core.services.GameServices) services.get(game)).setSmeltingManager(smelting);
    }

    private static void restore(String property, String value) {
        if (value == null) System.clearProperty(property);
        else System.setProperty(property, value);
    }

    private void run(Scene scene, Recording recording) throws Exception {
        NetAddress address = NetAddress.local("scene-recorder");
        server.start(address, null, "recording", WORLD_SEED);
        ServerLevel level = server.worldContext().serverLevel();
        try {
            level.saveService().suspendWrites();
            level.entityManager().addListener(new EntityReplicationListener(() -> server)); // as the game's session does
            client.connect(address);
            send(new HandshakeC2S(ProtocolVersion.CURRENT, "Recorder", "", 0));
            send(new CharacterCreationC2S(HarnessClient.creationJson()));
            WelcomeS2C welcome = join();
            send(new ViewDistanceC2S(VIEW_CHUNKS, VIEW_BLOCKS_UP));

            World world = level.world();
            Stage stage = new Stage(world, this::send, recording, welcome.spawnX(), welcome.spawnY(), welcome.spawnZ());
            recording.header(scene.name(), WORLD_SEED, CHANCE_SEED);
            stage.stand(welcome.spawnX(), welcome.spawnY(), welcome.spawnZ(), 0f);
            server.tick(); // time stands still: it only reads the packets
            settle(level);
            drain();
            received.clear();
            recording.cubes("cubes", world.voxels());
            stage.send(landAround(world.getSpawnPosition())); // else the server tells it of nothing that happens there

            for (int tick = 0; tick < scene.ticks(); tick++) {
                recording.tick(tick);
                scene.play(tick, stage);
                now += TICK_NANOS;
                server.tick();
                drain();
                recording.state(level, server.worldContext().players(), level.entityManager());
                recording.changes(world.voxels(), world.blockStates());
                received.forEach(recording::sent);
                received.clear();
            }
            recording.cubes("end cubes", world.voxels());
        } finally {
            client.shutdown();
            server.stopTicking();
            server.shutdown();
            level.cleanup();
        }
    }

    private void send(Packet packet) {
        if (!client.connection().send(packet, false)) throw new IllegalStateException("not sent: " + packet);
    }

    private void drain() {
        client.drain(e -> {
            switch (e.kind()) {
                case PACKET -> received.add(e.packet());
                case DISCONNECT -> throw new IllegalStateException("the server closed the connection: " + e.reason());
                default -> { }
            }
        });
    }

    private WelcomeS2C join() throws InterruptedException {
        long giveUp = System.nanoTime() + 15_000_000_000L;
        while (System.nanoTime() < giveUp) {
            server.tick();
            drain();
            for (Packet p : received) {
                if (p instanceof WelcomeS2C welcome) return welcome;
            }
            Thread.sleep(1);
        }
        throw new IllegalStateException("never welcomed; got " + received);
    }

    /**
     * Loads and unloads until the land is what {@code centers} ask for. The stream looks again every 200 ms at what can be
     * seen from them; it has settled once three plans in a row changed nothing.
     */
    private static void land(World world, List<StreamCenter> centers) throws InterruptedException {
        long giveUp = System.nanoTime() + 60_000_000_000L;
        world.setStreamBudget(StreamBudget.UNLIMITED);
        world.setStreamCenters(centers);
        StreamStats settled = null;
        while (true) {
            world.updateStreaming();
            StreamStats s = world.stream().stats();
            if (!s.workIdle() || s.planPending() != 0 || (settled != null && s.levelChangesTotal() != settled.levelChangesTotal())) {
                settled = null;
            } else if (settled == null) {
                settled = s;
            } else if (centers.isEmpty() ? s.cubesLoaded() == 0 : s.plansTotal() >= settled.plansTotal() + 3) {
                return;
            }
            if (System.nanoTime() > giveUp) throw new IllegalStateException("the land does not settle: " + s);
            Thread.sleep(1);
        }
    }

    /**
     * Brings the scene to its first tick. What the start left loaded, and half grown in the store, depends on the machine.
     * So all of it goes; a wider stretch of land is completed, its animals (which come once, in the order it happens to
     * load) are taken out, and it goes to the store; and the scene's land comes back from there. From then on it stays as
     * it is ({@link World#holdStream}).
     */
    private void settle(ServerLevel level) throws InterruptedException {
        World world = level.world();
        land(world, List.of());
        land(world, List.of(around(world.getSpawnPosition(), LAND_RADIUS + 64)));
        for (Entity e : List.copyOf(level.entityManager().getAllEntitiesIncludingPending())) {
            level.entityManager().removeEntity(e);
        }
        level.entityManager().update(0f);
        land(world, List.of());
        land(world, List.of(around(world.getSpawnPosition(), LAND_RADIUS)));
        world.holdStream();
        if (!level.entityManager().getAllEntitiesIncludingPending().isEmpty()) {
            throw new IllegalStateException("not empty: " + level.entityManager().getAllEntitiesIncludingPending());
        }
        world.random().restart();
    }

    /** The request for the cubes around {@code p}, as a client's stream sends it. */
    private static CubeRequestC2S landAround(Vector3fc p) {
        long cx = (long) Math.floor(p.x()) >> 5, cy = (long) Math.floor(p.y()) >> 5, cz = (long) Math.floor(p.z()) >> 5;
        LongStream.Builder xyz = LongStream.builder();
        for (long dy = -1; dy <= 1; dy++) {
            for (long dz = -CLIENT_CUBES; dz <= CLIENT_CUBES; dz++) {
                for (long dx = -CLIENT_CUBES; dx <= CLIENT_CUBES; dx++) {
                    xyz.add(cx + dx).add(cy + dy).add(cz + dz);
                }
            }
        }
        return new CubeRequestC2S(xyz.build().toArray());
    }

    private static StreamCenter around(Vector3fc p, int radius) {
        return new StreamCenter((long) Math.floor(p.x()), (long) Math.floor(p.y()), (long) Math.floor(p.z()), radius, radius,
            World.BAND_BELOW, World.BAND_ABOVE);
    }
}
