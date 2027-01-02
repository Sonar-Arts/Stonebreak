package com.stonebreak.network.client;

import com.openmason.engine.net.Packet;
import com.openmason.engine.voxel.world.CubePos;
import com.openmason.engine.voxel.world.CubeStream;
import com.openmason.engine.voxel.world.CubeWorld;
import com.openmason.engine.voxel.world.StreamCenter;
import com.openmason.engine.voxel.world.StreamStats;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.frozen.FrozenClientBlockHandler;
import com.stonebreak.frozen.FrozenClientCubeStreamer;
import com.stonebreak.network.client.handlers.ClientBlockHandler;
import com.stonebreak.network.packet.world.BlockChangeS2C;
import com.stonebreak.network.packet.world.BlockMetaS2C;
import com.stonebreak.network.packet.world.BlockStateNamesS2C;
import com.stonebreak.network.packet.world.BlockStateS2C;
import com.stonebreak.network.packet.world.CubeAckC2S;
import com.stonebreak.network.packet.world.CubeDataS2C;
import com.stonebreak.network.packet.world.CubeHashesC2S;
import com.stonebreak.network.packet.world.CubeRequestC2S;
import com.stonebreak.network.packet.world.CubeUnloadC2S;
import com.stonebreak.network.packet.world.MultiBlockChangeS2C;
import com.stonebreak.util.BlockPos;
import com.stonebreak.world.World;
import com.stonebreak.world.chunk.Cube;
import com.stonebreak.world.generation.TerrainGeneratorType;
import com.stonebreak.world.operations.WorldConfiguration;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.function.LongSupplier;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The client's bookkeeping of cubes in C++ against the Java it replaced ({@link FrozenClientCubeStreamer}, {@link FrozenClientBlockHandler}): two
 * client worlds get the same random packets, frames and ticks; every packet they send, and at the end every cell, has to be the same. Their clocks
 * move on with each look at them, so that also how often each looks is compared (the rate in the acks follows from it).
 */
class ClientCubeStreamerParityTest {

    private static final int STEPS = 300, REACH = 3, LOW = -1, HIGH = 2, TOP = HIGH * 32 + 31;

    /** Moves on by a few microseconds whenever somebody looks. */
    private static final class Clock implements LongSupplier {
        long now = 1_000_000_000L;

        @Override
        public long getAsLong() {
            return now += 7_000;
        }
    }

    /** What both of them can do. */
    private abstract static class Side implements AutoCloseable {
        final Clock clock = new Clock();
        final World world = World.createClientView(new WorldConfiguration(4, 1), 5L, TerrainGeneratorType.STANDARD);
        final List<String> sent = new ArrayList<>();
        final List<CubePos> asked = new ArrayList<>();
        boolean connected = true;

        boolean send(Packet p) {
            sent.add(connected + " " + words(p));
            if (p instanceof CubeRequestC2S r) {
                for (int i = 0; i < r.cubes().length; i += 3) asked.add(new CubePos(r.cubes()[i], r.cubes()[i + 1], r.cubes()[i + 2]));
            }
            return connected;
        }

        abstract void packet(Packet p);

        abstract void pump(long nanos);

        abstract void tick();

        abstract int audit(int most);

        abstract String counts();

        abstract boolean pending(CubePos c);

        abstract void reset();

        @Override
        public void close() {
            reset();
            world.cleanup();
        }
    }

    private static final class Theirs extends Side {
        final FrozenClientCubeStreamer streamer = new FrozenClientCubeStreamer(clock);
        final FrozenClientBlockHandler blocks = new FrozenClientBlockHandler(streamer, () -> world);

        @Override
        void packet(Packet p) {
            switch (p) {
                case CubeDataS2C d -> streamer.accept(d);
                case BlockStateNamesS2C n -> streamer.acceptNames(n);
                case BlockChangeS2C b -> blocks.applyBlockChange(b);
                case MultiBlockChangeS2C m -> blocks.applyMultiBlock(m);
                case BlockMetaS2C m -> blocks.applyBlockMeta(m);
                case BlockStateS2C b -> blocks.applyBlockState(b);
                default -> throw new AssertionError(p);
            }
        }

        @Override
        void pump(long nanos) {
            streamer.pump(world, nanos);
        }

        @Override
        void tick() {
            streamer.clientTick(world, this::send);
        }

        @Override
        int audit(int most) {
            return streamer.sendAudit(world, this::send, most);
        }

