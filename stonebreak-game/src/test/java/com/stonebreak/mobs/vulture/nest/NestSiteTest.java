package com.stonebreak.mobs.vulture.nest;

import com.openmason.engine.util.BlockPos;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.world.World;
import com.stonebreak.world.operations.WorldConfiguration;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Where nine nest blocks may lie, judged from the blocks that stand there. */
class NestSiteTest {

    private static final int Y = 100;

    private World world;
    private NestSite sites;

    @BeforeEach
    void setUp() {
        world = World.createDetached(new WorldConfiguration(), 3L);
        sites = new NestSite(world);
        for (int x = 9; x <= 11; x++) {
            for (int z = 9; z <= 11; z++) {
                world.setBlockAt(x, Y, z, BlockType.STONE);
            }
        }
    }

    @AfterEach
    void tearDown() {
        world.cleanup();
    }

    @Test
    void aFlatTopTakesANestOnItsGround() {
        assertEquals(new BlockPos(10, Y + 1, 10), sites.at(10, 10));
        assertNull(sites.at(11, 10), "over the edge");
    }

    @Test
    void lowCellsAreFilledButOnlyTwoBlocksDeep() {
        world.setBlockAt(9, Y + 1, 9, BlockType.STONE);
        world.setBlockAt(9, Y + 2, 9, BlockType.DIRT);
        BlockPos at = sites.at(10, 10);
        assertEquals(new BlockPos(10, Y + 3, 10), at);
        assertTrue(sites.lay(at));
        for (int x = 9; x <= 11; x++) {
            for (int z = 9; z <= 11; z++) {
                assertEquals(BlockType.VULTURE_NEST, world.getBlockAt(x, at.y(), z));
                assertEquals(x == 9 && z == 9 ? BlockType.DIRT : BlockType.STONE, world.getBlockAt(x, at.y() - 1, z));
            }
        }
        assertNull(sites.at(10, 10), "a nest is not natural ground: no second one on top");
    }

    @Test
    void steepGroundTakesNone() {
        for (int y = Y + 1; y <= Y + 3; y++) {
            world.setBlockAt(9, y, 9, BlockType.STONE);
        }
        assertNull(sites.at(10, 10));
    }

    @Test
    void plantsAndSnowAreCleared() {
        world.setBlockAt(10, Y + 1, 10, BlockType.SNOW);
        world.setBlockAt(9, Y + 1, 10, BlockType.WILDGRASS);
        world.setBlockAt(9, Y + 2, 10, BlockType.WILDGRASS);
        BlockPos at = sites.at(10, 10);
        assertNotNull(at);
        assertTrue(sites.lay(at));
        assertEquals(BlockType.AIR, world.getBlockAt(9, Y + 2, 10));
    }

    @Test
    void whatSomebodyBuiltOrWaterIsLeftAlone() {
        for (BlockType on : List.of(BlockType.WATER, BlockType.TORCH_PLACED, BlockType.ICE, BlockType.LEAVES,
                BlockType.WOOD_PLANKS, BlockType.STONE_BRICKS)) {
            world.setBlockAt(10, Y + 1, 10, on);
            assertNull(sites.at(10, 10), on + " on the ground");
            world.setBlockAt(10, Y + 1, 10, BlockType.AIR);
        }
        world.setBlockAt(10, Y, 10, BlockType.WOOD_PLANKS);
        assertNull(sites.at(10, 10), "a floor");
    }

    @Test
    void aWildNestLooksDownOnTheGroundAbout() {
        assertEquals(List.of(new BlockPos(10, Y + 1, 10)), sites.spots(0, 0), "a pillar over nothing");
        // Walls as high as it on four of the eight sides: only four are lower.
        for (int[] d : new int[][] {{14, 0}, {-14, 0}, {0, 14}, {0, -14}}) {
            world.setBlockAt(10 + d[0], Y, 10 + d[1], BlockType.STONE);
        }
        assertEquals(List.of(), sites.spots(0, 0));
    }

    @Test
    void theHighestSpotComesFirst() {
        for (int x = 20; x <= 22; x++) {
            for (int z = 20; z <= 22; z++) {
                world.setBlockAt(x, Y + 20, z, BlockType.STONE);
            }
        }
        assertEquals(List.of(new BlockPos(21, Y + 21, 21), new BlockPos(10, Y + 1, 10)), sites.spots(0, 0));
    }
}
