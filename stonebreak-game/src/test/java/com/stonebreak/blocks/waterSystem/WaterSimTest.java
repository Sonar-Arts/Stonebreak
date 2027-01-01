package com.stonebreak.blocks.waterSystem;

import org.joml.Vector3dc;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;

import com.stonebreak.abi.WorldAbi;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.util.DropUtil;
import com.stonebreak.world.DetachedRegion;
import com.stonebreak.world.chunk.ChunkWaterLayer;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mockStatic;

/**
 * Vanilla water mechanics in a {@link DetachedRegion}: spread diamond, waterfall
 * landing, hole-seeking, recession, the infinite-source rule, convergence,
 * fragile blocks, source protection and world-edge safety.
 */
class WaterSimTest {

    private static final int FALLING = ChunkWaterLayer.FALLING;
    private static final int SETTLE_TICKS = 4000;

    private DetachedRegion world;

    @AfterEach
    void tearDown() {
        world.cleanup();
    }

    private void placeSource(int x, int y, int z) {
        world.setBlockAt(x, y, z, BlockType.WATER);
    }

    private int countWaterBlocks() {
        return world.count(type -> type == BlockType.WATER);
    }

    private int countSources() {
        return (int) everyWater().stream().filter(cell -> cell[3] == 0).count();
    }

    /** x, y, z and value of every cell of water. */
    private List<int[]> everyWater() {
        List<int[]> out = new ArrayList<>();
        for (int x = 0; x < 64; x++) {
            for (int y = 0; y < 32; y++) {
                for (int z = 0; z < 64; z++) {
                    int value = world.getWaterValueAt(x, y, z);
                    if (value >= 0) out.add(new int[]{x, y, z, value});
                }
            }
        }
        return out;
    }

    private List<String> state() {
        return everyWater().stream().map(Arrays::toString).toList();
    }

    /** Cells of water that wait for their turn. */
    private int waiting() {
        return world.waiting(WorldAbi.SBG_SYSTEM_WATER);
    }

    /** Runs ticks until no water waits for its turn; fails the test if that never comes. */
    private void tickUntilQuiet() {
        for (int i = 0; i < SETTLE_TICKS; i++) {
            if (waiting() == 0) {
                return;
            }
            world.advance(WorldAbi.SBG_SYSTEM_WATER, 1);
        }
        throw new AssertionError("Water did not settle within " + SETTLE_TICKS + " ticks; " + waiting() + " cells still wait");
    }

    // ===== 0. River markers are sources the sim must not touch =====

    /**
     * A worldgen river surface behaves EXACTLY like the source block it is.
     *
     * <p>This is the whole safety argument for the marker, and it is worth an
     * assertion rather than a comment: the water kernel's banks, its guard rail
     * and every containment measurement behind them were taken against a sim in
     * which worldgen water is a source. If a river value spread differently, or
     * dissipated, or stopped protecting its own cell from being flowed into,
     * all of that would go stale at once.
     *
     * <p>Asserted against a plain source in the same world, so the two cannot
     * drift apart silently: the marked river spreads the identical diamond, and
     * comes out of the settle still marked.
     */
    @Test
    void aRiverMarkerSpreadsExactlyAsASourceAndSurvivesTheSim() {
        world = new DetachedRegion(40, 16, 40);
        world.fillLayer(10, BlockType.STONE);

        // A plain source at one end, a marked river cell at the other, far
        // enough apart (reach is 7) that neither reaches the other.
        placeSource(8, 11, 20);
        placeSource(30, 11, 20);
        world.setWaterValueAt(30, 11, 20, ChunkWaterLayer.river(3));
        tickUntilQuiet();

        assertEquals(ChunkWaterLayer.river(3), world.getWaterValueAt(30, 11, 20),
                "the sim never rewrites a river cell — it reads as a source, and "
                        + "sources are not recomputed");
        for (int dx = -9; dx <= 9; dx++) {
            for (int dz = -9; dz <= 9; dz++) {
                if (Math.abs(dx) + Math.abs(dz) == 0) {
                    continue;
                }
                int plain = world.getBlockAt(8 + dx, 11, 20 + dz) == BlockType.WATER
                        ? world.getWaterValueAt(8 + dx, 11, 20 + dz) : -1;
                int river = world.getBlockAt(30 + dx, 11, 20 + dz) == BlockType.WATER
                        ? world.getWaterValueAt(30 + dx, 11, 20 + dz) : -1;
                assertEquals(plain, river,
                        "a river cell spreads what a source spreads at (" + dx + "," + dz + ")");
            }
        }
    }