        @Override
        String counts() {
            return streamer.queuedRecords() + " " + streamer.columnRecordsWanted() + " " + streamer.columnRecordsRecovered() + " "
                + streamer.cubesInstalled() + " " + streamer.desiredCubesPerTick() + " " + clock.now;
        }

        @Override
        boolean pending(CubePos c) {
            return streamer.isPending(c.x(), c.y(), c.z());
        }

        @Override
        void reset() {
            streamer.reset();
        }
    }

    private static final class Ours extends Side {
        final ClientCubeStreamer streamer = new ClientCubeStreamer(clock);

        Ours() {
            streamer.setStateListener((x, y, z, state, ack) -> ClientBlockHandler.showContents(world, x, y, z, state, ack));
        }

        @Override
        void packet(Packet p) {
            switch (p) {
                case CubeDataS2C d -> streamer.accept(d);
                case BlockStateNamesS2C n -> streamer.acceptNames(n);
                case BlockChangeS2C b -> streamer.applyBlockChange(world, b);
                case MultiBlockChangeS2C m -> streamer.applyMultiBlock(world, m);
                case BlockMetaS2C m -> streamer.applyBlockMeta(world, m);
                case BlockStateS2C b -> streamer.applyBlockState(world, b);
                default -> throw new AssertionError(p);
            }
        }

        @Override
        void pump(long nanos) {
            streamer.pump(world, nanos);
        }

        @Override
        void tick() {
            streamer.clientTick(world, this::send);
        }

        @Override
        int audit(int most) {
            return streamer.sendAudit(world, this::send, most);
        }

        @Override
        String counts() {
            return streamer.queuedRecords() + " " + streamer.columnRecordsWanted() + " " + streamer.columnRecordsRecovered() + " "
                + streamer.cubesInstalled() + " " + streamer.desiredCubesPerTick() + " " + clock.now;
        }

        @Override
        boolean pending(CubePos c) {
            return streamer.isPending(c.x(), c.y(), c.z());
        }

        @Override
        void reset() {
            streamer.reset();
        }
    }

    private static String words(Packet p) {
        return switch (p) {
            case CubeRequestC2S r -> "request " + Arrays.toString(r.cubes());
            // In the order the stream let go of them, which is not the same twice.
            case CubeUnloadC2S u -> "unloaded " + IntStream.range(0, u.cubes().length / 3)
                .mapToObj(i -> new CubePos(u.cubes()[i * 3], u.cubes()[i * 3 + 1], u.cubes()[i * 3 + 2]).toString()).sorted().toList();
            case CubeHashesC2S h -> "hashes " + Arrays.toString(h.cubes()) + " " + Arrays.toString(h.hashes());
            case CubeAckC2S a -> a.toString();
            default -> throw new AssertionError(p);
        };
    }

    private final Random random = new Random(482);
    private final List<BlockType> types = new ArrayList<>();
    private final Map<String, Integer> seen = new TreeMap<>();
    private final List<String> names = new ArrayList<>();
    private World server;
    private Side theirs, ours;
    private int namesTold;
    private boolean away;

    @Test
    void sameForTheSamePackets() throws InterruptedException {
        assumeTrue(CubeStream.isAvailable(), "cv_stream unavailable");
        for (BlockType t : List.of(BlockType.AIR, BlockType.STONE, BlockType.DIRT, BlockType.WATER, BlockType.SNOW, BlockType.CHEST, BlockType.FURNACE,
            BlockType.SAND, BlockType.COBBLESTONE)) types.add(t);
        server = World.createDetached(new WorldConfiguration(4, 1), 5L);
        try (Side a = new Theirs(); Side b = new Ours()) {
            theirs = a;
            ours = b;
            land();
            look(0, 40, 0);
            for (int step = 0; step < STEPS; step++) {
                step();
                same("step " + step);
            }
            a.connected = b.connected = true;
            away = false;
            look(0, 40, 0);
            for (int i = 0; i < 20; i++) {  // everything that is still on its way
                answer(1);
                pump(1_000_000_000L);
                ticks(3);
                settle();
                both(Side::tick);
                same("the end, " + i);
            }
            sameCells();
            assertEquals(theirs.audit(-1), ours.audit(-1));
            same("all checksums");
            a.reset();
            b.reset();
            same("after a reset");
        } finally {
            server.cleanup();
        }
        for (String what : List.of("request", "unloaded", "hashes", "CubeAck", "deferred", "deferred state", "contents", "record wanted", "record recovered", "broken",
            "predicted", "not connected")) {
            assertTrue(seen.getOrDefault(what, 0) > 0, what + " never happened: " + seen);
        }
    }

