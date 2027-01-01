package com.stonebreak.world.leaves;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.stonebreak.abi.WorldAbi;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.leaves.LeafState;
import com.stonebreak.util.SimClock;
import com.stonebreak.world.DetachedRegion;
import com.stonebreak.world.operations.WorldConfiguration;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Leaf-decay mechanics in a {@link DetachedRegion}: detached foliage decays fast
 * (but staggered, not instant), foliage still anchored to a log survives, the
 * radius bound is inclusive, hand-placed floating leaves follow the same rule,
 * a re-placed log rescues a scheduled leaf, and unloaded cubes purge pending
 * work.
 */
class LeafDecaySystemTest {

    private static final int SETTLE_TICKS = 100;
    /** game/world/leaves.cpp, kReach: the farthest a leaf may be from a log. */
    private static final int DECAY_RADIUS = 6;
    /** Ticks from a change, or from the scan of a cube, until the leaves about it are looked at. */
    private static final int LOOK_DELAY = 3;

    private DetachedRegion world;
    /** Leaves that fell, as the world reports them. */
    private final List<int[]> removals = new ArrayList<>();

    @BeforeEach
    void setUp() {
        SimClock.use(() -> 1L); // no scan is put off for want of time
    }

    @AfterEach
    void tearDown() {
        world.cleanup();
        SimClock.use(null);
    }

    private DetachedRegion region(int sizeX, int sizeY, int sizeZ) {
        DetachedRegion region = new DetachedRegion(sizeX, sizeY, sizeZ);
        region.serverSinks().setBlockSink((x, y, z, type) -> {
            assertEquals(BlockType.AIR, type);
            removals.add(new int[]{x, y, z});
        });
        return region;
    }

    private void tick(int ticks) {
        world.advance(WorldAbi.SBG_SYSTEM_LEAVES, ticks);
    }

    /** Leaves that have a time to fall. Looks that wait are not counted for anybody; one that finds a loose leaf shows here when it is due. */
    private int falling() {
        return world.waiting(WorldAbi.SBG_SYSTEM_LEAVES);
    }

    /** As the server does it: the block, then the marker in the same tick. */
    private void placeByPlayer(int x, int y, int z, BlockType type) {
        world.setBlockAt(x, y, z, type);
        world.setBlockStateAt(x, y, z, LeafState.PLACED);
    }

    private boolean isLeaf(int x, int y, int z) {
        return world.getBlockAt(x, y, z).isLeaves();
    }

    private boolean isLog(int x, int y, int z) {
        return world.getBlockAt(x, y, z).isLog();
    }

    // ===== 1. An intact tree never decays =====

    @Test
    void intactTreeNeverDecays() {
        world = region(32, 32, 32);

        world.put(10, 10, 10, BlockType.WOOD);
        world.put(10, 11, 10, BlockType.WOOD);
        world.put(10, 12, 10, BlockType.LEAVES);
        world.put(10, 13, 10, BlockType.LEAVES);
        world.put(10, 14, 10, BlockType.LEAVES);
        world.put(11, 12, 10, BlockType.LEAVES);
        int total = 4;

        tick(SETTLE_TICKS);
        assertEquals(total, world.count(BlockType::isLeaves));
        assertEquals(0, removals.size());
        assertEquals(0, falling());
    }

    // ===== 2. Chopping the trunk decays only the orphaned canopy =====

