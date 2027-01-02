package com.stonebreak.network.server.recording;

import com.openmason.engine.net.NetAddress;
import com.openmason.engine.net.NetworkClient;
import com.openmason.engine.net.NetworkServer;
import com.openmason.engine.net.Packet;
import com.openmason.engine.net.PacketBuffer;
import com.openmason.engine.net.PacketDirection;
import com.openmason.engine.net.ServerConnection;
import com.openmason.engine.voxel.world.StreamBudget;
import com.openmason.engine.voxel.world.StreamCenter;
import com.openmason.engine.voxel.world.StreamStats;
import com.stonebreak.core.Game;
import com.stonebreak.crafting.SmeltingManager;
import com.stonebreak.crafting.SmeltingRecipeLoader;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntitySpawner;
import com.stonebreak.mobs.sbe.SbeEntityRegistry;
import com.stonebreak.network.EntityReplicationListener;
import com.stonebreak.network.MultiplayerSession;
import com.stonebreak.network.ProtocolVersion;
import com.stonebreak.network.StonebreakProtocol;
import com.stonebreak.network.packet.handshake.HandshakeC2S;
import com.stonebreak.network.packet.handshake.KeepAliveS2C;
import com.stonebreak.network.packet.handshake.NeedsCharacterCreationS2C;
import com.stonebreak.network.packet.handshake.WelcomeS2C;
import com.stonebreak.network.packet.player.CharacterCreationC2S;
import com.stonebreak.network.packet.player.ViewDistanceC2S;
import com.stonebreak.network.packet.world.CubeRequestC2S;
import com.stonebreak.network.server.HarnessClient;
import com.stonebreak.network.server.IntegratedServer;
import com.stonebreak.network.server.ServerLevel;
import com.stonebreak.network.server.ServerPlayer;
import com.stonebreak.network.server.ServerWorldContext;
import com.stonebreak.util.SimClock;
import com.stonebreak.world.World;
import com.stonebreak.world.WorldRandom;
import com.stonebreak.world.save.SaveService;
import com.stonebreak.world.save.WorldStorage;