    private interface Act {
        void on(Side side);
    }

    private void both(Act act) {
        act.on(theirs);
        act.on(ours);
    }

    private void send(Packet p) {
        both(s -> s.packet(p));
    }

    private void count(String what) {
        seen.merge(what, 1, Integer::sum);
    }

    // ---- the server's land --------------------------------------------------------------------------------------------

    private void land() {
        for (int x = -REACH * 32; x < REACH * 32; x += 2) {
            for (int z = -REACH * 32; z < REACH * 32; z += 2) {
                int top = 20 + Math.floorMod(x * 7 + z * 3, 23);
                for (int y = top - 3; y < top; y++) server.setBlockAt(x, y, z, BlockType.STONE);
            }
        }
        // A block that stays at the top of every cube of the upper layer, or an emptied one is known air and may go or stay.
        for (int x = -REACH; x < REACH; x++) {
            for (int z = -REACH; z < REACH; z++) server.setBlockAt(x * 32 + 5, TOP, z * 32 + 5, BlockType.STONE);
        }
        for (int i = 0; i < 400; i++) change();
        for (int i = 1; i <= server.blockStates().size(); i++) names.add(server.blockStates().nameOf(i));
        tellNames();
    }

    private int cell(int low, int high) {
        return low * 32 + random.nextInt((high - low + 1) * 32);
    }

    private static final String[] STATES = {
        "chest:grid=I:1001:3", "chest:grid=", "furnace:state=Lit;in=", "furnace:state=Unlit", "meat_rack:grid=I:1002:1", "^facing=WEST", "x^facing=EAST",
        "a new look", "", null, "door:open"};

    /** One change of the server's land, and the packet that tells of it. */
    private Packet change() {
        long x = cell(-REACH, REACH - 1), y = Math.min(TOP - 1, cell(LOW, HIGH)), z = cell(-REACH, REACH - 1);
        int places = y >> 4 == TOP >> 4 ? 0xFEF : 0xFFF;  // not the one at the top
        switch (random.nextInt(5)) {
            case 0 -> {
                BlockType t = types.get(random.nextInt(types.size()));
                server.setBlockAt(x, y, z, t);
                return new BlockChangeS2C(x, y, z, random.nextInt(20) == 0 ? (short) 31_999 : (short) t.getId());
            }
            case 1 -> {
                int[] packed = new int[1 + random.nextInt(12)];
                for (int i = 0; i < packed.length; i++) packed[i] = (random.nextInt(4096) & places) << 16 | types.get(random.nextInt(types.size())).getId();
                return new MultiBlockChangeS2C(x >> 4, y >> 4, z >> 4, packed);
            }
            case 2, 3 -> {
                boolean snow = random.nextBoolean();
                int[] packed = new int[1 + random.nextInt(12)];
                for (int i = 0; i < packed.length; i++) packed[i] = (random.nextInt(4096) & places) << 16 | random.nextInt(snow ? 11 : 19);
                return new BlockMetaS2C(x >> 4, y >> 4, z >> 4, snow ? BlockMetaS2C.KIND_SNOW_LAYERS : BlockMetaS2C.KIND_WATER_LEVEL, packed);
            }
            default -> {
                String state = STATES[random.nextInt(STATES.length)];
                server.setBlockStateAt(x, y, z, state);
                return new BlockStateS2C(x, y, z, state, random.nextInt(4));
            }
        }
    }

    private void tellNames() {
        List<String> fresh = names.subList(namesTold, names.size());
        send(new BlockStateNamesS2C(namesTold + 1, List.copyOf(fresh)));
        namesTold = names.size();
    }

    private CubeDataS2C.Column column(long cx, long cz) {
        byte[] bytes = server.voxels().encodeColumn(cx, cz);
        return bytes == null ? null : new CubeDataS2C.Column(cx, cz, bytes);
    }

    private CubeDataS2C.CubeRecord cube(CubePos c) {
        byte[] bytes = server.voxels().encode(c.x(), c.y(), c.z(), CubeWorld.PARTS_NETWORK);
        if (bytes == null) return null;
        Cube cube = server.getCube(c.x(), c.y(), c.z());
        Map<Integer, String> states = cube.payloadStates();
        if (random.nextInt(60) == 0) {
            bytes = Arrays.copyOf(bytes, bytes.length / 2);
            count("broken");
        }
        return new CubeDataS2C.CubeRecord(c.x(), c.y(), c.z(), bytes, states.keySet().stream().mapToInt(i -> i).toArray(), states.values().toArray(new String[0]));
    }