    @Test
    void choppingTrunkDecaysOrphanedCanopyOnly() {
        world = region(32, 32, 32);

        // Four-log trunk with a canopy sitting orthogonally on top of it.
        world.put(10, 10, 10, BlockType.WOOD);
        world.put(10, 11, 10, BlockType.WOOD);
        world.put(10, 12, 10, BlockType.WOOD);
        world.put(10, 13, 10, BlockType.WOOD);
        world.put(10, 14, 10, BlockType.LEAVES);
        world.put(10, 15, 10, BlockType.LEAVES);
        world.put(11, 14, 10, BlockType.LEAVES);
        world.put(9, 14, 10, BlockType.LEAVES);

        // A second, untouched tree far enough that its logs only anchor its own leaves.
        world.put(16, 10, 10, BlockType.WOOD);
        world.put(16, 11, 10, BlockType.LEAVES);
        world.put(17, 10, 10, BlockType.LEAVES);

        // Chop the first tree down to the ground.
        world.setBlockAt(10, 13, 10, BlockType.AIR);
        world.setBlockAt(10, 12, 10, BlockType.AIR);
        world.setBlockAt(10, 11, 10, BlockType.AIR);
        world.setBlockAt(10, 10, 10, BlockType.AIR);
        tick(SETTLE_TICKS);

        assertFalse(isLeaf(10, 14, 10), "orphaned canopy must decay");
        assertFalse(isLeaf(10, 15, 10), "orphaned canopy must decay");
        assertFalse(isLeaf(11, 14, 10), "orphaned canopy must decay");
        assertFalse(isLeaf(9, 14, 10), "orphaned canopy must decay");

        assertTrue(isLeaf(16, 11, 10), "leaves anchored to the remaining tree must survive");
        assertTrue(isLeaf(17, 10, 10), "leaves anchored to the remaining tree must survive");
    }

    // ===== 3. Diagonal-only contact never anchors a leaf =====

    @Test
    void diagonalOnlyLeafToLogDecays() {
        world = region(32, 32, 32);

        world.put(10, 10, 10, BlockType.WOOD);
        // (11,11,10) is diagonal to the log; no orthogonal leaf/log chain connects it.
        world.setBlockAt(11, 11, 10, BlockType.LEAVES);
        tick(SETTLE_TICKS);

        assertFalse(isLeaf(11, 11, 10), "a leaf only diagonal to a log must decay");
    }

    @Test
    void diagonalLeafConnectedThroughLeafChainSurvives() {
        world = region(32, 32, 32);

        world.put(10, 10, 10, BlockType.WOOD);
        world.put(11, 10, 10, BlockType.LEAVES); // orthogonal bridge to the log
        // (11,11,10) is diagonal to the log but orthogonally chained through the bridge.
        world.setBlockAt(11, 11, 10, BlockType.LEAVES);
        tick(SETTLE_TICKS);

        assertTrue(isLeaf(11, 11, 10), "a leaf orthogonally chained to a log must survive");
        assertTrue(isLeaf(11, 10, 10), "the bridge leaf must survive");
    }

    // ===== 4. The reach radius is inclusive: k == radius survives, k == radius+1 decays =====

    @Test
    void radiusBoundaryIsInclusive() {
        world = region(32, 32, 32);
        int r = DECAY_RADIUS;

        // Distance r survives: a leaf column resting r cells above the log.
        world.put(10, 10, 10, BlockType.WOOD);
        for (int k = 1; k < r; k++) {
            world.put(10, 10 + k, 10, BlockType.LEAVES);
        }
        world.setBlockAt(10, 10 + r, 10, BlockType.LEAVES); // distance r from the log
        tick(SETTLE_TICKS);
        assertTrue(isLeaf(10, 10 + r, 10), "exactly DECAY_RADIUS from a log must survive");

        // Distance r+1 decays: same column one cell taller (trigger leaf placed at the top).
        world.put(20, 10, 10, BlockType.WOOD);
        for (int k = 1; k <= r; k++) {
            world.put(20, 10 + k, 10, BlockType.LEAVES);
        }
        world.setBlockAt(20, 10 + r + 1, 10, BlockType.LEAVES); // distance r+1 from the log
        tick(SETTLE_TICKS);

        assertFalse(isLeaf(20, 10 + r + 1, 10), "one past the radius must decay");
        assertTrue(isLeaf(20, 10 + r, 10), "the cell at the radius boundary must survive");
        assertTrue(isLeaf(20, 12, 10), "closer column cells must survive");
    }

    @Test
    void detachedLeafDecaysButLeafBesideLogSurvives() {
        world = region(32, 32, 32);

        world.put(10, 10, 10, BlockType.WOOD);
        world.setBlockAt(11, 10, 10, BlockType.LEAVES);   // adjacent — supported
        world.setBlockAt(20, 20, 20, BlockType.LEAVES);   // floating — detached

        tick(SETTLE_TICKS);

        assertTrue(isLeaf(11, 10, 10), "leaf touching a log must survive");
        assertFalse(isLeaf(20, 20, 20), "an unmarked floating leaf must decay");
    }

    // ===== 4b. Player-placed leaves never decay, and never anchor =====

