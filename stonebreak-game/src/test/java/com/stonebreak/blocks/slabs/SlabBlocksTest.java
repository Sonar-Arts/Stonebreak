package com.stonebreak.blocks.slabs;

import com.openmason.engine.model.Facing;
import com.stonebreak.blocks.BlockMeta;
import com.stonebreak.blocks.BlockShape;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.SboFacing;
import com.stonebreak.blocks.stairs.StairShape;
import com.stonebreak.crafting.CraftingManager;
import com.stonebreak.crafting.RecipeLoader;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.world.TestWorld;
import com.stonebreak.world.lighting.BlockOpacity;
import com.stonebreak.world.operations.WorldConfiguration;
import com.stonebreak.world.physics.WorldPhysics;
import com.stonebreak.world.voxel.StonebreakBlockTable;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The slab set from the REAL SBOs: every block has a slab and a wall, crafted, shaped and turned right. */
class SlabBlocksTest {

    /** Slab family → the block it is made of. */
    private static final Map<String, String> FAMILIES = new LinkedHashMap<>();

    static {
        FAMILIES.put("oak", "wood_planks");
        FAMILIES.put("elm", "elm_wood_planks");
        FAMILIES.put("pine", "pine_wood_planks");
        FAMILIES.put("cypress", "cypress_planks");
        FAMILIES.put("dry_oak", "dry_oak_planks");
        FAMILIES.put("brick", "bricks_block");
        FAMILIES.put("stone_brick", "stone_bricks");
        FAMILIES.put("cobblestone", "cobblestone");
        FAMILIES.put("sandstone", "sand_stone");
        FAMILIES.put("red_sandstone", "red_sand_stone");
        FAMILIES.put("cobbled_sandstone", "cobbled_sandstone");
        FAMILIES.put("cobbled_red_sandstone", "cobbled_red_sandstone");
    }

    private static CraftingManager crafting;

    @BeforeAll
    static void load() {
        BlockType.values();
        ItemType.values();
        crafting = new CraftingManager();
        RecipeLoader.loadFromSBOs(crafting);
    }

    private static BlockType block(String id) {
        BlockType type = BlockType.getByObjectId("stonebreak:" + id);
        assertNotNull(type, id + " is not registered");
        return type;
    }

    @Test
    void aRowCraftsTheSlabAndAColumnTheWall() {
        FAMILIES.forEach((family, source) -> {
            ItemStack one = new ItemStack(block(source), 1);
            ItemStack row = crafting.craftItem(List.of(List.of(one, one, one)));
            ItemStack column = crafting.craftItem(List.of(List.of(one), List.of(one), List.of(one)));
            assertNotNull(row, "a row of " + source + " crafts nothing");
            assertNotNull(column, "a column of " + source + " crafts nothing");
            assertEquals(block(family + "_slab"), row.getItem());
            assertEquals(block(family + "_wall"), column.getItem());
            assertEquals(6, row.getCount());
            assertEquals(6, column.getCount());
        });
    }

    @Test
    void anLOfThreeCraftsFourCornerWallsWhicheverWayItPoints() {
        FAMILIES.forEach((family, source) -> {
            ItemStack one = new ItemStack(block(source), 1);
            for (int empty = 0; empty < 4; empty++) {
                ItemStack[] grid = {one, one, one, one};
                grid[empty] = null;
                ItemStack out = crafting.craftItem(List.of(java.util.Arrays.asList(grid[0], grid[1]),
                        java.util.Arrays.asList(grid[2], grid[3])));
                assertNotNull(out, "an L of " + source + " open at " + empty + " crafts nothing");
                assertEquals(block(family + "_corner_wall"), out.getItem());
                assertEquals(4, out.getCount());
            }
        });
    }

    @Test
    void aCornerWallOpensTowardItsPlacer() {
        StairShape shape = StairShape.of(block("oak_corner_wall"));
        for (float lookX : new float[]{-1, 1}) {
            for (float lookZ : new float[]{-1, 1}) {
                for (float skew : new float[]{0.2f, 1f, 5f}) { // anywhere within the quadrant
                    Facing facing = SboFacing.placedFacing(block("oak_corner_wall"), lookX * skew, lookZ);
                    for (float x : new float[]{-1, 1}) {
                        for (float z : new float[]{-1, 1}) {
                            boolean open = x == -lookX && z == -lookZ;
                            assertEquals(open ? 0f : 1f, shape.heightAt(facing, 0.5f + 0.25f * x, 0.5f + 0.25f * z), 1e-6f,
                                    "look " + lookX * skew + "," + lookZ + " quarter " + x + "," + z);
                        }
                    }
                }
            }
        }
    }