    /** Answers what the clients asked for, most of it; a column's record may be missing. */
    private void answer(double part) {
        List<CubeDataS2C.Column> columns = new ArrayList<>();
        List<CubeDataS2C.CubeRecord> cubes = new ArrayList<>();
        for (CubePos c : ours.asked) {
            if (random.nextDouble() >= part) continue;
            // Only with the cube that has the top of the land: below it a column without a record looks lower than it is, and a stream may let go of
            // what lies above before it learns better.
            CubeDataS2C.Column column = part < 1 && c.y() == HIGH && random.nextInt(3) == 0 ? null : column(c.x(), c.z());
            if (column != null) columns.add(column);
            CubeDataS2C.CubeRecord cube = cube(c);
            if (cube != null) cubes.add(cube);
            if (cube != null && random.nextInt(12) == 0) cubes.add(cube(c));
        }
        both(s -> s.asked.clear());
        if (random.nextInt(30) == 0) columns.add(new CubeDataS2C.Column(0, 0, new byte[] {1, 2, 3}));
        send(new CubeDataS2C(columns, cubes));
    }

    // ---- what happens -------------------------------------------------------------------------------------------------

    /**
     * At the land, or so far from it that all of it goes: of what lies at the edge of a view, how fast a stream's threads are decides what stays.
     */
    private void look(long x, long y, long z) {
        List<StreamCenter> at = List.of(new StreamCenter(x, y, z, 160, 160, World.BAND_BELOW, World.BAND_ABOVE));
        both(s -> s.world.setStreamCenters(at));
    }

    private void pump(long nanos) {
        both(s -> s.pump(nanos));
    }

    private void ticks(int n) {
        for (int i = 0; i < n; i++) both(s -> s.world.tickStream());
    }

    private void step() throws InterruptedException {
        switch (random.nextInt(14)) {
            case 0 -> answer(0.9);
            case 1 -> {
                answer(0.5);
                pump(random.nextInt(8) * 20_000L);
            }
            case 2, 3, 4 -> {
                for (int i = random.nextInt(20); i >= 0; i--) {
                    Packet p = change();
                    count(p);
                    send(p);
                }
            }
            case 5 -> pump(random.nextInt(2_000_000));
            case 6 -> ticks(1 + random.nextInt(3));
            case 7 -> {
if (!away && random.nextInt(3) != 0) break;
                away = !away;
                look(away ? 2000 : 0, away && random.nextBoolean() ? 5000 : 40, 0);
            }
            case 8 -> {
                names.add("look " + names.size());
                if (random.nextInt(3) == 0) tellNames();
                if (random.nextInt(8) == 0) send(new BlockStateNamesS2C(names.size() + 5, List.of("too far")));
            }
            case 9 -> {  // a player builds, and the client is ahead of the server
                if (away) break;
                long x = cell(-1, 0), y = cell(HIGH + 1, HIGH + 1), z = cell(-1, 0);
                long before = ours.world.getLoadedCubeCount();
                both(s -> {
                    if (s.world.ensureCube(x >> 5, y >> 5, z >> 5) == null) return;
                    s.world.setBlockAt(x, y, z, BlockType.COBBLESTONE);
                    s.world.setBlockStateAt(x, y, z, "only here " + (x & 7));
                });
                if (ours.world.getLoadedCubeCount() > before) count("predicted");
                both(Side::tick);
                // Whether a stream keeps a cube that the server does not know is not the same twice.
                away = true;
                look(2000, 40, 0);
            }
            case 10 -> {
                long later = (long) (random.nextDouble() * 3e9);
                both(s -> s.clock.now += later);
            }
            case 11 -> {
                boolean connected = random.nextInt(4) != 0;
                if (!connected) count("not connected");
                both(s -> s.connected = connected);
            }
            case 12 -> assertEquals(theirs.audit(20), ours.audit(20));
            default -> { }
        }
        String[] counts = ours.counts().split(" ");
        if (!counts[1].equals("0")) count("record wanted");
        if (!counts[2].equals("0")) count("record recovered");
        settle();
        both(Side::tick);
        for (String line : ours.sent) count(line.replaceAll("^(true|false) ", "").split("[ \\[]")[0].replace("C2S", ""));
    }

