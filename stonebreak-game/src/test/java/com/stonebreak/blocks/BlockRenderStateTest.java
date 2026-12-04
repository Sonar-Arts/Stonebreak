package com.stonebreak.blocks;

import com.stonebreak.blocks.stairs.StairState;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Which per-block state changes are worth a chunk rebuild, and which mesh
 * variant a state string names.
 */
class BlockRenderStateTest {

    @Test
    void everyStairFacingIsItsOwnVariantKey() {
        // The mesher looks the stamp up by this key and the renderer registers rotated stamps under it
        // (StampVariants.registerSboFacing). Distinct facings must stay distinct keys, or they'd share a stamp;
        // the authored facing is the plain model.
        java.util.Set<String> keys = new java.util.HashSet<>();
        for (com.openmason.engine.model.Facing climb : com.openmason.engine.model.Facing.values()) {
            keys.add(String.valueOf(BlockRenderState.meshVariantKey(StairState.climbing(climb))));
        }
        assertEquals(com.openmason.engine.model.Facing.values().length, keys.size());
        assertTrue(keys.contains("null"), "one facing is the authored model");
    }

    @Test
    void aPayloadCarryingStateProjectsToItsVariantOnly() {
        assertEquals("Lit", BlockRenderState.meshVariantKey(
                "furnace:state=Lit;ing=B:1:1;fuel=B:2:1;out=B:0:0;burn=40;burnTotal=80;cook=7"));
        assertEquals("Unlit", BlockRenderState.meshVariantKey("furnace:state=Unlit"));
    }

    @Test
    void aCraftingTableGridNamesNoVariantAndNeverRemeshes() {
        // Issue #307: the grid is persisted in the block state, and every slot edit
        // rewrites it. Those edits must not rebuild the chunk mesh.
        String empty = "workbench:grid=B:0:0|B:0:0|B:0:0|B:0:0|B:0:0|B:0:0|B:0:0|B:0:0|B:0:0";
        String filled = "workbench:grid=B:5:3|B:0:0|B:0:0|B:0:0|I:46:1|B:0:0|B:0:0|B:0:0|B:0:0";
        assertNull(BlockRenderState.meshVariantKey(filled));
        assertFalse(BlockRenderState.affectsMesh(empty, filled));
        assertFalse(BlockRenderState.affectsMesh(null, empty));
    }

    @Test
    void thePlacedLeafMarkerNamesNoVariant() {
        // It only steers leaf decay; writing it right after placement must not queue a remesh.
        assertNull(BlockRenderState.meshVariantKey(com.stonebreak.blocks.leaves.LeafState.PLACED));
        assertFalse(BlockRenderState.affectsMesh(null, com.stonebreak.blocks.leaves.LeafState.PLACED));
    }

    @Test
    void absentStatesHaveNoVariant() {
        assertNull(BlockRenderState.meshVariantKey(null));
        assertNull(BlockRenderState.meshVariantKey(""));
        assertNull(BlockRenderState.meshVariantKey("   "));
    }

    @Test
    void identicalStatesNeverRemesh() {
        assertFalse(BlockRenderState.affectsMesh(null, null));
        assertFalse(BlockRenderState.affectsMesh("^facing=EAST", "^facing=EAST"));
    }

    @Test
    void aStairFacingChangeRemeshes() {
        assertTrue(BlockRenderState.affectsMesh(
                StairState.climbing(com.openmason.engine.model.Facing.SOUTH),
                StairState.climbing(com.openmason.engine.model.Facing.WEST)));
        // Placement writes the first facing onto a cell that had no state (any turned one remeshes; the stair that
        // climbs south is the model as authored in Open Mason).
        assertTrue(BlockRenderState.affectsMesh(null,
                StairState.climbing(com.openmason.engine.model.Facing.NORTH)));
        assertFalse(BlockRenderState.affectsMesh(null,
                StairState.climbing(com.openmason.engine.model.Facing.SOUTH)));
    }

    @Test
    void furnaceProgressDoesNotRemeshButLightingDoes() {
        String unlitIdle = "furnace:state=Unlit;ing=B:0:0;fuel=B:0:0;out=B:0:0;burn=0;burnTotal=0;cook=0";
        String unlitCooking = "furnace:state=Unlit;ing=B:1:1;fuel=B:0:0;out=B:0:0;burn=0;burnTotal=0;cook=7";
        String lit = "furnace:state=Lit;ing=B:1:1;fuel=B:2:1;out=B:0:0;burn=40;burnTotal=80;cook=7";

        assertFalse(BlockRenderState.affectsMesh(unlitIdle, unlitCooking),
                "contents and progress arrive every tick and must not rebuild the chunk");
        assertTrue(BlockRenderState.affectsMesh(unlitCooking, lit));
        assertTrue(BlockRenderState.affectsMesh(lit, null), "a broken furnace clears its state");
    }
}
