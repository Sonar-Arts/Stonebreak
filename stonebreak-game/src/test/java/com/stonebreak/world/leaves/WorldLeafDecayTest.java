package com.stonebreak.world.leaves;

import com.stonebreak.abi.WorldAbi;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.world.TestWorld;
import com.stonebreak.world.operations.WorldConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Leaf decay in a real world: the reachability flood runs over the world's physics cache (OpenMason
 * #116's {@code cn_flood}), where {@code WorldPhysics} gives leaves and logs their own categories, and
 * a chop reaches the cache through {@code World.setBlockAt}. The rules themselves are pinned in
 * {@link LeafDecaySystemTest}; this pins whole trees.
 */
class WorldLeafDecayTest {

    private TestWorld world;

    @BeforeEach
    void setUp() {
        // A detached world: writes create the cubes, and what was never written is known to be air. The
        // neighbours are made here, so that the trees stand among loaded cubes as they do in play.
        world = new TestWorld(new WorldConfiguration(8, 4), 1L, true);
        for (int cx = -1; cx <= 1; cx++) {
            for (int cz = -1; cz <= 1; cz++) {
                world.ensureCube(cx, 0, cz);
            }
        }
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                world.setBlockAt(x, 10, z, BlockType.STONE);
            }
        }
        // Two trees: one to chop, one that must keep its leaves.
        for (int y = 11; y <= 14; y++) {
            world.setBlockAt(4, y, 4, BlockType.WOOD);
            world.setBlockAt(11, y, 11, BlockType.WOOD);
        }
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                world.setBlockAt(4 + dx, 15, 4 + dz, BlockType.LEAVES);
                world.setBlockAt(11 + dx, 15, 11 + dz, BlockType.LEAVES);
            }
        }
    }

    @AfterEach
    void tearDown() {
        world.cleanup();
    }

    private int leavesAround(int cx, int cz) {
        int n = 0;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (world.getBlockAt(cx + dx, 15, cz + dz) == BlockType.LEAVES) {
                    n++;
                }
            }
        }
        return n;
    }

    @Test
    void choppingATrunkDecaysItsCanopyAndOnlyIts() {
        world.advance(WorldAbi.SBG_SYSTEM_LEAVES, 5); // the physics cache now holds both trees
        assertEquals(9, leavesAround(4, 4));

        for (int y = 11; y <= 14; y++) {
            world.setBlockAt(4, y, 4, BlockType.AIR); // through the funnel: physics and the sim hear it
        }
        world.advance(WorldAbi.SBG_SYSTEM_LEAVES, 200);

        assertEquals(0, leavesAround(4, 4), "the chopped tree's canopy decays");
        assertEquals(9, leavesAround(11, 11), "the standing tree keeps its leaves");
    }

    @Test
    void aLogPlacedBackRescuesTheCanopy() {
        world.advance(WorldAbi.SBG_SYSTEM_LEAVES, 5);
        world.setBlockAt(4, 14, 4, BlockType.AIR);
        world.setBlockAt(4, 14, 4, BlockType.WOOD); // within the same tick: nothing may decay
        world.advance(WorldAbi.SBG_SYSTEM_LEAVES, 200);
        assertEquals(9, leavesAround(4, 4));
    }
}
