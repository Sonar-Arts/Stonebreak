package com.stonebreak.rendering.sbo;

import com.openmason.engine.voxel.stamp.BlockStamps;
import com.stonebreak.blocks.BlockMeta;
import com.stonebreak.blocks.BlockRenderState;
import com.stonebreak.blocks.BlockType;
import com.openmason.engine.model.Facing;
import com.stonebreak.format.sbo.SBOParseResult;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The generic facing on a STATIC block: every model of the block (its default and each SBO state) is registered
 * turned to the three non-authored facings, under exactly the key the mesher projects a cell's state + block meta
 * to ({@code BlockRenderState.meshVariantKey}). Exercised on the furnace (a static block with SBO states), whatever
 * its own flag says.
 */
class StampVariantsSboFacingTest {

    @Test
    void everyModelOfTheBlockIsTurnedUnderTheKeyTheMesherAsksFor() {
        BlockType type = BlockType.FURNACE;
        SBOParseResult sbo = StampFixtures.shipped().get(type);
        assumeTrue(sbo != null, "furnace is a static SBO");
        BlockStamps stamps = new BlockStamps();
        assertTrue(SboStamps.bake(stamps, type, sbo, StampFixtures.ONE_LAYER));
        int id = type.getId();
        List<String> states = new ArrayList<>(stamps.states(id));
        // Every state the SBO names, including one without a model of its own (the furnace's Unlit).
        for (var st : sbo.manifest().states()) {
            if (!states.contains(st.name())) states.add(st.name());
        }
        assumeTrue(!states.isEmpty(), "the furnace has SBO states");

        StampVariants.registerSboFacing(stamps, type);

        for (Facing facing : Facing.values()) {
            // The default model: a block with no state of its own carries the facing alone.
            String plainKey = BlockRenderState.meshVariantKey(BlockMeta.withFacing(null, facing));
            int own = stamps.find(id, null), plain = stamps.find(id, plainKey);
            assertTrue(plain != BlockStamps.NONE, "default model at " + facing);
            assertTrue(stamps.same(stamps.turned(own, facing.quarterTurns()), plain), "default model at " + facing);
            // Each SBO state: its own payload names the variant, the meta turns it.
            for (String state : states) {
                String raw = BlockMeta.withFacing("furnace:state=" + state + ";in=B:0:0", facing);
                String key = BlockRenderState.meshVariantKey(raw);
                int turned = key == null ? stamps.get(id, state) : stamps.find(id, key);
                String where = state + " at " + facing + " (key " + key + ")";
                assertTrue(turned != BlockStamps.NONE || facing.quarterTurns() == 0, where);
                int authored = stamps.get(id, state);
                if (turned == BlockStamps.NONE) turned = authored; // the authored front of a state without a model
                assertTrue(stamps.same(stamps.turned(authored, facing.quarterTurns()), turned), where);
                if (facing.quarterTurns() != 0) {
                    assertNotEquals(stamps.get(id, state), turned, "a turned facing is its own model");
                }
            }
        }
        assertEquals(Facing.EAST.quarterTurns(), com.stonebreak.blocks.BlockFacing.quarterTurnsOfKey(BlockType.CHEST,
                BlockRenderState.facingKey(states.get(0), Facing.EAST)), "the shape binder reads the turns back");
    }
}