    private void count(Packet p) {
        CubePos at = switch (p) {
            case BlockChangeS2C b -> new CubePos(b.x() >> 5, b.y() >> 5, b.z() >> 5);
            case BlockStateS2C b -> new CubePos(b.x() >> 5, b.y() >> 5, b.z() >> 5);
            case MultiBlockChangeS2C m -> new CubePos(m.sectionX() >> 1, m.sectionY() >> 1, m.sectionZ() >> 1);
            case BlockMetaS2C m -> new CubePos(m.sectionX() >> 1, m.sectionY() >> 1, m.sectionZ() >> 1);
            default -> throw new AssertionError(p);
        };
        if (!ours.pending(at)) return;
        count("deferred");
        if (p instanceof BlockStateS2C) count("deferred state");
    }

    /** Until both streams have planned with what they have, and miss the same: their planners are threads of their own. */
    private void settle() throws InterruptedException {
        long deadline = System.nanoTime() + 20_000_000_000L;
        for (int still = 0; still < 4; ) {
            ticks(1);
            boolean same = idle(theirs) && idle(ours) && (!away || ours.world.getLoadedCubeCount() == 0) && theirs.world.getLoadedCubeCount() == ours.world.getLoadedCubeCount()
                && Arrays.equals(theirs.world.stream().missing(), ours.world.stream().missing());
            still = same ? still + 1 : 0;
            assertTrue(System.nanoTime() < deadline, () -> "the streams do not agree: " + difference());
            if (!same) Thread.sleep(1);
        }
    }

    private String difference() {
        List<CubePos> a = new ArrayList<>(cubes(theirs)), b = new ArrayList<>(cubes(ours));
        a.removeAll(cubes(ours));
        b.removeAll(cubes(theirs));
        return "only in theirs " + a + ", only in ours " + b + "; " + theirs.world.streamStats() + ", " + ours.world.streamStats();
    }

    private static List<CubePos> cubes(Side s) {
        return s.world.getLoadedCubes().stream().map(Cube::pos).toList();
    }

    private static boolean idle(Side s) {
        StreamStats stats = s.world.streamStats();
        return stats.cubesMeshing() == 0 && stats.meshesPending() == 0 && stats.unloadsPending() == 0 && stats.planPending() == 0;
    }

    private void same(String when) {
        assertEquals(theirs.sent, ours.sent, when);
        assertEquals(theirs.counts(), ours.counts(), when);
        both(s -> s.sent.clear());
        for (int i = 0; i < 20; i++) {
            CubePos c = new CubePos(random.nextInt(2 * REACH) - REACH, LOW + random.nextInt(HIGH - LOW + 2), random.nextInt(2 * REACH) - REACH);
            assertEquals(theirs.pending(c), ours.pending(c), when + ", " + c);
        }
    }

    private void sameCells() {
        assertEquals(theirs.world.blockStates().names(), ours.world.blockStates().names());
        List<CubePos> cubes = cubes(theirs);
        assertEquals(cubes, cubes(ours));
        assertTrue(cubes.size() > 20, "only " + cubes.size() + " cubes");
        for (CubePos c : cubes) {
            assertArrayEquals(theirs.world.voxels().encode(c.x(), c.y(), c.z(), CubeWorld.PARTS_NETWORK),
                ours.world.voxels().encode(c.x(), c.y(), c.z(), CubeWorld.PARTS_NETWORK), c.toString());
            assertArrayEquals(theirs.world.voxels().encodeColumn(c.x(), c.z()), ours.world.voxels().encodeColumn(c.x(), c.z()), c.toString());
            Cube a = theirs.world.getCube(c.x(), c.y(), c.z()), b = ours.world.getCube(c.x(), c.y(), c.z());
            assertEquals(a.payloadStates(), b.payloadStates(), c.toString());
            assertArrayEquals(a.encodeBlob(), b.encodeBlob(), c.toString());
        }
        assertEquals(contents(theirs.world), contents(ours.world));
    }

    private String contents(World world) {
        StringBuilder out = new StringBuilder();
        for (int x = -REACH * 32; x < REACH * 32; x++) {
            for (int y = LOW * 32; y < (HIGH + 1) * 32; y++) {
                for (int z = -REACH * 32; z < REACH * 32; z++) {
                    BlockPos p = new BlockPos(x, y, z);
                    var chest = world.getChestRegistry().get(p);
                    var rack = world.getMeatRackRegistry().get(p);
                    var furnace = world.getFurnaceRegistry().get(p);
                    if (chest == null && rack == null && furnace == null) continue;
                    count("contents");
                    out.append(p).append(chest == null ? "" : chest.toStateString()).append(rack == null ? "" : rack.toStateString())
                        .append(furnace == null ? "" : furnace.toStateString()).append('\n');
                }
            }
        }
        return out.toString();
    }
}