    @Test
    void playerPlacedFloatingLeafNeverDecays() {
        world = region(32, 32, 32);

        placeByPlayer(20, 20, 20, BlockType.LEAVES);
        placeByPlayer(21, 20, 20, BlockType.PINE_LEAVES);

        tick(SETTLE_TICKS);

        assertTrue(isLeaf(20, 20, 20), "a player-placed leaf must never decay");
        assertTrue(isLeaf(21, 20, 20), "every leaf type honours the marker");
        assertEquals(0, removals.size());
    }

    @Test
    void playerPlacedLeafDoesNotAnchorNaturalLeaves() {
        world = region(32, 32, 32);

        // A natural leaf touching only a placed leaf, with no log anywhere.
        placeByPlayer(15, 15, 15, BlockType.LEAVES);
        world.setBlockAt(16, 15, 15, BlockType.LEAVES);

        tick(SETTLE_TICKS);

        assertTrue(isLeaf(15, 15, 15), "the placed leaf stays");
        assertFalse(isLeaf(16, 15, 15), "a placed leaf is not a log: the natural one decays");
    }

    @Test
    void naturalLeafReachingLogThroughPlacedLeafSurvives() {
        world = region(32, 32, 32);

        world.put(10, 10, 10, BlockType.WOOD);
        placeByPlayer(11, 10, 10, BlockType.LEAVES);
        world.setBlockAt(12, 10, 10, BlockType.LEAVES);

        tick(SETTLE_TICKS);
        assertTrue(isLeaf(12, 10, 10), "support conducts through a placed leaf");

        // Chop the log: the natural leaf goes, the placed one stays.
        world.setBlockAt(10, 10, 10, BlockType.AIR);
        tick(SETTLE_TICKS);
        assertTrue(isLeaf(11, 10, 10), "the placed leaf survives the chop");
        assertFalse(isLeaf(12, 10, 10), "the natural leaf decays once its log is gone");
    }

    @Test
    void breakingAndReplacingNaturallyClearsTheMarker() {
        world = region(32, 32, 32);

        placeByPlayer(20, 20, 20, BlockType.LEAVES);
        tick(SETTLE_TICKS);
        world.setBlockAt(20, 20, 20, BlockType.AIR);   // broken: the marker goes with it
        world.setBlockAt(20, 20, 20, BlockType.LEAVES); // e.g. a sapling growing into the cell
        tick(SETTLE_TICKS);

        assertFalse(isLeaf(20, 20, 20), "an unmarked leaf in the same cell decays");
    }

    // ===== 5. Fast but not instant: the canopy collapses staggered =====

    @Test
    void detachedCanopyDecaysStaggeredNotInstant() {
        world = region(32, 32, 32);

        world.put(10, 10, 10, BlockType.WOOD);
        world.put(10, 11, 10, BlockType.LEAVES);
        world.put(11, 11, 10, BlockType.LEAVES);
        world.put(9, 11, 10, BlockType.LEAVES);
        world.put(10, 12, 10, BlockType.LEAVES);
        world.put(10, 13, 10, BlockType.LEAVES);
        world.put(11, 12, 10, BlockType.LEAVES);
        int total = 6;

        // Cut the only log.
        world.setBlockAt(10, 10, 10, BlockType.AIR);

        // Nothing may vanish before the eviction pass + base delay have elapsed.
        tick(10);
        assertEquals(0, removals.size(), "decay must not be instant");

        // Step forward one tick at a time and watch the cascade.
        int firstRemovalTick = -1;
        int distinctRemovalTicks = 0;
        int previous = 0;
        for (int t = 11; t <= 60 && removals.size() < total; t++) {
            tick(1);
            int now = removals.size();
            assertTrue(now >= previous, "decay must be monotone");
            if (now > previous) {
                distinctRemovalTicks++;
                if (firstRemovalTick < 0) {
                    firstRemovalTick = t;
                    assertTrue(now < total,
                        "all " + total + " leaves vanished on tick " + t + " — decay is not staggered");
                }
            }
            previous = now;
        }

        assertEquals(total, removals.size(), "all detached leaves must decay");
        assertTrue(firstRemovalTick >= 11, "decay started too early (tick " + firstRemovalTick + ")");
        assertTrue(firstRemovalTick <= 40, "decay should have started by then (tick " + firstRemovalTick + ")");
        assertTrue(distinctRemovalTicks >= 2, "leaves should disappear across multiple ticks");
        assertEquals(0, falling());
    }

