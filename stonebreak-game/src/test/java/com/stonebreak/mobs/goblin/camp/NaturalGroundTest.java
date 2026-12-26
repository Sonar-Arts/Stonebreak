package com.stonebreak.mobs.goblin.camp;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.world.generation.NativeCubeGenerator;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * What goblins count as the world's own ground. Everything worldgen places is natural — a tree or a
 * boulder beside a cave must not make it "someone's house" — but only ground roofs a camp.
 */
class NaturalGroundTest {

    @Test
    void everyBlockWorldgenPlacesIsNatural() {
        for (NativeCubeGenerator.Block role : NativeCubeGenerator.Block.values()) {
            BlockType b = byName(role.name());
            assertNotNull(b, "worldgen block " + role + " has a BlockType");
            assertTrue(NaturalGround.isNatural(b), role + " is placed by worldgen, so it is natural");
        }
        for (BlockType grown : new BlockType[] {BlockType.OAK_SAPLING, BlockType.ELM_SAPLING,
                BlockType.PINE_SAPLING, BlockType.CYPRESS_SAPLING, BlockType.DRY_OAK_SAPLING}) {
            assertTrue(NaturalGround.isNatural(grown), grown.name() + " grows on its own");
        }
    }

    @Test
    void treesAndBouldersAreNoRoof() {
        for (BlockType b : new BlockType[] {BlockType.WOOD, BlockType.PINE, BlockType.ELM_WOOD_LOG,
                BlockType.CYPRESS_LOG, BlockType.DRY_OAK_LOG, BlockType.LEAVES, BlockType.COBBLESTONE,
                BlockType.COBBLED_SANDSTONE, BlockType.COBBLED_RED_SANDSTONE}) {
            assertFalse(NaturalGround.isGroundRoof(b), b.name() + " roofs no camp");
            assertFalse(NaturalGround.isDiggable(b), b.name() + " is not dug");
        }
        assertTrue(NaturalGround.isGroundRoof(BlockType.STONE));
        assertTrue(NaturalGround.isGroundRoof(BlockType.DIRT));
        assertTrue(NaturalGround.isGroundRoof(BlockType.SANDSTONE));
    }

    @Test
    void whatPeopleBuildStaysBuilt() {
        for (BlockType b : new BlockType[] {BlockType.WOOD_PLANKS, BlockType.TORCH_PLACED, BlockType.CHEST,
                BlockType.STONE_BRICKS, BlockType.WOOL, BlockType.OAK_DOOR, BlockType.WORKBENCH}) {
            assertFalse(NaturalGround.isNatural(b), b.name());
        }
    }

    private static BlockType byName(String name) {
        try {
            return (BlockType) BlockType.class.getField(name).get(null);
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }
}
