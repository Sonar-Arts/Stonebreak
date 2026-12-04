package com.stonebreak.rendering.sbo;

import com.openmason.engine.voxel.IBlockType;
import com.openmason.engine.voxel.ILayerIndexProvider;
import com.openmason.engine.voxel.ITextureCoordProvider;
import com.openmason.engine.voxel.stamp.StampMeshProcessor.BlockStamp;
import com.openmason.engine.voxel.stamp.StampRotator;
import com.openmason.engine.voxel.stamp.render.StampCache;
import com.openmason.engine.voxel.stamp.render.StampRendererAPI;
import com.stonebreak.blocks.BlockMeta;
import com.stonebreak.blocks.BlockRenderState;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.anim.AnimatedBlockRegistry;
import com.stonebreak.blocks.registry.BlockRegistry;
import com.openmason.engine.model.Facing;
import com.stonebreak.format.sbo.SBOParseResult;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * The generic facing on a STATIC block: every model of the block (its default and each SBO state) is registered
 * turned to the three non-authored facings, under exactly the key the mesher projects a cell's state + block meta
 * to ({@code BlockRenderState.meshVariantKey}). Exercised on the furnace (a static block with SBO states), whatever
 * its own flag says.
 */
class StampVariantsSboFacingTest {

    private static final class Textures implements ITextureCoordProvider, ILayerIndexProvider {
        @Override
        public float[] getBlockFaceUVs(IBlockType blockType, int face) {
            return new float[]{0f, 0f, 1f, 1f};
        }

        @Override
        public int getBlockFaceLayer(IBlockType blockType, int face) {
            return 0;
        }
    }

    @Test
    void everyModelOfTheBlockIsTurnedUnderTheKeyTheMesherAsksFor() {
        SBOBlockRegistry registry = new SBOBlockRegistry();
        assumeTrue(registry.scanAndLoad() > 0, "no SBO blocks on the classpath");
        BlockRegistry.getInstance().loadFrom(registry);
        SBOBlockBridge bridge = new SBOBlockBridge();
        bridge.initialize(registry);
        BlockType type = BlockType.FURNACE;
        assumeTrue(bridge.isSBOBlock(type) && !AnimatedBlockRegistry.isAnimatedType(type), "furnace is a static SBO");

        Map<BlockType, SBOParseResult> stamped = new LinkedHashMap<>();
        stamped.put(type, bridge.getSBODefinition(type));
        StampRendererAPI api = new StampRendererAPI();
        Textures textures = new Textures();
        assertTrue(api.initialize(SboBlockModels.of(stamped), textures, textures) > 0);
        StampCache cache = api.getStampCache();
        List<String> states = new ArrayList<>();
        for (String key : cache.variants(type).keySet()) {
            if (key != null) states.add(key);
        }
        // Every state the SBO names, including one without a model of its own (the furnace's Unlit).
        for (var st : stamped.get(type).manifest().states()) {
            if (!states.contains(st.name())) states.add(st.name());
        }
        assumeTrue(!states.isEmpty(), "the furnace has SBO states");

        StampVariants.registerSboFacing(cache, type);

        for (Facing facing : Facing.values()) {
            // The default model: a block with no state of its own carries the facing alone.
            String plainKey = BlockRenderState.meshVariantKey(BlockMeta.withFacing(null, facing));
            BlockStamp plain = plainKey == null ? cache.get(type) : cache.get(type, plainKey);
            assertNotNull(plain, "default model at " + facing);
            assertTurnedLike(StampRotator.rotateY(cache.get(type), facing.quarterTurns()), plain);
            // Each SBO state: its own payload names the variant, the meta turns it.
            for (String state : states) {
                String raw = BlockMeta.withFacing("furnace:state=" + state + ";in=B:0:0", facing);
                String key = BlockRenderState.meshVariantKey(raw);
                BlockStamp turned = key == null ? cache.get(type, state) : cache.get(type, key);
                assertNotNull(turned, state + " at " + facing + " (key " + key + ")");
                BlockStamp authored = cache.get(type, state) != null ? cache.get(type, state) : cache.get(type);
                assertTurnedLike(StampRotator.rotateY(authored, facing.quarterTurns()), turned);
                if (facing.quarterTurns() != 0) {
                    assertNotSame(cache.get(type, state), turned, "a turned facing is its own model");
                }
            }
        }
        assertEquals(Facing.EAST.quarterTurns(), com.stonebreak.blocks.BlockFacing.quarterTurnsOfKey(BlockType.CHEST,
                BlockRenderState.facingKey(states.get(0), Facing.EAST)), "the shape binder reads the turns back");
    }

    private static void assertTurnedLike(BlockStamp expected, BlockStamp actual) {
        for (int face = 0; face < expected.faces().length; face++) {
            if (expected.faces()[face] == null) continue;
            assertArrayEquals(expected.faces()[face].positions(), actual.faces()[face].positions(), 1e-6f,
                    "face " + face + " geometry");
        }
    }
}
