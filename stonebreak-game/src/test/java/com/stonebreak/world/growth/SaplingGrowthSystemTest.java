package com.stonebreak.world.growth;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.stonebreak.abi.WorldAbi;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.world.DetachedRegion;
import com.stonebreak.world.chunk.Cube;
import com.stonebreak.world.generation.trees.SaplingTree;

class SaplingGrowthSystemTest {

    private static final int X = 5;
    private static final int Y = 80;
    private static final int Z = 6;
    private static final int LONGEST_WAIT = 10 * 60 * 20;
    /** What game/world/growth.cpp waits before it tries again, and how often it writes the timers into the cube. */
    private static final int RETRY_TICKS = 10 * 20;
    private static final int PERSIST_INTERVAL_TICKS = 20;
    /** game/world/leaves.cpp, kReach. */
    private static final int DECAY_RADIUS = 6;
    private static final String SECTION = "saplings";

    private DetachedRegion world;

    @AfterEach
    void tearDown() {
        world.cleanup();
    }

    /** An empty world in place of the last one. */
    private DetachedRegion emptyWorld() {
        if (world != null) world.cleanup();
        world = new DetachedRegion(0, 0, 0);
        return world;
    }

    private void worldWithSaplingOn(BlockType ground) {
        plantIn(emptyWorld(), X, Z, ground, BlockType.CYPRESS_SAPLING);
    }

    private static void plantIn(DetachedRegion world, int x, int z, BlockType ground, BlockType sapling) {
        world.put(x, Y - 1, z, ground);
        world.setBlockAt(x, Y, z, sapling);
    }

    private void grow(int ticks) {
        world.advance(WorldAbi.SBG_SYSTEM_SAPLINGS, ticks);
    }

    private int tracked() {
        return world.waiting(WorldAbi.SBG_SYSTEM_SAPLINGS);
    }

    private int remaining() {
        return world.remainingTicks(WorldAbi.SBG_SYSTEM_SAPLINGS, X, Y, Z);
    }

    /** The one timer that is saved with a cube, the one of the sapling at (X, Y, Z). */
    private static int saved(Cube cube) {
        Map<Integer, Integer> timers = DetachedRegion.timers(cube, SECTION);
        assertEquals(Set.of(Cube.cellOf(X, Y, Z)), timers.keySet());
        return timers.values().iterator().next();
    }

    @Test
    void placedSaplingGetsAFiveToTenMinuteTimer() {
        worldWithSaplingOn(BlockType.SWAMPY_GRASS);
        int ticks = remaining();
        assertTrue(ticks >= 5 * 60 * 20 && ticks < 10 * 60 * 20, "timer " + ticks);
        assertEquals(1, tracked());
    }

    @Test
    void saplingGrowsIntoACypressWhenDue() {
        worldWithSaplingOn(BlockType.GRASS);
        grow(LONGEST_WAIT);
        assertEquals(BlockType.CYPRESS_LOG, world.getBlockAt(X, Y, Z));
        assertTrue(world.kinds().contains(BlockType.CYPRESS_LEAVES));
        assertEquals(0, tracked());
    }

    @Test
    void drySaplingGrowsIntoADryOakOnDryGrass() {
        plantIn(emptyWorld(), X, Z, BlockType.DRY_GRASS, BlockType.DRY_OAK_SAPLING);
        grow(LONGEST_WAIT);
        assertEquals(BlockType.DRY_OAK_LOG, world.getBlockAt(X, Y, Z));
        assertTrue(world.kinds().contains(BlockType.DRY_OAK_LEAVES));
        assertFalse(world.kinds().contains(BlockType.CYPRESS_LOG));
        assertEquals(0, tracked());
    }

    @Test
    void oakElmAndPineSaplingsGrowTheirOwnTreeOnTheSoilTheirsGrowOn() {
        BlockType[][] trees = {
            {BlockType.OAK_SAPLING, BlockType.WOOD, BlockType.LEAVES},
            {BlockType.ELM_SAPLING, BlockType.ELM_WOOD_LOG, BlockType.ELM_LEAVES},
            {BlockType.PINE_SAPLING, BlockType.PINE, BlockType.PINE_LEAVES}};
        for (BlockType[] tree : trees) {
            for (BlockType soil : new BlockType[] {BlockType.GRASS, BlockType.SNOWY_DIRT}) {
                plantIn(emptyWorld(), X, Z, soil, tree[0]);
                grow(LONGEST_WAIT);
                assertEquals(tree[1], world.getBlockAt(X, Y, Z), tree[0].name() + " on " + soil.name());
                assertTrue(world.kinds().contains(tree[2]), tree[0].name() + " grows its leaves");
                assertEquals(Set.of(soil, tree[1], tree[2]), world.kinds(),
                    tree[0].name() + " grows nothing else");
                assertEquals(0, tracked());
            }
        }
    }

    @Test
    void doesNotGrowWithoutSoil() {
        worldWithSaplingOn(BlockType.STONE);
        grow(LONGEST_WAIT + 100);
        assertEquals(BlockType.CYPRESS_SAPLING, world.getBlockAt(X, Y, Z));
        assertEquals(1, tracked(), "keeps retrying");
    }