    // ===== 6. A log placed nearby rescues a leaf already scheduled to decay =====

    @Test
    void replacedLogRescuesScheduledLeaf() {
        world = region(32, 32, 32);

        world.setBlockAt(20, 20, 20, BlockType.LEAVES); // detached — will be scheduled
        tick(4); // let the eviction pass run and schedule the decay
        assertTrue(falling() > 0, "detached leaf should be scheduled for decay");

        // A log is placed within reach before the leaf's due tick.
        world.setBlockAt(20, 20, 19, BlockType.WOOD);
        world.setBlockAt(20, 19, 20, BlockType.WOOD);
        tick(SETTLE_TICKS);

        assertTrue(isLeaf(20, 20, 20), "leaf must be rescued once a log stands beside it");
        assertEquals(0, falling());
    }

    // ===== 7. Non-supporting block changes never schedule work =====

    @Test
    void nonSupportingChangesCauseNoWork() {
        world = region(32, 32, 32);

        world.put(10, 10, 10, BlockType.WOOD);
        world.put(10, 12, 10, BlockType.LEAVES);

        world.setBlockAt(10, 10, 11, BlockType.STONE);
        world.setBlockAt(10, 10, 12, BlockType.WATER);
        tick(SETTLE_TICKS);

        assertEquals(0, falling());
        assertEquals(0, removals.size(), "no support-changing update happened");
    }

    // ===== 8. Breaking a leaf can orphan the canopy it bridged =====

    @Test
    void breakingBridgeLeafDecaysTheRestOfTheCanopy() {
        world = region(32, 32, 32);

        // Support routes THROUGH foliage: (12..13) only reach the log via (11).
        world.put(10, 10, 10, BlockType.WOOD);
        world.put(11, 10, 10, BlockType.LEAVES);
        world.put(12, 10, 10, BlockType.LEAVES);
        world.put(13, 10, 10, BlockType.LEAVES);

        // The player breaks the bridge leaf, not a log.
        world.setBlockAt(11, 10, 10, BlockType.AIR);
        tick(SETTLE_TICKS);

        assertFalse(isLeaf(12, 10, 10), "leaves cut off by a broken leaf must decay");
        assertFalse(isLeaf(13, 10, 10), "leaves cut off by a broken leaf must decay");
        assertTrue(isLog(10, 10, 10), "the log itself is untouched");
    }

    // ===== 9. Cube-load rescan resumes an interrupted collapse =====

    @Test
    void cubeLoadRescanResumesInterruptedCollapse() {
        world = region(32, 32, 32);

        // State as if a collapse was interrupted by eviction/quit: orphaned
        // leaves already in the blocks, with no pending work (direct setBlock —
        // the funnel never saw these).
        // (kept >= DECAY_RADIUS from the region edge so the residency guard
        // sees a fully loaded neighbourhood)
        world.put(7, 10, 7, BlockType.LEAVES);
        world.put(7, 11, 7, BlockType.LEAVES);
        world.put(8, 10, 7, BlockType.LEAVES);
        // A healthy tree in the same cube must not be disturbed.
        world.put(10, 10, 10, BlockType.WOOD);
        world.put(10, 11, 10, BlockType.LEAVES);
        world.put(10, 12, 10, BlockType.LEAVES);

        world.reloadCube(0, 0, 0); // (7,10,7) and (10,10,10) both live in cube (0,0,0)
        tick(SETTLE_TICKS);

        assertFalse(isLeaf(7, 10, 7), "orphaned leaves must decay after the rescan");
        assertFalse(isLeaf(7, 11, 7), "orphaned leaves must decay after the rescan");
        assertFalse(isLeaf(8, 10, 7), "orphaned leaves must decay after the rescan");
        assertTrue(isLeaf(10, 11, 10), "the healthy tree must survive the rescan");
        assertTrue(isLeaf(10, 12, 10), "the healthy tree must survive the rescan");
        assertEquals(3, removals.size());
    }

