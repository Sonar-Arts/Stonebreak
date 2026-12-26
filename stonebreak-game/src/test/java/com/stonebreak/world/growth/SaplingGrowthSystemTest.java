package com.stonebreak.world.growth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.openmason.engine.util.BlockPos;
import com.stonebreak.blocks.BlockType;
import com.openmason.engine.voxel.world.CubePos;
import com.stonebreak.world.generation.trees.DryOakTree;
import com.stonebreak.world.leaves.LeafDecaySystem;

class SaplingGrowthSystemTest {

    private static final int X = 5;
    private static final int Y = 80;
    private static final int Z = 6;
    private static final int LONGEST_WAIT =
        SaplingGrowthSystem.MIN_GROW_TICKS + SaplingGrowthSystem.GROW_TICK_RANGE;

    /** In-memory world whose writes re-enter the system, like World.setBlockAt's funnel. */
    private static final class FakeWorld implements SaplingWorld {
        final Map<BlockPos, BlockType> blocks = new HashMap<>();
        final Map<CubePos, byte[]> sections = new HashMap<>();
        SaplingGrowthSystem system;
        boolean loaded = true;

        private static BlockPos at(long x, long y, long z) {
            return new BlockPos(Math.toIntExact(x), Math.toIntExact(y), Math.toIntExact(z));
        }

        @Override
        public BlockType getBlock(long x, long y, long z) {
            return blocks.getOrDefault(at(x, y, z), BlockType.AIR);
        }

        @Override
        public void setBlock(long x, long y, long z, BlockType type) {
            BlockType previous = getBlock(x, y, z);
            blocks.put(at(x, y, z), type);
            system.onBlockChanged(x, y, z, previous, type);
        }

        @Override
        public boolean isAreaLoaded(long x, long y, long z, int radius, int height) {
            return loaded;
        }

        @Override
        public byte[] readSaplings(CubePos cube) {
            return sections.get(cube);
        }

        @Override
        public void writeSaplings(CubePos cube, byte[] section) {
            if (section == null) {
                sections.remove(cube);
            } else {
                sections.put(cube, section);
            }
        }
    }

    private static FakeWorld worldWithSaplingOn(BlockType ground) {
        FakeWorld world = new FakeWorld();
        world.system = new SaplingGrowthSystem(world, new Random(42));
        world.blocks.put(new BlockPos(X, Y - 1, Z), ground);
        world.setBlock(X, Y, Z, BlockType.CYPRESS_SAPLING);
        return world;
    }

    @Test
    void placedSaplingGetsAFiveToTenMinuteTimer() {
        FakeWorld world = worldWithSaplingOn(BlockType.SWAMPY_GRASS);
        int ticks = world.system.remainingAt(X, Y, Z);
        assertTrue(ticks >= 5 * 60 * 20 && ticks < 10 * 60 * 20, "timer " + ticks);
        assertEquals(1, world.system.getTrackedCount());
    }

    @Test
    void saplingGrowsIntoACypressWhenDue() {
        FakeWorld world = worldWithSaplingOn(BlockType.GRASS);
        world.system.advanceTicks(LONGEST_WAIT);
        assertEquals(BlockType.CYPRESS_LOG, world.getBlock(X, Y, Z));
        assertTrue(world.blocks.containsValue(BlockType.CYPRESS_LEAVES));
        assertEquals(0, world.system.getTrackedCount());
    }

    @Test
    void drySaplingGrowsIntoADryOakOnDryGrass() {
        FakeWorld world = new FakeWorld();
        world.system = new SaplingGrowthSystem(world, new Random(42));
        world.blocks.put(new BlockPos(X, Y - 1, Z), BlockType.DRY_GRASS);
        world.setBlock(X, Y, Z, BlockType.DRY_OAK_SAPLING);
        world.system.advanceTicks(LONGEST_WAIT);
        assertEquals(BlockType.DRY_OAK_LOG, world.getBlock(X, Y, Z));
        assertTrue(world.blocks.containsValue(BlockType.DRY_OAK_LEAVES));
        assertFalse(world.blocks.containsValue(BlockType.CYPRESS_LOG));
        assertEquals(0, world.system.getTrackedCount());
    }