    @Test
    void waitsWhileBlockedOrUnloadedThenGrows() {
        worldWithSaplingOn(BlockType.DIRT);
        world.put(X, Y + 4, Z, BlockType.STONE);
        // The tree needs to know what is at (-1, .., Z), and that is in a cube that was there and left.
        world.put(-1, 95, Z, BlockType.STONE);
        world.leave(-1, 2, 0);
        assertFalse(world.isKnown(-1, Y, Z));
        grow(LONGEST_WAIT);
        assertEquals(BlockType.CYPRESS_SAPLING, world.getBlockAt(X, Y, Z));

        world.ensureCube(-1, 2, 0);
        assertTrue(world.isKnown(-1, Y, Z));
        grow(RETRY_TICKS);
        assertEquals(BlockType.CYPRESS_SAPLING, world.getBlockAt(X, Y, Z), "still blocked overhead");

        world.put(X, Y + 4, Z, BlockType.AIR);
        grow(RETRY_TICKS);
        assertEquals(BlockType.CYPRESS_LOG, world.getBlockAt(X, Y, Z));
    }

    @Test
    void growthNeverOverwritesPlayerBlocks() {
        worldWithSaplingOn(BlockType.GRASS);
        // A wall beside the trunk, through the whole canopy height.
        for (int y = Y; y < Y + 30; y++) {
            world.put(X + 2, y, Z, BlockType.STONE_BRICKS);
        }
        grow(LONGEST_WAIT);
        assertEquals(BlockType.CYPRESS_LOG, world.getBlockAt(X, Y, Z));
        for (int y = Y; y < Y + 30; y++) {
            assertEquals(BlockType.STONE_BRICKS, world.getBlockAt(X + 2, y, Z));
        }
    }

    @Test
    void brokenSaplingStopsBeingTracked() {
        worldWithSaplingOn(BlockType.GRASS);
        world.setBlockAt(X, Y, Z, BlockType.AIR);
        assertEquals(0, tracked());
    }

    @Test
    void progressIsSavedAndResumesAfterReload() {
        worldWithSaplingOn(BlockType.GRASS);
        int start = remaining();
        // Persisted with the cube every PERSIST_INTERVAL_TICKS.
        grow(PERSIST_INTERVAL_TICKS * 5);
        assertEquals(start - PERSIST_INTERVAL_TICKS * 5, saved(world.getCubeAt(X, Y, Z)));

        // A cube that leaves takes the latest progress with it.
        grow(7);
        assertEquals(start - PERSIST_INTERVAL_TICKS * 5, saved(world.getCubeAt(X, Y, Z)));
        Cube cube = world.getCubeAt(X, Y, Z);
        world.leave(X >> 5, Y >> 5, Z >> 5);
        assertEquals(0, tracked());
        int saved = start - PERSIST_INTERVAL_TICKS * 5 - 7;
        assertEquals(saved, saved(cube));
        byte[] section = cube.blobSection(SECTION);

        // A fresh world resumes from it.
        emptyWorld();
        world.put(X, Y - 1, Z, BlockType.GRASS);
        world.put(X, Y, Z, BlockType.CYPRESS_SAPLING);
        world.getCubeAt(X, Y, Z).putBlobSection(SECTION, section);
        assertEquals(0, tracked());
        world.reloadCube(X >> 5, Y >> 5, Z >> 5);
        assertEquals(1, tracked());
        grow(saved - 1);
        assertEquals(BlockType.CYPRESS_SAPLING, world.getBlockAt(X, Y, Z), "one tick early");
        grow(1);
        assertEquals(BlockType.CYPRESS_LOG, world.getBlockAt(X, Y, Z));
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
        SaplingTree.DRY_OAK.place((bx, by, bz, type) -> plan.put(new Cell(bx, by, bz), type), x, Y, z);
        return plan;
    }

    private void dryOakWorld(int x, int z) {
        plantIn(emptyWorld(), x, z, BlockType.DRY_GRASS, BlockType.DRY_OAK_SAPLING);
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
    private Map<Cell, BlockType> treeAround(int x, int z) {
        Map<Cell, BlockType> out = new HashMap<>();
        int r = SaplingTree.DRY_OAK.reach + 1;
        for (int bx = x - r; bx <= x + r; bx++) {
            for (int by = Y - 1; by <= Y + SaplingTree.DRY_OAK.maxHeight + 1; by++) {
                for (int bz = z - r; bz <= z + r; bz++) {
                    BlockType t = world.getBlockAt(bx, by, bz);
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
        for (int depth = 0; depth < DECAY_RADIUS && !frontier.isEmpty(); depth++) {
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
            dryOakWorld(x, Z);
            world.put(root.x(), root.y(), root.z(), BlockType.DRY_OAK_SAPLING);
            grow(LONGEST_WAIT);
            assertEquals(BlockType.DRY_OAK_LOG, world.getBlockAt(x, Y, Z), "the tree grew");
            assertEquals(BlockType.DRY_OAK_SAPLING, world.getBlockAt(root.x(), root.y(), root.z()),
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
            dryOakWorld(x, Z);
            world.put(worst.x(), worst.y(), worst.z(), BlockType.STONE_BRICKS);
            grow(LONGEST_WAIT);
            assertEquals(BlockType.DRY_OAK_LOG, world.getBlockAt(x, Y, Z), "grows around the block, never waits on it");
            assertEquals(BlockType.STONE_BRICKS, world.getBlockAt(worst.x(), worst.y(), worst.z()));
            Map<Cell, BlockType> tree = treeAround(x, Z);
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
            dryOakWorld(x, Z);
            grow(LONGEST_WAIT);
            Map<Cell, BlockType> tree = treeAround(x, Z);
            assertEquals(plan, tree, "x " + x);
            assertNothingFloats(tree, new Cell(x, Y, Z));
        }
    }
}
