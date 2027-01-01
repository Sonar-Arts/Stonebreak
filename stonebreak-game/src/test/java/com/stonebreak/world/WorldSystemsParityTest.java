package com.stonebreak.world;

import com.openmason.engine.voxel.world.CubePos;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.frozen.FrozenWorld;
import com.stonebreak.util.SimClock;
import com.stonebreak.world.operations.WorldConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Water, leaves, plants and soil in C++ against the Java they replaced ({@link FrozenWorld}): the same random edits and the same time for both, and
 * everything is compared as it goes: cells, what was reported, what fell off, and what is saved of each cube.
 */
class WorldSystemsParityTest {

    private static final long CHANCE = 20_480L;
    private static final int LOW = 60, HIGH = 78, EDGE = 26;

    /** What the world did by itself, as the server hears it. */
    private static final class Heard {
        final List<String> all = new ArrayList<>();

        void to(ServerMutationSinks sinks) {
            sinks.setBlockSink((x, y, z, type) -> all.add("block " + x + " " + y + " " + z + " " + type.name()));
            sinks.setWaterSink((x, y, z, value) -> all.add("water " + x + " " + y + " " + z + " " + value));
        }
    }

    private static final class Ours extends World {
        final List<String> broken = new ArrayList<>();

        Ours() {
            super(new WorldConfiguration(4, 1), 1L, true);
        }

        @Override
        void onBroken(double x, double y, double z, BlockType block, String state) {
            broken.add(x + " " + y + " " + z + " " + block.name() + " " + state);
        }
    }

    private String seed;
    private Ours ours;
    private World under;
    private FrozenWorld theirs;
    private final Heard weHeard = new Heard(), theyHeard = new Heard();
    private final Map<BlockType, Integer> made = new TreeMap<>(java.util.Comparator.comparing(BlockType::name));

    @BeforeEach
    void setUp() {
        seed = System.getProperty(WorldRandom.SEED_PROPERTY);
        System.setProperty(WorldRandom.SEED_PROPERTY, Long.toString(CHANCE));
        SimClock.use(() -> 1L); // no work is put off for want of time
        ours = new Ours();
        under = World.createDetached(new WorldConfiguration(4, 1), 1L);
        theirs = new FrozenWorld(under, new WorldRandom(CHANCE));
        weHeard.to(ours.serverSinks());
        theyHeard.to(theirs.serverSinks());
    }

    @AfterEach
    void tearDown() {
        ours.cleanup();
        under.cleanup();
        SimClock.use(null);
        if (seed == null) System.clearProperty(WorldRandom.SEED_PROPERTY);
        else System.setProperty(WorldRandom.SEED_PROPERTY, seed);
    }

    private void set(int x, int y, int z, BlockType type) {
        ours.setBlockAt(x, y, z, type);
        theirs.setBlockAt(x, y, z, type);
    }

    private void tick(float seconds) {
        com.stonebreak.abi.WorldAbi.sbg_world_tick(ours.handle(), seconds);
        theirs.tick(seconds);
    }

    private void same(String when) {
        assertEquals(theyHeard.all, weHeard.all, when);
        assertEquals(theirs.broken, ours.broken, when);
        for (String line : weHeard.all) {
            if (line.startsWith("block ")) made.merge(BlockType.valueOf(line.substring(line.lastIndexOf(' ') + 1)), 1, Integer::sum);
        }
        theyHeard.all.clear();
        weHeard.all.clear();
        theirs.broken.clear();
        ours.broken.clear();
    }

    private void sameCells(String when) {
        short[] a = new short[32768], b = new short[32768];
        for (CubePos c : cubes()) {
            String where = when + ", cube " + c;
            assertTrue(under.voxels().readIds(c.x(), c.y(), c.z(), a), where);
            assertTrue(ours.voxels().readIds(c.x(), c.y(), c.z(), b), where);
            assertArrayEquals(a, b, where + ", blocks");
            under.voxels().readLayer(0, c.x(), c.y(), c.z(), a);
            ours.voxels().readLayer(0, c.x(), c.y(), c.z(), b);
            assertArrayEquals(a, b, where + ", water");
            assertEquals(states(under, c), states(ours, c), where + ", states");
            assertArrayEquals(theirs.blob(c), blob(c), where + ", what is saved");
        }
    }

    private byte[] blob(CubePos c) {
        com.stonebreak.abi.WorldAbi.sbg_world_flush(ours.handle(), 0);
        return ours.voxels().getBlob(c.x(), c.y(), c.z());
    }

    private List<CubePos> cubes() {
        return ours.getLoadedCubes().stream().map(c -> c.pos()).toList();
    }

    private static Map<Integer, String> states(World world, CubePos c) {
        short[] ids = new short[32768];
        world.voxels().readLayer(1, c.x(), c.y(), c.z(), ids);
        Map<Integer, String> out = new TreeMap<>();
        for (int i = 0; i < ids.length; i++) {
            if (ids[i] != 0) out.put(i, world.blockStates().nameOf(ids[i] & 0xFFFF));
        }
        return out;
    }

    private void ground() {
        for (int x = -EDGE; x <= EDGE; x++) {
            for (int z = -EDGE; z <= EDGE; z++) {
                set(x, LOW - 1, z, BlockType.DIRT);
                if (x == -EDGE || x == EDGE || z == -EDGE || z == EDGE) for (int y = LOW; y < LOW + 4; y++) set(x, y, z, BlockType.STONE);
            }
        }
    }