    @Test
    void oakElmAndPineSaplingsGrowTheirOwnTreeOnTheSoilTheirsGrowOn() {
        BlockType[][] trees = {
            {BlockType.OAK_SAPLING, BlockType.WOOD, BlockType.LEAVES},
            {BlockType.ELM_SAPLING, BlockType.ELM_WOOD_LOG, BlockType.ELM_LEAVES},
            {BlockType.PINE_SAPLING, BlockType.PINE, BlockType.PINE_LEAVES}};
        for (BlockType[] tree : trees) {
            for (BlockType soil : new BlockType[] {BlockType.GRASS, BlockType.SNOWY_DIRT}) {
                FakeWorld world = new FakeWorld();
                world.system = new SaplingGrowthSystem(world, new Random(42));
                world.blocks.put(new BlockPos(X, Y - 1, Z), soil);
                world.setBlock(X, Y, Z, tree[0]);
                world.system.advanceTicks(LONGEST_WAIT);
                assertEquals(tree[1], world.getBlock(X, Y, Z), tree[0].name() + " on " + soil.name());
                assertTrue(world.blocks.containsValue(tree[2]), tree[0].name() + " grows its leaves");
                assertEquals(Set.of(BlockType.AIR, soil, tree[1], tree[2]), withAir(world.blocks.values()),
                    tree[0].name() + " grows nothing else");
                assertEquals(0, world.system.getTrackedCount());
            }
        }
    }

    private static Set<BlockType> withAir(java.util.Collection<BlockType> blocks) {
        Set<BlockType> out = new HashSet<>(blocks);
        out.add(BlockType.AIR);
        return out;
    }

    @Test
    void doesNotGrowWithoutSoil() {
        FakeWorld world = worldWithSaplingOn(BlockType.STONE);
        world.system.advanceTicks(LONGEST_WAIT + 100);
        assertEquals(BlockType.CYPRESS_SAPLING, world.getBlock(X, Y, Z));
        assertEquals(1, world.system.getTrackedCount(), "keeps retrying");
    }

    @Test
    void waitsWhileBlockedOrUnloadedThenGrows() {
        FakeWorld world = worldWithSaplingOn(BlockType.DIRT);
        world.blocks.put(new BlockPos(X, Y + 4, Z), BlockType.STONE);
        world.loaded = false;
        world.system.advanceTicks(LONGEST_WAIT);
        assertEquals(BlockType.CYPRESS_SAPLING, world.getBlock(X, Y, Z));

        world.loaded = true;
        world.system.advanceTicks(SaplingGrowthSystem.RETRY_TICKS);
        assertEquals(BlockType.CYPRESS_SAPLING, world.getBlock(X, Y, Z), "still blocked overhead");

        world.blocks.remove(new BlockPos(X, Y + 4, Z));
        world.system.advanceTicks(SaplingGrowthSystem.RETRY_TICKS);
        assertEquals(BlockType.CYPRESS_LOG, world.getBlock(X, Y, Z));
    }

    @Test
    void growthNeverOverwritesPlayerBlocks() {
        FakeWorld world = worldWithSaplingOn(BlockType.GRASS);
        // A wall beside the trunk, through the whole canopy height.
        for (int y = Y; y < Y + 30; y++) {
            world.blocks.put(new BlockPos(X + 2, y, Z), BlockType.STONE_BRICKS);
        }
        world.system.advanceTicks(LONGEST_WAIT);
        assertEquals(BlockType.CYPRESS_LOG, world.getBlock(X, Y, Z));
        for (int y = Y; y < Y + 30; y++) {
            assertEquals(BlockType.STONE_BRICKS, world.getBlock(X + 2, y, Z));
        }
    }

    @Test
    void brokenSaplingStopsBeingTracked() {
        FakeWorld world = worldWithSaplingOn(BlockType.GRASS);
        world.setBlock(X, Y, Z, BlockType.AIR);
        assertEquals(0, world.system.getTrackedCount());
    }