    /** And the cell is still source-protected: nothing may flow into it. */
    @Test
    void aRiverMarkerCannotBeFlowedInto() {
        world = new DetachedRegion(20, 16, 20);
        world.fillLayer(10, BlockType.STONE);

        placeSource(10, 11, 10);
        world.setWaterValueAt(10, 11, 10, ChunkWaterLayer.river(0));
        placeSource(12, 11, 10);
        tickUntilQuiet();

        assertEquals(ChunkWaterLayer.river(0), world.getWaterValueAt(10, 11, 10),
                "a neighbouring source never overwrites a river cell");
    }

    // ===== 1. Flat-ground diamond =====

    @Test
    void sourceOnFlatGroundSpreadsSevenBlockDiamond() {
        world = new DetachedRegion(40, 16, 40);
        world.fillLayer(10, BlockType.STONE);

        placeSource(20, 11, 20);
        tickUntilQuiet();

        // Level == Manhattan distance from the source, out to 7.
        for (int dx = -9; dx <= 9; dx++) {
            for (int dz = -9; dz <= 9; dz++) {
                int distance = Math.abs(dx) + Math.abs(dz);
                int x = 20 + dx;
                int z = 20 + dz;
                if (distance <= 7) {
                    assertEquals(BlockType.WATER, world.getBlockAt(x, 11, z),
                        "expected water at distance " + distance + " (" + dx + "," + dz + ")");
                    assertEquals(distance, world.getWaterValueAt(x, 11, z),
                        "wrong level at distance " + distance + " (" + dx + "," + dz + ")");
                } else {
                    assertEquals(BlockType.AIR, world.getBlockAt(x, 11, z),
                        "water overshot to distance " + distance + " (" + dx + "," + dz + ")");
                }
            }
        }
        // 1 source + 4d cells per ring d=1..7
        assertEquals(113, countWaterBlocks());
        assertEquals(1, countSources());
    }

    // ===== 2. Waterfall: falling column + full-strength puddle, no minted sources =====

    @Test
    void fallingColumnLandsAsFullStrengthPuddle() {
        world = new DetachedRegion(40, 20, 40);
        world.fillLayer(4, BlockType.STONE);

        placeSource(20, 14, 20); // midair source
        tickUntilQuiet();

        // Midair source pours straight down — no sideways spread at source height.
        assertEquals(BlockType.AIR, world.getBlockAt(21, 14, 20));
        assertEquals(BlockType.AIR, world.getBlockAt(19, 14, 20));

        // The whole column below the source is falling water.
        for (int y = 5; y <= 13; y++) {
            assertEquals(BlockType.WATER, world.getBlockAt(20, y, 20), "column gap at y=" + y);
            assertEquals(FALLING, world.getWaterValueAt(20, y, 20), "column cell not falling at y=" + y);
        }

        // The landed column spreads at full source strength: neighbors at
        // Manhattan distance d get level d, reach 7 — the vanilla waterfall puddle.
        for (int d = 1; d <= 7; d++) {
            assertEquals(BlockType.WATER, world.getBlockAt(20 + d, 5, 20));
            assertEquals(d, world.getWaterValueAt(20 + d, 5, 20), "puddle level wrong at distance " + d);
        }
        assertEquals(BlockType.AIR, world.getBlockAt(28, 5, 20));

        // Regression: waterfall bases must never mint new sources.
        assertEquals(1, countSources());
    }

    // ===== 3. Hole-seeking =====

