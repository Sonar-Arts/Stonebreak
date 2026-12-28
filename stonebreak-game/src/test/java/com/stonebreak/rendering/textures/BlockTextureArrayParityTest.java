package com.stonebreak.rendering.textures;

import com.openmason.engine.format.mesh.ParsedFaceMapping;
import com.openmason.engine.voxel.tiles.BlockTiles;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.registry.BlockRegistry;
import com.stonebreak.format.sbo.SBOParseResult;
import com.stonebreak.rendering.sbo.SBOBlockBridge;
import com.stonebreak.rendering.sbo.SBOBlockRegistry;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Every shipped block has the layers, and every layer the pixels, that the Java builder gave them
 * ({@link FrozenBlockTextureArray}), sides, states and authored faces alike.
 */
class BlockTextureArrayParityTest {

    private static SBOBlockBridge bridge;
    private static FrozenBlockTextureArray before;
    private static BlockTextureArray now;

    @BeforeAll
    static void build() {
        assumeTrue(BlockTiles.isAvailable());
        SBOBlockRegistry registry = new SBOBlockRegistry();
        registry.scanAndLoad();
        BlockRegistry.getInstance().loadFrom(registry);
        bridge = new SBOBlockBridge();
        bridge.initialize(registry);
        before = new FrozenBlockTextureArray(bridge);
        now = new BlockTextureArray(bridge, false);
    }

    @Test
    void layersHoldTheSamePixels() {
        assertTrue(now.getLayerCount() > 200, "the shipped blocks loaded");
        assertEquals(before.getLayerCount(), now.getLayerCount());
        for (int layer = 0; layer < now.getLayerCount(); layer++) {
            int[] argb = before.layers.get(layer);
            byte[] rgba = new byte[argb.length * 4];
            for (int i = 0; i < argb.length; i++) {
                for (int c = 0; c < 4; c++) rgba[4 * i + c] = (byte) (argb[i] >> (c == 3 ? 24 : 16 - 8 * c));
            }
            assertArrayEquals(rgba, now.pixels(layer), "layer " + layer);
        }
    }

    @Test
    void facesHaveTheSameLayers() {
        int states = 0, authored = 0;
        for (BlockType block : BlockType.values()) {
            SBOParseResult sbo = bridge.getSBODefinition(block);
            List<String> names = new ArrayList<>();
            names.add(null);
            names.add("no such state");
            Set<Integer> faceIds = new TreeSet<>(Set.of(0, 1, 2, 3, 4, 5, 999_999));
            if (sbo != null) {
                names.addAll(sbo.stateOmoData().keySet());
                for (ParsedFaceMapping m : sbo.faceMappings()) faceIds.add(m.faceId());
                sbo.stateOmoData().values().forEach(model -> model.faceMappings().forEach(m -> faceIds.add(m.faceId())));
            }
            states += names.size() - 2;
            for (String state : names) {
                for (int side = -1; side <= 6; side++) {
                    String where = block.name() + " " + state + " side " + side;
                    assertEquals(before.getBlockFaceLayer(block, side), now.getBlockFaceLayer(block, side), where);
                    assertEquals(before.getBlockFaceLayer(block, state, side), now.getBlockFaceLayer(block, state, side), where);
                }
                for (int id : faceIds) {
                    int side = id % 6;
                    assertEquals(before.getBlockFaceLayerForAuthoredFace(block, state, id, side),
                        now.getBlockFaceLayerForAuthoredFace(block, state, id, side), block.name() + " " + state + " face " + id);
                    authored++;
                }
            }
        }
        assertTrue(states > 20 && authored > 1000, states + " states, " + authored + " authored faces");
        assertEquals(before.getBlockFaceLayer(null, 0), now.getBlockFaceLayer(null, 0));
        assertEquals(before.getErrorLayer(), now.getErrorLayer());
    }

    /** {@code Map.copyOf} would shuffle them, and with them the layers, anew in every run. */
    @Test
    void statesKeepTheOrderOfTheSbo() {
        int several = 0;
        for (BlockType block : BlockType.values()) {
            SBOParseResult sbo = bridge.getSBODefinition(block);
            if (sbo == null || !sbo.hasStates()) continue;
            List<String> authored = sbo.manifest().states().stream().filter(s -> s.model()).map(s -> s.name()).toList();
            assertEquals(authored, List.copyOf(sbo.stateOmoData().keySet()), block.name());
            if (authored.size() > 1) several++;
        }
        assertTrue(several > 5, several + " blocks with several states");
    }

    @Test
    void withoutBlocksEverythingIsTheErrorTile() {
        BlockTextureArray empty = new BlockTextureArray(null, false);
        assertEquals(2, empty.getLayerCount()); // and water
        assertEquals(empty.getErrorLayer(), empty.getBlockFaceLayer(BlockType.STONE, 0));
        assertEquals(1, empty.getBlockFaceLayer(BlockType.WATER, 0));
    }
}