    @Test
    void progressIsSavedAndResumesAfterReload() {
        FakeWorld world = worldWithSaplingOn(BlockType.GRASS);
        CubePos cube = CubePos.ofBlock(X, Y, Z);
        int start = world.system.remainingAt(X, Y, Z);
        // Persisted with the cube every PERSIST_INTERVAL_TICKS.
        world.system.advanceTicks(SaplingGrowthSystem.PERSIST_INTERVAL_TICKS * 5);
        assertEquals(start - SaplingGrowthSystem.PERSIST_INTERVAL_TICKS * 5,
            SaplingGrowthSystem.decodeSection(world.sections.get(cube)).values().iterator().next());

        // Unload-pending writes the latest progress into the cube; a fresh system resumes from it.
        world.system.advanceTicks(7);
        world.system.onCubeUnloadPending(cube);
        world.system.onCubeUnloaded(cube);
        assertEquals(0, world.system.getTrackedCount());
        int saved = start - SaplingGrowthSystem.PERSIST_INTERVAL_TICKS * 5 - 7;
        assertEquals(saved, SaplingGrowthSystem.decodeSection(world.sections.get(cube)).values().iterator().next());

        FakeWorld reloaded = new FakeWorld();
        reloaded.system = new SaplingGrowthSystem(reloaded, new Random(1));
        reloaded.blocks.put(new BlockPos(X, Y - 1, Z), BlockType.GRASS);
        reloaded.blocks.put(new BlockPos(X, Y, Z), BlockType.CYPRESS_SAPLING);
        reloaded.sections.put(cube, world.sections.get(cube));
        reloaded.system.onCubeLoaded(cube);
        assertEquals(1, reloaded.system.getTrackedCount());
        reloaded.system.advanceTicks(saved - 1);
        assertEquals(BlockType.CYPRESS_SAPLING, reloaded.getBlock(X, Y, Z), "one tick early");
        reloaded.system.advanceTicks(1);
        assertEquals(BlockType.CYPRESS_LOG, reloaded.getBlock(X, Y, Z));
    }

    // ===== Growing around obstacles (dry oak roots / kinked trunk / limbs leave the sapling's column) =====

    private static final int[][] ORTHOGONALS = {
        {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}
    };

    private record Cell(int x, int y, int z) {
        Cell plus(int[] d) {
            return new Cell(x + d[0], y + d[1], z + d[2]);
        }
    }

    /** The dry oak a sapling at (x, Y, z) grows into, unobstructed. */
    private static Map<Cell, BlockType> dryOakPlan(int x, int z) {
        Map<Cell, BlockType> plan = new HashMap<>();
        DryOakTree.place((bx, by, bz, type) -> plan.put(new Cell(bx, by, bz), type), x, Y, z);
        return plan;
    }

    private static FakeWorld dryOakWorld(int x, int z) {
        FakeWorld world = new FakeWorld();
        world.system = new SaplingGrowthSystem(world, new Random(42));
        world.blocks.put(new BlockPos(x, Y - 1, z), BlockType.DRY_GRASS);
        world.setBlock(x, Y, z, BlockType.DRY_OAK_SAPLING);
        return world;
    }

    /** Logs reachable from the base through orthogonal log steps, skipping {@code blocked}. */
    private static Set<Cell> joinedLogs(Map<Cell, BlockType> cells, Cell base, Cell blocked) {
        Set<Cell> joined = new HashSet<>();
        ArrayDeque<Cell> frontier = new ArrayDeque<>();
        joined.add(base);
        frontier.add(base);
        while (!frontier.isEmpty()) {
            Cell c = frontier.poll();
            for (int[] d : ORTHOGONALS) {
                Cell n = c.plus(d);
                BlockType t = cells.get(n);
                if (t != null && t.isLog() && !n.equals(blocked) && joined.add(n)) {
                    frontier.add(n);
                }
            }
        }
        return joined;
    }

    /** Every tree block the world holds around (x, Y, z). */
    private static Map<Cell, BlockType> treeAround(FakeWorld world, int x, int z) {
        Map<Cell, BlockType> out = new HashMap<>();
        int r = DryOakTree.REACH + 1;
        for (int bx = x - r; bx <= x + r; bx++) {
            for (int by = Y - 1; by <= Y + DryOakTree.MAX_HEIGHT + 1; by++) {
                for (int bz = z - r; bz <= z + r; bz++) {
                    BlockType t = world.getBlock(bx, by, bz);
                    if (t.isLog() || t.isLeaves()) out.put(new Cell(bx, by, bz), t);
                }
            }
        }
        return out;
    }

