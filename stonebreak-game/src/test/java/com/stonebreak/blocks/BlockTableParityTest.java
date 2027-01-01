package com.stonebreak.blocks;

import com.stonebreak.assets.GameContent;
import com.stonebreak.blocks.registry.BlockRegistry;
import com.stonebreak.format.sbo.SBOParseResult;
import com.stonebreak.frozen.FrozenBlockType;
import com.stonebreak.frozen.FrozenItemType;
import com.stonebreak.items.ItemType;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** libstonebreak's tables of blocks and items against the Java that made them before (#479), field by field. */
class BlockTableParityTest {

    private static String describe(FrozenBlockType b) {
        return b.name() + "|" + b.getId() + "|" + b.getName() + "|" + b.isSolid() + "|" + b.isBreakable() + "|" + b.getAtlasX() + "|" + b.getAtlasY() + "|"
            + b.getHardness() + "|" + b.getRenderTraits().toString().replace("Frozen", "Block") + "|" + b.isFlower() + b.holdsWater() + b.growsInWater()
            + b.passesProjectiles() + b.isStairs() + b.isSlab() + b.isWall() + b.isCornerWall() + b.isPartialBlock() + b.fillsHalf() + b.collidesByModel()
            + b.isLog() + b.isLeaves() + b.canHoldTorch() + "|" + b.getCollisionHeight() + "|" + b.getCollisionHeight(3) + "|" + b.getVisualHeight(3);
    }

    private static String describe(BlockType b) {
        return b.name() + "|" + b.getId() + "|" + b.getName() + "|" + b.isSolid() + "|" + b.isBreakable() + "|" + b.getAtlasX() + "|" + b.getAtlasY() + "|"
            + b.getHardness() + "|" + b.getRenderTraits() + "|" + b.isFlower() + b.holdsWater() + b.growsInWater()
            + b.passesProjectiles() + b.isStairs() + b.isSlab() + b.isWall() + b.isCornerWall() + b.isPartialBlock() + b.fillsHalf() + b.collidesByModel()
            + b.isLog() + b.isLeaves() + b.canHoldTorch() + "|" + b.getCollisionHeight() + "|" + b.getCollisionHeight(3) + "|" + b.getVisualHeight(3);
    }

    /** Was {@code StonebreakBlockTable.isUnitCube}. */
    private static boolean wasUnitCube(FrozenBlockType type, boolean facing) {
        if (type == FrozenBlockType.AIR || type == FrozenBlockType.WATER) return false;
        return !(type.isFlower() || type.collidesByModel() || type == FrozenBlockType.SNOW || type == FrozenBlockType.CACTUS
            || type == FrozenBlockType.LIMESTONE_STALAGMITE || facing || type.isAnimated() || type.name().endsWith("SAPLING") || type.growsInWater()
            || type == FrozenBlockType.TILLED_DIRT || type == FrozenBlockType.WHEAT_CROP);
    }

    @Test
    @Tag("data") // reads every shipped file twice
    void everyBlockIsWhatItWas() {
        assertEquals(Arrays.stream(FrozenBlockType.values()).map(BlockTableParityTest::describe).toList(),
            Arrays.stream(BlockType.values()).map(BlockTableParityTest::describe).toList());
        for (FrozenBlockType was : FrozenBlockType.values()) {
            BlockType is = BlockType.getById(was.getId());
            assertEquals(was.name(), is.name());
            boolean facing = BlockRegistry.getInstance().getById(was.getId()).map(e -> e.properties().facing()).orElse(false);
            assertEquals(facing, SboFacing.enabled(is), was.name());
            assertEquals(wasUnitCube(was, facing), is.isUnitCube(), was.name());
            assertEquals(was.isAnimated(), is.hasClips(), was.name());
            if (is.objectId() != null) assertSame(is, BlockType.getByObjectId(is.objectId()));
        }
    }

    @Test
    @Tag("data")
    void everyItemIsWhatItWas() {
        assertEquals(Arrays.stream(FrozenItemType.values()).map(i -> i.name() + "|" + i.getId() + "|" + i.getName() + "|" + i.getAtlasX() + "|" + i.getAtlasY()
                + "|" + i.getCategory() + "|" + i.getMaxStackSize() + "|" + FrozenItemType.objectIdFor(i) + "|" + i.getDefaultState()).toList(),
            Arrays.stream(ItemType.values()).map(i -> i.name() + "|" + i.getId() + "|" + i.getName() + "|" + i.getAtlasX() + "|" + i.getAtlasY()
                + "|" + i.getCategory() + "|" + i.getMaxStackSize() + "|" + ItemType.objectIdFor(i) + "|" + i.getDefaultState()).toList());
        for (FrozenItemType was : FrozenItemType.values()) assertEquals(was.name(), ItemType.getById(was.getId()).name());
    }

    /** The constants are the lists in {@code names.hpp}: a name on one side alone would be a block C++ or Java does not know by name. */
    @Test
    void theConstantsAreTheNativeLists() throws IllegalAccessException {
        assertEquals(constants(BlockType.class), Arrays.stream(BlockType.values()).limit(constants(BlockType.class).size()).map(BlockType::name).toList());
        assertEquals(constants(ItemType.class), Arrays.stream(ItemType.values()).limit(constants(ItemType.class).size()).map(ItemType::name).toList());
    }

    private static List<String> constants(Class<?> type) throws IllegalAccessException {
        List<String> names = new java.util.ArrayList<>();
        for (Field f : type.getDeclaredFields()) {
            if (!Modifier.isStatic(f.getModifiers()) || !Modifier.isPublic(f.getModifiers()) || f.getType() != type) continue;
            assertEquals(f.getName(), f.get(null).toString());
            names.add(f.getName());
        }
        return names;
    }

    @Test
    void aBlockFollowsItsFile() {
        assertEquals("RED_SANDSTONE|" + BlockType.RED_SANDSTONE.getId(), BlockType.getByObjectId("stonebreak:red_sand_stone").name() + "|"
            + BlockRegistry.getInstance().get("stonebreak:red_sand_stone").orElseThrow().numericId());
        assertNull(BlockType.AIR.objectId());
        assertEquals(BlockRenderTraits.OPAQUE_CUBE, BlockType.STONE.getRenderTraits());
        assertTrue(BlockType.OAK_DOOR.isAnimated() && BlockType.OAK_DOOR.hasClips() && BlockType.OAK_DOOR.isAuthoredTransparent() && !BlockType.OAK_DOOR.isUnitCube());
        assertTrue(BlockType.STONE.isUnitCube() && BlockType.CHEST.facesPlacer() && !BlockType.CHEST.isUnitCube());
    }

    @Test
    void theSameFileIsTheSameObject() {
        List<SBOParseResult> once = GameContent.get().blocks(), again = GameContent.get().blocks();
        for (int i = 0; i < once.size(); i++) assertSame(once.get(i), again.get(i));
    }
}