    @Test
    void flowPrefersNearestHoleWithinRange() {
        world = new DetachedRegion(40, 16, 40);
        world.fillLayer(0, BlockType.STONE);
        world.fillLayer(10, BlockType.STONE);
        world.put(23, 10, 20, BlockType.AIR); // hole 3 east of the source

        placeSource(20, 11, 20);
        tickUntilQuiet();

        // Directed flow: east toward the hole only.
        assertEquals(BlockType.WATER, world.getBlockAt(21, 11, 20));
        assertEquals(BlockType.WATER, world.getBlockAt(22, 11, 20));
        assertEquals(BlockType.WATER, world.getBlockAt(23, 11, 20));
        assertEquals(BlockType.AIR, world.getBlockAt(19, 11, 20), "flowed away from the hole");
        assertEquals(BlockType.AIR, world.getBlockAt(20, 11, 19), "flowed sideways despite hole");
        assertEquals(BlockType.AIR, world.getBlockAt(20, 11, 21), "flowed sideways despite hole");

        // And it pours down through the hole.
        assertEquals(FALLING, world.getWaterValueAt(23, 10, 20));
    }

    @Test
    void holeBeyondSearchRangeMeansAllDirections() {
        world = new DetachedRegion(40, 16, 40);
        world.fillLayer(0, BlockType.STONE);
        world.fillLayer(10, BlockType.STONE);
        world.put(25, 10, 20, BlockType.AIR); // hole 5 east — out of the 4-block scan

        placeSource(20, 11, 20);
        tickUntilQuiet();

        assertEquals(BlockType.WATER, world.getBlockAt(19, 11, 20), "west should flow (no hole in range)");
        assertEquals(BlockType.WATER, world.getBlockAt(20, 11, 19));
        assertEquals(BlockType.WATER, world.getBlockAt(20, 11, 21));
        assertEquals(BlockType.WATER, world.getBlockAt(21, 11, 20));
    }

    // ===== 4. Recession =====

    @Test
    void removingSourceDrainsAllFlow() {
        world = new DetachedRegion(40, 16, 40);
        world.fillLayer(10, BlockType.STONE);

        placeSource(20, 11, 20);
        tickUntilQuiet();
        assertEquals(113, countWaterBlocks());

        world.setBlockAt(20, 11, 20, BlockType.AIR);
        tickUntilQuiet();
        assertEquals(0, countWaterBlocks(), "flow should fully recede once the source is gone");
    }

    @Test
    void cuttingWaterfallSupplyDrainsColumnAndPuddle() {
        world = new DetachedRegion(40, 20, 40);
        world.fillLayer(4, BlockType.STONE);

        placeSource(20, 14, 20);
        tickUntilQuiet();
        assertTrue(countWaterBlocks() > 100);

        world.setBlockAt(20, 14, 20, BlockType.AIR);
        tickUntilQuiet();
        assertEquals(0, countWaterBlocks());
    }

    // ===== 5. Infinite-source rule =====

    @Test
    void gapBetweenTwoSourcesOverSolidBecomesSource() {
        world = new DetachedRegion(40, 16, 40);
        world.fillLayer(10, BlockType.STONE);

        placeSource(20, 11, 20);
        placeSource(22, 11, 20);
        tickUntilQuiet();

        assertEquals(BlockType.WATER, world.getBlockAt(21, 11, 20));
        assertEquals(0, world.getWaterValueAt(21, 11, 20), "S _ S gap over solid must become a source");
    }

    @Test
    void gapBetweenTwoSourcesOverAirStaysFlowing() {
        world = new DetachedRegion(40, 16, 40);
        world.fillLayer(0, BlockType.STONE);
        world.fillLayer(10, BlockType.STONE);
        world.put(21, 10, 20, BlockType.AIR); // hole directly under the gap

        placeSource(20, 11, 20);
        placeSource(22, 11, 20);
        tickUntilQuiet();

        assertEquals(BlockType.WATER, world.getBlockAt(21, 11, 20));
        assertNotEquals(0, world.getWaterValueAt(21, 11, 20),
            "gap over a hole must not become a source (below is neither solid nor a source)");
        assertEquals(2, countSources());
    }

    // ===== 6. Convergence / no oscillation =====

    @Test
    void unsuppliedFlowIslandDriesUp() {
        world = new DetachedRegion(16, 16, 16);

        world.put(5, 5, 5, BlockType.WATER);
        world.setWaterValueAt(5, 5, 5, 3); // hand-crafted inconsistent state: flow with no supply
        world.reloadCube(0, 0, 0); // flowing water is looked at when its cube comes
        world.advance(WorldAbi.SBG_SYSTEM_WATER, 1);
        assertEquals(1, waiting());
        tickUntilQuiet();

        assertEquals(BlockType.AIR, world.getBlockAt(5, 5, 5));
    }