    @Test
    void cubeLoadRescanTrustsCrossSeamSupport() {
        world = region(64, 32, 32);

        // Trunk in cube (1,0,0); part of its canopy hangs into cube (0,0,0). The
        // rescan of (0,0,0) sees no in-cube log for these leaves and schedules
        // recomputes — whose cross-seam flood must find the trunk and keep them.
        world.put(32, 10, 10, BlockType.WOOD);
        world.put(31, 10, 10, BlockType.LEAVES);
        world.put(30, 10, 10, BlockType.LEAVES);

        world.reloadCube(0, 0, 0);
        tick(SETTLE_TICKS);

        assertTrue(isLeaf(31, 10, 10), "seam-supported leaves must survive the rescan");
        assertTrue(isLeaf(30, 10, 10), "seam-supported leaves must survive the rescan");
        assertEquals(0, removals.size());
    }

    @Test
    void cubeLoadRescanWaitsForTheNextTick() {
        // #345: a reload installs thousands of cubes in one server tick; the rescan must not
        // run inside the install, and a cube that leaves before its rescan is skipped.
        world = region(64, 32, 32);
        world.put(7, 10, 7, BlockType.LEAVES); // orphaned leaf in cube (0,0,0)
        world.put(39, 10, 7, BlockType.LEAVES); // orphaned leaf in cube (1,0,0)

        world.reloadCube(0, 0, 0);
        world.reloadCube(1, 0, 0);
        world.leave(1, 0, 0);
        world.put(39, 10, 7, BlockType.LEAVES); // a rescan that was still to come would find it
        tick(LOOK_DELAY);
        assertEquals(0, falling(), "the install itself scans nothing: what it found would be due by now");

        tick(1);
        assertEquals(1, falling(), "only the still-resident cube is rescanned");
    }

    @Test
    void rescanOfLeaflessCubeSchedulesNothing() {
        world = region(32, 32, 32);

        world.put(3, 10, 3, BlockType.STONE);
        world.put(4, 10, 3, BlockType.WOOD); // a log alone schedules nothing either

        world.reloadCube(0, 0, 0);
        tick(1 + LOOK_DELAY); // the rescan runs on the next logical tick

        assertEquals(0, falling());
    }

    // ===== 10. Partial information never destroys a block =====

    @Test
    void decayRefusesToActBesideUnloadedCubes() {
        world = region(32, 32, 32);

        // Detached leaf whose anchor neighborhood pokes into a cube that was
        // there and left: a log could be sitting in that unloaded space, so the
        // decay must refuse rather than guess.
        for (int z = 0; z < 32; z++) {
            world.put(-1, 31, z, BlockType.STONE);
        }
        world.leave(-1, 0, 0);
        assertFalse(world.isKnown(-1, 10, 10));
        world.setBlockAt(2, 10, 10, BlockType.LEAVES);
        tick(SETTLE_TICKS);

        assertTrue(isLeaf(2, 10, 10),
            "a leaf must never decay while part of its anchor range is unloaded");
        assertEquals(0, removals.size());
        assertEquals(0, falling(), "the refused decay is consumed, not retried");
    }

    // ===== 11. Unloading a cube purges its pending work =====

    @Test
    void cubeUnloadPurgesPendingWork() {
        world = region(32, 32, 32);

        world.setBlockAt(20, 20, 20, BlockType.LEAVES); // detached
        tick(4);
        assertTrue(falling() > 0);

        world.setBlockAt(10, 20, 20, BlockType.LEAVES); // detached too, and not looked at yet

        // Both live in cube (0,0,0).
        world.leave(0, 0, 0);
        assertEquals(0, falling());

        // What was still to be looked at, or to fall, would find them again.
        world.put(20, 20, 20, BlockType.LEAVES);
        world.put(10, 20, 20, BlockType.LEAVES);
        tick(SETTLE_TICKS);
        assertEquals(0, falling());
        assertEquals(0, removals.size());
    }

    // ===== 12. The reachability flood never descends below the world floor =====

    @Test
    void floodDoesNotDescendBelowWorldFloor() {
        world = region(32, 16, 32);

        // A detached leaf sitting on the floor: the flood must not go below it.
        int floor = WorldConfiguration.MIN_Y;
        world.setBlockAt(10, floor, 10, BlockType.LEAVES);
        tick(SETTLE_TICKS);

        assertFalse(isLeaf(10, floor, 10), "floor leaf detached from any log must decay");
    }
}