    @Test
    void everySlabAndWallIsHalfABlockOfItsSource() {
        List<BlockType> slabs = new ArrayList<>();
        FAMILIES.forEach((family, source) -> {
            BlockType slabBlock = block(family + "_slab");
            BlockType wall = block(family + "_wall");
            for (float[] box : StairShape.of(slabBlock).cellBoxes(null)) {
                assertArrayEquals(new float[]{0, 0, 0, 1, 0.5f, 1}, box, 1e-6f, slabBlock.name());
            }
            for (float[] box : StairShape.of(wall).cellBoxes(null)) {
                assertArrayEquals(new float[]{0, 0, 0.5f, 1, 1, 1}, box, 1e-6f, wall.name());
            }
            assertFalse(SboFacing.enabled(slabBlock), slabBlock + " looks the same from every side");
            assertTrue(SboFacing.enabled(wall), wall + " must turn to its placer");
            assertTrue(BlockOpacity.isOpaque(slabBlock), slabBlock + " roofs what is under it");
            assertFalse(BlockOpacity.isOpaque(wall), wall + " leaves half its column open to the sky");
            BlockType corner = block(family + "_corner_wall");
            assertTrue(corner.isCornerWall() && !wall.isCornerWall() && SboFacing.enabled(corner), corner.name());
            List<float[]> boxes = StairShape.of(corner).cellBoxes(null);
            assertEquals(4, boxes.size(), corner.name()); // one per triangle of the two top rectangles
            for (int i = 0; i < 4; i++) {
                float[] expected = i < 2 ? new float[]{0, 0, 0.5f, 1, 1, 1} : new float[]{0.5f, 0, 0, 1, 1, 0.5f};
                assertArrayEquals(expected, boxes.get(i), 1e-6f, corner.name());
            }
            for (BlockType slab : List.of(slabBlock, wall, corner)) {
                assertTrue(slab.isPartialBlock() && slab.isSolid(), slab.name());
                assertEquals(slab == slabBlock, slab.isSlab(), slab.name());
                assertFalse(StonebreakBlockTable.isUnitCube(slab), slab.name());
                assertFalse(slab.canHoldTorch(), slab.name());
                assertEquals(block(source).getHardness(), slab.getHardness(), slab.name());
                slabs.add(slab);
            }
        });
        assertEquals(slabs.size(), java.util.Arrays.stream(BlockType.values()).filter(BlockType::isPartialBlock).count());
    }

    /** The placed wall fills the half away from the placer; physics and BlockShape agree on it. */
    @Test
    void aWallStandsOnTheFarSideOfTheCellFromItsPlacer() {
        TestWorld world = new TestWorld(new WorldConfiguration(4, 1), 1L, true);
        try {
            BlockType wall = block("oak_wall");
            float[][] looks = {{0, 1}, {0, -1}, {1, 0}, {-1, 0}};
            for (int i = 0; i < looks.length; i++) {
                int x = 2 + 2 * i;
                Facing facing = SboFacing.placedFacing(looks[i][0], looks[i][1]);
                world.setBlockRaw(x, 11, 4, wall);
                world.setBlockStateAt(x, 11, 4, BlockMeta.whole(BlockMeta.withFacing(null, facing)));
                double farX = x + 0.5 + 0.3 * looks[i][0], farZ = 4.5 + 0.3 * looks[i][1];
                double nearX = x + 0.5 - 0.3 * looks[i][0], nearZ = 4.5 - 0.3 * looks[i][1];
                assertEquals(1f, height(world, x, farX, farZ), 1e-6f, "far half, looking " + facing.opposite());
                assertEquals(0f, height(world, x, nearX, nearZ), 1e-6f, "near half, looking " + facing.opposite());
                assertEquals(1f, top(world, x, farX, farZ), 1e-6f);
                assertEquals(0f, top(world, x, nearX, nearZ), 1e-6f);
            }
            world.setBlockRaw(2, 11, 7, block("oak_slab"));
            assertEquals(0.5f, BlockShape.collisionHeight(world, 2, 11, 7), 1e-6f);
            assertEquals(0.5f, world.physics().cellTop(2, 11, 7, 2.1f, 7.1f, 2.9f, 7.9f, WorldPhysics.SOLID), 1e-6f);
        } finally {
            world.cleanup();
        }
    }

    private static float height(TestWorld world, int cellX, double x, double z) {
        return BlockShape.collisionHeight(world, cellX, 11, 4, x - 0.05, z - 0.05, x + 0.05, z + 0.05);
    }

    private static float top(TestWorld world, int cellX, double x, double z) {
        return world.physics().cellTop(cellX, 11, 4, (float) x - 0.05f, (float) z - 0.05f,
                (float) x + 0.05f, (float) z + 0.05f, WorldPhysics.SOLID);
    }
}
