package com.stonebreak.rendering.sbo;

import com.openmason.engine.voxel.stamp.BlockStamps;
import com.openmason.engine.voxel.stamp.BlockStamps.FaceLayers;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.anim.AnimatedBlockRegistry;
import com.stonebreak.blocks.registry.BlockRegistry;
import com.stonebreak.format.sbo.SBOParseResult;
import com.stonebreak.format.sbo.SBOParser;

import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

/** The shipped blocks' stamps for tests, without the textures (no GL). */
public final class StampFixtures {

    /** Every face in layer 0: only the geometry counts. */
    public static final SboStamps.Baker ONE_LAYER = (stamps, mesh, type, state) -> stamps.bake(mesh, new FaceLayers(0, 0, 0, 0, 0, 0));
    /** Every side in the layer of its own number. */
    public static final SboStamps.Baker SIDE_LAYERS = (stamps, mesh, type, state) -> stamps.bake(mesh, new FaceLayers(0, 1, 2, 3, 4, 5));

    private StampFixtures() {
    }

    /** Loads the block registry from the shipped SBOs; the blocks that are part of the chunk mesh, as the renderer picks them. */
    public static Map<BlockType, SBOParseResult> shipped() {
        SBOBlockRegistry registry = new SBOBlockRegistry();
        registry.scanAndLoad();
        BlockRegistry.getInstance().loadFrom(registry);
        SBOBlockBridge bridge = new SBOBlockBridge();
        bridge.initialize(registry);
        Map<BlockType, SBOParseResult> stamped = new LinkedHashMap<>();
        for (BlockType type : BlockType.values()) {
            if (bridge.isSBOBlock(type) && !AnimatedBlockRegistry.isAnimatedType(type)) {
                stamped.put(type, bridge.getSBODefinition(type));
            }
        }
        return stamped;
    }

    /** The stamps of one block's own models. */
    public static BlockStamps bake(BlockType type, String sbo) throws Exception {
        BlockStamps stamps = new BlockStamps();
        SBOParseResult parsed = new SBOParser().parse(Path.of("src/main/resources/sbo/blocks/" + sbo));
        if (!SboStamps.bake(stamps, type, parsed, SIDE_LAYERS)) throw new IllegalStateException(sbo + " has no mesh");
        return stamps;
    }
}
