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
import com.stonebreak.mobs.sbe.SbeEntityRegistry;
import com.stonebreak.network.EntityReplicationListener;
import com.stonebreak.network.MultiplayerSession;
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
import com.stonebreak.network.server.ServerPlayer;
import com.stonebreak.util.SimClock;
import com.stonebreak.world.World;
import com.stonebreak.world.WorldRandom;
import com.stonebreak.world.save.WorldStorage;

import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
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

    private static final NetAddress ADDRESS = NetAddress.local("scene-recorder");
    private static final long TICK_NANOS = 50_000_000L;
    private static final int VIEW_CHUNKS = 4;
    private static final int VIEW_BLOCKS_UP = 64;
    /** The land the client asks for: so many cubes to each side of the spawn's. */
    private static final int CLIENT_CUBES = 1;
    /** The land there is, in blocks from the spawn. The player has to stay well inside it. */
    private static final int LAND_RADIUS = 80;

    private long now = 1_000_000_000L;
    private IntegratedServer server = new IntegratedServer();
    private ServerLevel level;
    private Recording recording;
    private Stage stage;
    private boolean restart;
    private final List<Client> clients = new ArrayList<>();
    private World world;

    private SceneRecorder() {
    }

    /** One who plays, and what it was sent since the last tick. */
    private static final class Client {
        final NetworkClient net = new NetworkClient(StonebreakProtocol.registry());
        final List<Packet> received = new ArrayList<>();

        void send(Packet packet) {
            if (!net.connection().send(packet, false)) throw new IllegalStateException("not sent: " + packet);
        }

        void drain() {
            net.drain(e -> {
                switch (e.kind()) {
                    case PACKET -> received.add(e.packet());
                    case DISCONNECT -> throw new IllegalStateException("the server closed the connection: " + e.reason());
                    default -> { }
                }
            });
        }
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
            session(null);
            restore(WorldStorage.DATA_DIR_PROPERTY, dataDir);
            restore(WorldRandom.SEED_PROPERTY, chance);
        }
    }

    /**
     * How long ticks take: the scene plays to its end, {@code warm} more go by, and then {@code ticks} are timed twice: the whole
     * server's, and {@code EntityManager.update} by itself. Nanoseconds, in the order they were taken.
     */
    static Times time(Scene scene, int warm, int ticks, Path home) throws Exception {
        System.setProperty(WorldStorage.DATA_DIR_PROPERTY, home.toString());
        System.setProperty(WorldRandom.SEED_PROPERTY, Long.toString(CHANCE_SEED));
        SceneRecorder r = new SceneRecorder();
        SimClock.use(() -> r.now);
        smelting();
        r.recording = new Recording(new StringBuilder());
        try {
            r.open(scene);
            r.join(scene);
            r.settle(r.level);
            r.begin();
            for (int tick = 0; tick < scene.ticks() + warm; tick++) {
                if (tick < scene.ticks()) scene.play(tick, r.stage);
                r.whole();
            }
            long[] whole = new long[ticks], entities = new long[ticks];
            for (int i = 0; i < ticks; i++) whole[i] = r.whole();
            for (int i = 0; i < ticks; i++) {
                r.now += TICK_NANOS;
                long from = System.nanoTime();
                r.level.entityManager().update(TICK_NANOS / 1e9f);
                entities[i] = System.nanoTime() - from;
            }
            java.util.TreeMap<String, Integer> kinds = new java.util.TreeMap<>();
            for (Entity e : r.level.entityManager().getAllEntities()) kinds.merge(e.getType().name(), 1, Integer::sum);
            return new Times(whole, entities, kinds.toString());
        } finally {
            r.close();
            SimClock.use(null);
            session(null);
        }
    }

    record Times(long[] whole, long[] entities, String kinds) {}

    private long whole() {
        now += TICK_NANOS;
        long from = System.nanoTime();
        server.tick();
        long took = System.nanoTime() - from;
        for (Client client : clients) {
            client.drain();
            client.received.clear();
        }
        return took;
    }

    /** A running game knows what burns and cooks before it opens a world; a server alone would have cold furnaces. */
    private static void smelting() throws ReflectiveOperationException {
        Game game = Game.getInstance();
        if (game.getSmeltingManager() != null) return;
        SbeEntityRegistry.scanAndLoad(); // and where its creatures can be hit: on their models
        SmeltingManager smelting = new SmeltingManager();
        SmeltingRecipeLoader.loadFromSBOs(smelting);
        java.lang.reflect.Field services = Game.class.getDeclaredField("services");
        services.setAccessible(true);
        ((com.stonebreak.core.services.GameServices) services.get(game)).setSmeltingManager(smelting);
    }

    /** Picking up, and the credit for a burn or an arrow, go through the session the game runs its server in. */
    private static void session(IntegratedServer server) throws ReflectiveOperationException {
        java.lang.reflect.Field field = MultiplayerSession.class.getDeclaredField("server");
        field.setAccessible(true);
        field.set(null, server);
    }

    private static void restore(String property, String value) {
        if (value == null) System.clearProperty(property);
        else System.setProperty(property, value);
    }

    private void run(Scene scene, Recording recording) throws Exception {
        this.recording = recording;
        try {
            open(scene);
            recording.header(scene.name(), world.getSeed(), CHANCE_SEED);
            join(scene);
            settle(level);
            begin();
            for (int tick = 0; tick < scene.ticks(); tick++) {
                recording.tick(tick);
                scene.play(tick, stage);
                if (restart) {
                    restart = false;
                    restart(scene);
                }
                now += TICK_NANOS;
                server.tick();
                clients.forEach(Client::drain);
                recording.state(level, server.worldContext().players(), level.entityManager());
                recording.changes(world.voxels(), world.blockStates());
                for (int i = 0; i < clients.size(); i++) {
                    for (Packet p : clients.get(i).received) recording.sent(i, p);
                    clients.get(i).received.clear();
                }
            }
            recording.cubes("end cubes", world.voxels());
        } finally {
            close();
        }
    }

    private void open(Scene scene) throws Exception {
        session(server);
        server.start(ADDRESS, null, "recording", scene.place() == null ? WORLD_SEED : scene.place().seed());
        level = server.worldContext().serverLevel();
        level.saveService().suspendWrites();
        level.entityManager().addListener(new EntityReplicationListener(() -> server)); // as the game's session does
        world = level.world();
        Scene.Place place = scene.place();
        if (place != null) {
            world.setSpawnPosition(new Vector3f(place.x() + 0.5f, world.terrain().getFinalTerrainHeightAt(place.x(), place.z()) + 1, place.z() + 0.5f));
        }
    }

    private void close() {
        for (Client client : clients) client.net.shutdown();
        clients.clear();
        server.stopTicking();
        if (level == null) return;
        server.shutdown();
        level.cleanup();
    }

    private void join(Scene scene) throws InterruptedException {
        for (int i = 0; i < scene.players(); i++) {
            Client client = new Client();
            clients.add(client);
            client.net.connect(ADDRESS);
            client.send(new HandshakeC2S(ProtocolVersion.CURRENT, i == 0 ? "Recorder" : "Second", "", 0));
            client.send(new CharacterCreationC2S(HarnessClient.creationJson()));
            WelcomeS2C welcome = join(client);
            client.send(new ViewDistanceC2S(VIEW_CHUNKS, VIEW_BLOCKS_UP));
            ServerPlayer self = server.worldContext().player(welcome.playerId());
            Stage own = i == 0 ? stage : stage.other();
            if (own == null) {
                Vector3d at = scene.place() == null ? new Vector3d(welcome.spawnX(), welcome.spawnY(), welcome.spawnZ())
                    : new Vector3d(world.getSpawnPosition());
                own = new Stage(i, recording, () -> restart = true, at.x, at.y, at.z);
                if (i == 0) stage = own;
                else stage.setOther(own);
            }
            own.play(level, self, client::send);
            own.stand(own.x(), own.y(), own.z(), 0f);
        }
        server.tick(); // time stands still: it only reads the packets
    }

    /** The land is as it will be: what is there, and the clients ask for it. */
    private void begin() {
        for (Client client : clients) {
            client.drain();
            client.received.clear();
        }
        recording.cubes("cubes", world.voxels());
        stage.send(landAround(world.getSpawnPosition())); // else the server tells it of nothing that happens there
        if (stage.other() != null) stage.other().send(landAround(world.getSpawnPosition()));
    }

    /** The world is saved and closed, and opened again by another server. */
    private void restart(Scene scene) throws Exception {
        level.saveService().resumeWrites();
        level.saveService().saveAll().get(60, TimeUnit.SECONDS);
        close();
        server = new IntegratedServer();
        open(scene);
        join(scene);
        land(world, List.of());
        land(world, List.of(around(world.getSpawnPosition(), LAND_RADIUS)));
        // Those who live there came with their cubes, in whatever order these were read. Holding the land lets everything
        // meet the cubes once more, by position: they come again, and in that order.
        for (Entity e : List.copyOf(level.entityManager().getAllEntitiesIncludingPending())) level.entityManager().removeEntity(e);
        world.holdStream();
        begin();
    }

    private WelcomeS2C join(Client client) throws InterruptedException {
        long giveUp = System.nanoTime() + 15_000_000_000L;
        while (System.nanoTime() < giveUp) {
            server.tick();
            clients.forEach(Client::drain);
            for (Packet p : client.received) {
                if (p instanceof WelcomeS2C welcome) return welcome;
            }
            Thread.sleep(1);
        }
        throw new IllegalStateException("never welcomed; got " + client.received);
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