    private void run(long rolls, int rounds, BlockType[] blocks) {
        Random random = new Random(rolls);
        ground();
        for (int round = 0; round < rounds; round++) {
            String when = "seed " + rolls + ", round " + round;
            int cx = random.nextInt(-EDGE + 4, EDGE - 3), cz = random.nextInt(-EDGE + 4, EDGE - 3);
            BlockType type = blocks[random.nextInt(blocks.length)];
            int edits = 1 + random.nextInt(12);
            for (int i = 0; i < edits; i++) {
                set(cx + random.nextInt(-3, 4), random.nextInt(LOW - 1, HIGH), cz + random.nextInt(-3, 4),
                    random.nextInt(4) == 0 ? BlockType.AIR : type);
            }
            int ticks = random.nextInt(30);
            for (int i = 0; i < ticks; i++) tick(0.05f);
            if (random.nextInt(6) == 0) tick(random.nextFloat() * 0.3f);
            if (random.nextInt(25) == 0) {
                List<CubePos> all = cubes();
                CubePos c = all.get(random.nextInt(all.size()));
                ours.reloadCube(c.x(), c.y(), c.z());
                theirs.reload(c);
            }
            same(when);
            if (round % 50 == 49) sameCells(when);
        }
        sameCells("seed " + rolls + ", end");
    }

    @Test
    void waterFlowsTheSameWay() {
        run(1, 220, new BlockType[]{BlockType.WATER, BlockType.WATER, BlockType.STONE, BlockType.ROSE, BlockType.SAND, BlockType.KELP, BlockType.SEAWEED, BlockType.SNOW,
            BlockType.LEAVES, BlockType.WHEAT_CROP});
        assertTrue(made.getOrDefault(BlockType.WATER, 0) > 300 && made.getOrDefault(BlockType.AIR, 0) > 50, "little happened: " + made);
    }

    @Test
    void leavesFallTheSameWay() {
        run(2, 260, new BlockType[]{BlockType.LEAVES, BlockType.LEAVES, BlockType.PINE_LEAVES, BlockType.WOOD, BlockType.ELM_WOOD_LOG, BlockType.STONE, BlockType.WATER});
        assertTrue(made.getOrDefault(BlockType.AIR, 0) > 300, "little happened: " + made);
    }

    @Test
    void plantsGrowTheSameWay() {
        ground();
        BlockType[] saplings = {BlockType.OAK_SAPLING, BlockType.PINE_SAPLING, BlockType.ELM_SAPLING, BlockType.CYPRESS_SAPLING, BlockType.DRY_OAK_SAPLING};
        Random random = new Random(3);
        for (int i = 0; i < 20; i++) {
            set(-20 + 10 * (i % 5), LOW, -20 + 12 * (i / 5), saplings[i % 5]);
            if (i % 3 == 0) set(-20 + 10 * (i % 5) + random.nextInt(-1, 2), LOW + random.nextInt(2, 7), -20 + 12 * (i / 5) + 1, BlockType.COBBLESTONE);
        }
        for (int i = -12; i <= 12; i++) {
            set(i, LOW - 1, 22, i % 7 == 0 ? BlockType.WATER : BlockType.TILLED_DIRT);
            if (i % 7 != 0 && i % 2 == 0) set(i, LOW, 22, BlockType.WHEAT_CROP);
            if (i % 3 == 0) set(i, LOW, 20, BlockType.BLUEBERRY_BUSH);
        }
        for (int y = LOW - 1; y < LOW + 12; y++) {
            for (int dx = 0; dx < 3; dx++) for (int dz = 0; dz < 3; dz++) set(23 + dx, y, 20 + dz, y < LOW ? BlockType.SAND : dx == 1 && dz == 1 ? BlockType.WATER : BlockType.STONE);
        }
        set(24, LOW, 21, BlockType.KELP);
        for (int tick = 0; tick < 13_000; tick++) {
            tick(0.05f);
            if (tick % 500 == 499) {
                int x = random.nextInt(-12, 13);
                set(x, LOW + random.nextInt(-1, 1), random.nextInt(20, 23), random.nextBoolean() ? BlockType.AIR : BlockType.STONE);
                CubePos c = cubes().get(random.nextInt(cubes().size()));
                ours.reloadCube(c.x(), c.y(), c.z());
                theirs.reload(c);
                same("tick " + tick);
            }
            if (tick % 4000 == 3999) sameCells("tick " + tick);
        }
        sameCells("end");
        for (BlockType log : List.of(BlockType.WOOD, BlockType.PINE, BlockType.ELM_WOOD_LOG, BlockType.CYPRESS_LOG, BlockType.DRY_OAK_LOG, BlockType.KELP)) {
            assertTrue(made.getOrDefault(log, 0) > 0, log.name() + " never grew: " + made);
        }
    }

    /** More chances of each, with every block but torches: what those hang on is not in the frozen world. */
    @Test
    @Tag("data")
    void manyRandomEdits() {
        run(4, 3000, java.util.Arrays.stream(BlockType.values()).filter(b -> b != BlockType.TORCH_PLACED).toArray(BlockType[]::new));
    }
}
