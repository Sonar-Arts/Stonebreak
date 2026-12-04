package com.stonebreak.blocks;

import com.openmason.engine.model.Facing;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The block-meta segment of a state string, and how the mesh-variant key reads it. */
class BlockMetaTest {

    private static final String GRID = "chest:grid=B:0:0|I:1005:3|B:0:0";

    @Test
    void aPayloadWithoutMetaIsUnchanged() {
        assertFalse(BlockMeta.hasMeta(GRID));
        assertEquals(GRID, BlockMeta.payload(GRID));
        assertNull(BlockMeta.meta(GRID));
        assertNull(BlockMeta.facing(GRID));
        assertNull(BlockMeta.anim(GRID));
        assertNull(BlockMeta.payload(null));
    }

    @Test
    void metaComposesBesideAPayloadAndSplitsBackOff() {
        String raw = BlockMeta.withAnim(BlockMeta.withFacing(GRID, Facing.EAST), "Open");
        assertEquals(GRID + "^facing=EAST,anim=Open", raw);
        assertTrue(BlockMeta.hasMeta(raw));
        assertEquals(GRID, BlockMeta.payload(raw), "the block's own system never sees the meta");
        assertEquals(Facing.EAST, BlockMeta.facing(raw));
        assertEquals(3, BlockMeta.quarterTurns(raw), "front from -Z (north) round to east: three quarter turns");
        assertEquals(Facing.EAST.quarterTurns(), BlockMeta.quarterTurns(raw), "the facing's own quarter turns");
        assertEquals("Open", BlockMeta.anim(raw));
        assertEquals("Closed", BlockMeta.anim(BlockMeta.withAnim(raw, "Closed")), "a key is replaced in place");
        assertEquals(Facing.EAST, BlockMeta.facing(BlockMeta.withAnim(raw, "Closed")));
    }

    @Test
    void aBlockWithNoStateOfItsOwnCarriesMetaAlone() {
        String raw = BlockMeta.withFacing(null, Facing.SOUTH);
        assertEquals("^facing=SOUTH", raw);
        assertNull(BlockMeta.payload(raw));
        assertEquals(Facing.SOUTH, BlockMeta.facing(raw));
        assertEquals(2, BlockMeta.quarterTurns(raw));
    }

    @Test
    void removingTheLastKeyLeavesThePayload() {
        String raw = BlockMeta.withFacing(GRID, Facing.WEST);
        assertEquals(GRID, BlockMeta.withFacing(raw, null));
        assertNull(BlockMeta.withFacing(BlockMeta.withFacing(null, Facing.WEST), null));
    }

    @Test
    void aNewPayloadKeepsTheOldMeta() {
        String raw = BlockMeta.withFacing(GRID, Facing.EAST);
        assertEquals("chest:grid=x^facing=EAST", BlockMeta.withPayload(raw, "chest:grid=x"));
        assertEquals(GRID, BlockMeta.withFacing(GRID, Facing.NORTH), "the authored front (-Z) is stored as none");
        assertEquals(Facing.NORTH, BlockMeta.AUTHORED_FRONT, "Open Mason models face -Z");
    }

    @Test
    void unsafeAnimationNamesAreRefused() {
        assertTrue(BlockMeta.isValidAnim("Reeled in"));
        assertFalse(BlockMeta.isValidAnim("a,b"));
        assertFalse(BlockMeta.isValidAnim("x=y"));
        assertFalse(BlockMeta.isValidAnim("up^"));
        assertThrows(IllegalArgumentException.class, () -> BlockMeta.withAnim(null, "a,b"));
    }

    @Test
    void unknownFacingNamesReadAsNone() {
        assertNull(BlockMeta.facing("^facing=UP"));
        assertEquals(0, BlockMeta.quarterTurns("^facing=UP"));
    }

    @Test
    void theMeshKeyTurnsWithTheFacingAndIgnoresTheAnimation() {
        assertEquals("Lit", BlockRenderState.meshVariantKey("furnace:state=Lit;in=B:0:0"));
        assertEquals("Lit^WEST", BlockRenderState.meshVariantKey("furnace:state=Lit;in=B:0:0^facing=WEST"));
        assertEquals("^EAST", BlockRenderState.meshVariantKey("^facing=EAST"));
        assertEquals("^EAST", BlockRenderState.meshVariantKey("^facing=EAST,anim=Open"));
        assertNull(BlockRenderState.meshVariantKey("^facing=NORTH"), "the authored front is the plain model");
        assertEquals("^SOUTH", BlockRenderState.meshVariantKey("^facing=SOUTH"));
        assertNull(BlockRenderState.meshVariantKey(GRID + "^anim=Open"), "an animation never remeshes");
        assertEquals("^WEST", BlockRenderState.meshVariantKey(GRID + "^facing=WEST"),
                "a payload-only block still turns");
        assertFalse(BlockRenderState.affectsMesh(GRID + "^facing=NORTH", GRID + "x^facing=NORTH,anim=Open"));
        assertTrue(BlockRenderState.affectsMesh(GRID, GRID + "^facing=SOUTH"));
    }

    @Test
    void facingKeysNameTheirQuarterTurns() {
        assertEquals("Lit^EAST", BlockRenderState.facingKey("Lit", Facing.EAST));
        assertEquals("^WEST", BlockRenderState.facingKey(null, Facing.WEST));
        assertNull(BlockRenderState.facingKey(null, Facing.NORTH));
        assertEquals(3, BlockFacing.quarterTurnsOfKey(BlockType.CHEST, "^EAST"));
        assertEquals(2, BlockFacing.quarterTurnsOfKey(BlockType.CHEST, "Open^SOUTH"));
        assertEquals(-1, BlockFacing.quarterTurnsOfKey(BlockType.CHEST, "Open"));
        assertEquals(1, BlockFacing.quarterTurns(BlockType.CHEST, "chest:grid=x^facing=WEST"));
        for (Facing f : Facing.values()) {
            assertEquals(f, Facing.ofQuarterTurns(f.quarterTurns()), "ofQuarterTurns inverts quarterTurns for " + f);
        }
        assertEquals(0, Facing.NORTH.quarterTurns(), "the authored -Z front is unturned");
        assertEquals(1, Facing.WEST.quarterTurns(), "one JOML quarter turn takes -Z to -X");
        assertEquals(0, BlockFacing.quarterTurns(BlockType.STONE, "^facing=WEST"), "only facing blocks turn");
    }
}