import org.joml.Vector3d;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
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
    static final int VIEW_CHUNKS = 4;
    static final int VIEW_BLOCKS_UP = 64;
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
    /** What each tick of the scene took, nanoseconds. */
    private final List<Long> took = new ArrayList<>();
    private final List<Client> clients = new ArrayList<>();
    /** What the server gave guests to come back with, by name. */
    private final Map<String, String> secrets = new HashMap<>();
    private World world;

    private SceneRecorder() {
    }

    /**
     * One who plays, and what it was sent since the last tick. One over TCP is waited for, in both directions, so that
     * it is no later than one inside this process.
     */
    private final class Client implements Stage.Line {
        final int index;
        final boolean remote;
        final NetworkClient net = new NetworkClient(StonebreakProtocol.registry());
        final List<Packet> received = new ArrayList<>();
        /** The server's end, once it knows of it. */
        ServerConnection far;
        private String name = "";
        private long asked;
        /** Its handshake was sent, and its player has been among the others since. */
        private boolean greeted, joined;
        /** By either end; and whether the recording says so. */
        private boolean closed, told;
        private boolean marked;

        Client(boolean remote) {
            this.index = clients.size();
            this.remote = remote;
            net.connect(remote ? NetAddress.tcp("127.0.0.1", server.tcpPort()) : ADDRESS);
        }

        @Override
        public void send(Packet packet) {
            if (packet instanceof HandshakeC2S hello && !greeted) { // a second one is not listened to
                name = hello.username();
                greeted = true;
            }
            long before = tcpPacketsIn();
            if (!net.connection().send(remote ? packet : afterTheWire(packet), false)) throw new IllegalStateException("not sent: " + packet);
            if (remote) await("the server to have " + packet, () -> tcpPacketsIn() > before);
        }

        @Override
        public void hangUp() {
            net.connection().close();
            closed = told = true;
            await("the server to see it gone", () -> !far.isActive());
        }

        @Override
        public boolean isOpen() {
            return !closed;
        }

        @Override
        public ServerPlayer self() {
            return server.worldContext().player(ServerWorldContext.stablePlayerIdFor(name));
        }

        @Override
        public String secretOf(String name) {
            return secrets.getOrDefault(name, "");
        }

        @Override
        public long asked() {
            return asked;
        }

        @Override
        public Stage another(boolean remote) {
            recording.input("connect " + clients.size() + (remote ? " remote" : " local"));
            Client client = connect(remote);
            Stage own = new Stage(client.index, recording, () -> restart = true, stage.x0 + 0.5, stage.y0, stage.z0 + 0.5);
            own.play(level, client);
            return own;
        }

        /** Takes what the server has sent until now. */
        void settle() {
            if (remote && !closed) {
                boolean sent = far.send(new KeepAliveS2C(MARK, 0), false); // not to one that is being closed: its end comes then
                await("what was sent to " + index, () -> {
                    drain();
                    return closed || sent && marked && (far.isWritable() || !far.isActive());
                });
                marked = false;
            }
            drain();
            if (self() != null && self().connection() == far) joined = true;
        }

        private void drain() {
            net.drain(e -> {
                switch (e.kind()) {
                    case PACKET -> {
                        if (e.packet() instanceof KeepAliveS2C k) {
                            if (k.nonce() == MARK) {
                                marked = true;
                                return;
                            }
                            asked = k.nonce();
                        }
                        if (e.packet() instanceof WelcomeS2C w && !w.clientSecret().isEmpty()) {
                            secrets.put(name, w.clientSecret());
                            recording.secret(w.clientSecret());
                        }
                        received.add(e.packet());
                    }
                    case DISCONNECT -> closed = true;
                    default -> { }
                }
            });
        }

        /** Its record is being read: the server goes on with it in a tick of its own. */
        boolean isAwaited() {
            return remote && greeted && !joined && !closed;
        }
    }

    /** A packet as the server would read it: a position is a cell and a float there, and the recording has no more of it. Inside a process it is not encoded. */
    private static Packet afterTheWire(Packet packet) {
        PacketBuffer buffer = new PacketBuffer();
        StonebreakProtocol.registry().encode(PacketDirection.SERVERBOUND, packet, buffer);
        return StonebreakProtocol.registry().decode(PacketDirection.SERVERBOUND, StonebreakProtocol.registry().idOf(PacketDirection.SERVERBOUND, packet.getClass()), buffer);
    }

    /** The number of a packet by which a client sees that it has all before it. */
    private static final long MARK = Long.MIN_VALUE;

    private interface Condition {
        boolean holds();
    }

    private static void await(String what, Condition condition) {
        long giveUp = System.nanoTime() + 20_000_000_000L;
        while (!condition.holds()) {
            if (System.nanoTime() > giveUp) throw new IllegalStateException("waited too long for " + what);
            Thread.onSpinWait();
        }
    }

    private static <T> T field(Class<?> of, Object in, String name, Class<T> type) {
        try {
            java.lang.reflect.Field f = of.getDeclaredField(name);
            f.setAccessible(true);
            return type.cast(f.get(in));
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private long tcpPacketsIn() {
        return field(IntegratedServer.class, server, "networkServer", NetworkServer.class).stats().packetsIn();
    }

    private Client connect(boolean remote) {
        if (remote && level.saveService().areWritesSuspended()) { // a guest is saved when he leaves
            level.saveService().stopAutoSave();
            level.saveService().resumeWrites();
        }
        Client client = new Client(remote);
        clients.add(client);
        return client;
    }

    /**
     * The server's tick, and nothing left on its way after it. Records are read from the disk by other threads, which may not
     * be done within the tick that asked: they begin after it, and are waited for.
     */
    private void tick() {
        CountDownLatch over = new CountDownLatch(1);
        if (clients.stream().anyMatch(Client::isAwaited)) {
            ThreadPoolExecutor readers = field(SaveService.class, level.saveService(), "loadPool", ThreadPoolExecutor.class);
            for (int i = 0; i < readers.getMaximumPoolSize(); i++) {
                readers.execute(() -> {
                    try {
                        over.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });
            }
        }
        long from = System.nanoTime();
        try {
            server.tick();
        } finally {
            over.countDown();
        }
        took.add(System.nanoTime() - from);
        List<ServerConnection> ends = server.worldContext().connections().all().stream()
            .filter(c -> clients.stream().noneMatch(k -> k.far == c))
            .sorted(Comparator.comparingInt((ServerConnection c) -> c.toString().length()).thenComparing(ServerConnection::toString)).toList(); // by number
        int next = 0;
        for (Client c : clients) if (c.far == null && next < ends.size()) c.far = ends.get(next++);
        clients.forEach(Client::settle);
        long awaited = clients.stream().filter(Client::isAwaited).count();
        Collection<?> ready = field(IntegratedServer.class, server, "tickTasks", ConcurrentLinkedQueue.class);
        await("the records of those who join", () -> ready.size() >= awaited);
    }

    /** Records {@code scene} into {@code out}; the world is made in {@code home}, an empty folder. */
    static void record(Scene scene, Path home, Appendable out) throws Exception {
        String dataDir = System.getProperty(WorldStorage.DATA_DIR_PROPERTY);
        String chance = System.getProperty(WorldRandom.SEED_PROPERTY);
        String wild = System.getProperty(EntitySpawner.WILD_PROPERTY);
        SceneRecorder recorder = new SceneRecorder();
        System.setProperty(WorldStorage.DATA_DIR_PROPERTY, home.toString());
        System.setProperty(WorldRandom.SEED_PROPERTY, Long.toString(CHANCE_SEED));
        if (scene.quiet()) System.setProperty(EntitySpawner.WILD_PROPERTY, "off");
        SimClock.use(() -> recorder.now);
        smelting();
        try {
            recorder.run(scene, new Recording(out));
        } finally {
            SimClock.use(null);
            session(null);
            restore(WorldStorage.DATA_DIR_PROPERTY, dataDir);
            restore(WorldRandom.SEED_PROPERTY, chance);
            restore(EntitySpawner.WILD_PROPERTY, wild);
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
            client.settle();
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
            recording.header(scene, world.getSeed(), CHANCE_SEED, new Vector3f(world.getSpawnPosition()));
            join(scene);
            settle(level);
            begin();
            took.clear();
            for (int tick = 0; tick < scene.ticks(); tick++) {
                recording.tick(tick);
                scene.play(tick, stage);
                if (restart) {
                    restart = false;
                    restart(scene);
                }
                now += TICK_NANOS;
                tick();
                recording.state(level, server.worldContext().players(), level.entityManager());
                recording.changes(world.voxels(), world.blockStates());
                for (Client c : clients) {
                    for (Packet p : c.received) recording.sent(c.index, p);
                    c.received.clear();
                    if (c.closed && !c.told) recording.closed(c.index);
                    c.told |= c.closed;
                }
            }
            recording.cubes("end cubes", world.voxels());
            List<Long> sorted = took.stream().sorted().toList();
            System.out.printf(java.util.Locale.ROOT, "TICKS %s: median %.3f ms, 95%% %.3f ms, mean %.3f ms%n", scene.name(), sorted.get(sorted.size() / 2) / 1e6,
                sorted.get(sorted.size() * 95 / 100) / 1e6, took.stream().mapToLong(Long::longValue).average().orElse(0) / 1e6);
        } finally {
            close();
        }
    }

    private void open(Scene scene) throws Exception {
        session(server);
        server.start(ADDRESS, NetAddress.tcp("127.0.0.1", 0), "recording", scene.place() == null ? WORLD_SEED : scene.place().seed());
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

    private void join(Scene scene) {
        for (int i = 0; i < scene.players(); i++) {
            boolean remote = scene.remote(i);
            if (remote) recording.input("connect " + i + " remote");
            Client client = connect(remote);
            String name = i == 0 ? "Recorder" : "Second";
            send(client, new HandshakeC2S(ProtocolVersion.CURRENT, name, client.secretOf(name), 0));
            if (remote) { // asked for a character, unless the server has one for the name
                if (answer(client, p -> p instanceof NeedsCharacterCreationS2C || p instanceof WelcomeS2C) instanceof NeedsCharacterCreationS2C) {
                    send(client, new CharacterCreationC2S(HarnessClient.creationJson()));
                }
            } else {
                send(client, new CharacterCreationC2S(HarnessClient.creationJson()));
            }
            WelcomeS2C welcome = (WelcomeS2C) answer(client, WelcomeS2C.class::isInstance);
            send(client, new ViewDistanceC2S(VIEW_CHUNKS, VIEW_BLOCKS_UP));
            Stage own = i == 0 ? stage : stage.other();
            if (own == null) {
                Vector3d at = scene.place() == null ? new Vector3d(welcome.spawnX(), welcome.spawnY(), welcome.spawnZ())
                    : new Vector3d(world.getSpawnPosition());
                own = new Stage(i, recording, () -> restart = true, at.x, at.y, at.z);
                if (i == 0) stage = own;
                else stage.setOther(own);
            }
            own.play(level, client);
            own.stand(own.x(), own.y(), own.z(), 0f);
        }
        tick(); // time stands still: it only reads the packets
    }

    private void send(Client client, Packet packet) {
        recording.input(client.index, packet);
        client.send(packet);
    }

    /** The land is as it will be: what is there, and the clients ask for it. */
    private void begin() {
        clients.forEach(c -> c.received.clear());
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

    /** Until the server has told {@code client} one of these. */
    private Packet answer(Client client, Predicate<Packet> wanted) {
        for (int tries = 0; tries < 20; tries++) {
            tick();
            for (Packet p : client.received) if (wanted.test(p)) return p;
        }
        throw new IllegalStateException("no answer; got " + client.received);
    }

    /**
     * Loads and unloads until the land is what {@code centers} ask for. The stream looks again every 200 ms at what can be
     * seen from them; it has settled once three plans in a row changed nothing. On a busy machine it happens that two plans go on taking turns:
     * then all of it goes and is asked for again.
     */
    private static void land(World world, List<StreamCenter> centers) throws InterruptedException {
        for (int tries = 0; !settles(world, centers, tries < 4 ? 15 : 60); tries++) settles(world, List.of(), 60);
    }

    private static boolean settles(World world, List<StreamCenter> centers, int seconds) throws InterruptedException {
        long giveUp = System.nanoTime() + seconds * 1_000_000_000L;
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
                return true;
            }
            if (System.nanoTime() > giveUp) {
                if (seconds >= 60) throw new IllegalStateException("the land does not settle: " + s);
                return false;
            }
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
    static CubeRequestC2S landAround(Vector3fc p) {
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