    @Test
    void settledWaterfallIsAFixedPoint() {
        world = new DetachedRegion(40, 20, 40);
        world.fillLayer(4, BlockType.STONE);

        placeSource(20, 14, 20);
        tickUntilQuiet();
        List<String> settled = state();

        // Re-evaluate the landing zone; a correct recompute must not disturb it.
        // (Guards the falling-supplies-at-full-strength rule — if landed falling
        // water didn't sustain its level-1 neighbors, the puddle would oscillate.)
        // Another floor under a cell makes it work itself out again.
        world.setBlockAt(20, 4, 20, BlockType.DIRT);
        for (int d = 1; d <= 3; d++) {
            world.setBlockAt(20 + d, 4, 20, BlockType.DIRT);
            world.setBlockAt(20 - d, 4, 20, BlockType.DIRT);
            world.setBlockAt(20, 4, 20 + d, BlockType.DIRT);
            world.setBlockAt(20, 4, 20 - d, BlockType.DIRT);
        }
        assertEquals(13, waiting());
        tickUntilQuiet();

        assertEquals(settled, state(), "settled waterfall must be a fixed point");
    }

    // ===== 7. Fragile blocks =====

    @Test
    void flowingWaterBreaksFlowers() {
        world = new DetachedRegion(40, 16, 40);
        world.fillLayer(10, BlockType.STONE);
        world.put(21, 11, 20, BlockType.ROSE);

        List<String> drops = new ArrayList<>();
        try (MockedStatic<DropUtil> dropUtil = mockStatic(DropUtil.class, Mockito.CALLS_REAL_METHODS)) {
            dropUtil.when(() -> DropUtil.createBlockDrop(any(), any(), any(), any())).thenAnswer(inv -> {
                Vector3dc at = inv.getArgument(1);
                drops.add(inv.<BlockType>getArgument(2).name() + " " + (int) at.x() + " " + (int) at.y() + " " + (int) at.z());
                return null;
            });
            placeSource(20, 11, 20);
            tickUntilQuiet();
        }

        assertEquals(BlockType.WATER, world.getBlockAt(21, 11, 20));
        assertEquals(List.of("ROSE 21 11 20"), drops, "flower should pop as a drop when flooded");
    }

    // ===== 8. Source protection =====

    @Test
    void flowNeverOverwritesSources() {
        world = new DetachedRegion(40, 16, 40);
        world.fillLayer(10, BlockType.STONE);

        placeSource(20, 11, 20);
        placeSource(21, 11, 20);
        tickUntilQuiet();

        assertEquals(0, world.getWaterValueAt(20, 11, 20));
        assertEquals(0, world.getWaterValueAt(21, 11, 20));
        assertEquals(2, countSources(), "adjacent sources must survive with none minted");
    }

    @Test
    void fallingWaterConnectsToButDoesNotReplaceSourceBelow() {
        world = new DetachedRegion(16, 20, 16);
        world.fillLayer(4, BlockType.STONE);

        placeSource(8, 5, 8);  // pool source on the ground
        placeSource(8, 10, 8); // source pouring from above
        tickUntilQuiet();

        assertEquals(0, world.getWaterValueAt(8, 5, 8), "source below a waterfall must survive");
        for (int y = 6; y <= 9; y++) {
            assertEquals(FALLING, world.getWaterValueAt(8, y, 8));
        }
    }

    // ===== 9. World edge / unloaded chunks =====

    @Test
    void flowStopsCleanlyAtUnloadedBoundary() {
        world = new DetachedRegion(8, 16, 8);
        world.fillLayer(10, BlockType.STONE);

        placeSource(0, 11, 0); // corner: two directions lead into cubes that are not loaded
        tickUntilQuiet();

        assertEquals(BlockType.WATER, world.getBlockAt(1, 11, 0));
        assertEquals(BlockType.WATER, world.getBlockAt(0, 11, 1));
        assertEquals(0, world.getWaterValueAt(0, 11, 0));
        assertNotEquals(0, countWaterBlocks());
        assertFalse(world.hasCube(-1, 0, 0) || world.hasCube(0, 0, -1), "nothing was made for it beyond the edge");
    }
}