    /** No log apart from the trunk base, no leaf beyond the decay radius of a log: nothing floats. */
    private static void assertNothingFloats(Map<Cell, BlockType> tree, Cell base) {
        Set<Cell> joined = joinedLogs(tree, base, null);
        tree.forEach((c, t) -> {
            if (t.isLog()) assertTrue(joined.contains(c), "log " + c + " cut off from the trunk");
        });
        Set<Cell> reached = new HashSet<>(joined);
        ArrayDeque<Cell> frontier = new ArrayDeque<>(joined);
        for (int depth = 0; depth < LeafDecaySystem.DECAY_RADIUS && !frontier.isEmpty(); depth++) {
            for (int i = frontier.size(); i > 0; i--) {
                Cell c = frontier.poll();
                for (int[] d : ORTHOGONALS) {
                    Cell n = c.plus(d);
                    if (tree.containsKey(n) && reached.add(n)) frontier.add(n);
                }
            }
        }
        tree.forEach((c, t) -> {
            if (t.isLeaves()) assertTrue(reached.contains(c), "leaf " + c + " has no anchor");
        });
    }

    @Test
    void rootsNeverSwallowANeighbouringSapling() {
        for (int x = 0; x < 400; x += 3) {
            Cell base = new Cell(x, Y, Z);
            Map<Cell, BlockType> plan = dryOakPlan(x, Z);
            Cell root = plan.entrySet().stream()
                .filter(e -> e.getValue().isLog() && e.getKey().y() == Y && !e.getKey().equals(base))
                .map(Map.Entry::getKey).findFirst().orElse(null);
            if (root == null) continue;
            FakeWorld world = dryOakWorld(x, Z);
            world.blocks.put(new BlockPos(root.x(), root.y(), root.z()), BlockType.DRY_OAK_SAPLING);
            world.system.advanceTicks(LONGEST_WAIT);
            assertEquals(BlockType.DRY_OAK_LOG, world.getBlock(x, Y, Z), "the tree grew");
            assertEquals(BlockType.DRY_OAK_SAPLING, world.getBlock(root.x(), root.y(), root.z()),
                "the neighbouring sapling survives the root that would have taken its cell");
            return;
        }
        throw new AssertionError("no dry oak with a root flare in the sample");
    }

    @Test
    void aBlockedLimbIsCutOffCleanlyNotLeftFloating() {
        int cutLogs = 0;
        for (int x = 0; x < 120; x += 7) {
            Cell base = new Cell(x, Y, Z);
            Map<Cell, BlockType> plan = dryOakPlan(x, Z);
            int planned = joinedLogs(plan, base, null).size();
            // Block the log off the sapling's column whose loss cuts the most wood off the trunk.
            Cell worst = null;
            int worstCut = 0;
            for (Map.Entry<Cell, BlockType> e : plan.entrySet()) {
                Cell c = e.getKey();
                if (!e.getValue().isLog() || c.y() < Y + 2 || (c.x() == x && c.z() == Z)) continue;
                int cut = planned - 1 - joinedLogs(plan, base, c).size();
                if (cut > worstCut) {
                    worstCut = cut;
                    worst = c;
                }
            }
            if (worst == null) continue;
            FakeWorld world = dryOakWorld(x, Z);
            world.blocks.put(new BlockPos(worst.x(), worst.y(), worst.z()), BlockType.STONE_BRICKS);
            world.system.advanceTicks(LONGEST_WAIT);
            assertEquals(BlockType.DRY_OAK_LOG, world.getBlock(x, Y, Z), "grows around the block, never waits on it");
            assertEquals(BlockType.STONE_BRICKS, world.getBlock(worst.x(), worst.y(), worst.z()));
            Map<Cell, BlockType> tree = treeAround(world, x, Z);
            assertNothingFloats(tree, base);
            long logs = tree.values().stream().filter(BlockType::isLog).count();
            assertEquals(planned - 1 - worstCut, logs, "exactly the wood beyond the block is dropped");
            cutLogs += worstCut;
        }
        assertTrue(cutLogs > 0, "some sampled trees had wood beyond the blocked log");
    }

    @Test
    void anUnobstructedDryOakGrowsItsWholePlannedShape() {
        for (int x = 0; x < 60; x += 5) {
            Map<Cell, BlockType> plan = dryOakPlan(x, Z);
            FakeWorld world = dryOakWorld(x, Z);
            world.system.advanceTicks(LONGEST_WAIT);
            Map<Cell, BlockType> tree = treeAround(world, x, Z);
            assertEquals(plan, tree, "x " + x);
            assertNothingFloats(tree, new Cell(x, Y, Z));
        }
    }
}
