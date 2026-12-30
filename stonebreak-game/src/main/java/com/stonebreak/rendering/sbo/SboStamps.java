package com.stonebreak.rendering.sbo;

import com.openmason.engine.format.mesh.ParsedMeshData;
import com.openmason.engine.format.omo.OMOReader;
import com.openmason.engine.voxel.stamp.BlockStamps;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.format.sbo.SBOParseResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;

/**
 * The world stamps of the blocks' SBOs: the default model of each and the model of every state that has one, then the
 * shapes the game derives from them ({@link StampVariants}).
 */
public final class SboStamps {

    private static final Logger LOGGER = LoggerFactory.getLogger(SboStamps.class);

    private SboStamps() {
    }

    /** Bakes one mesh of a block, with the layers it has in {@code state} (null: the default model). */
    @FunctionalInterface
    public interface Baker {
        int bake(BlockStamps stamps, ParsedMeshData mesh, BlockType type, String state);
    }

    /** Every stamp of {@code sbos}, the derived ones too. Blocks whose SBO has no mesh are left out. */
    public static BlockStamps of(Map<BlockType, SBOParseResult> sbos, Baker baker) {
        BlockStamps stamps = new BlockStamps();
        sbos.forEach((type, sbo) -> bake(stamps, type, sbo, baker));
        StampVariants.registerAll(stamps, sbos.keySet());
        return stamps;
    }

    /** The stamps of one SBO's own models; false when it has no mesh. */
    public static boolean bake(BlockStamps stamps, BlockType type, SBOParseResult sbo, Baker baker) {
        if (sbo == null || sbo.meshData() == null || !sbo.meshData().hasGeometry()) {
            LOGGER.warn("SBO for {} has no mesh data", type.getName());
            return false;
        }
        stamps.put(type.getId(), null, baker.bake(stamps, sbo.meshData(), type, null));
        if (sbo.hasStates()) {
            for (Map.Entry<String, OMOReader.ReadResult> state : sbo.stateOmoData().entrySet()) {
                ParsedMeshData mesh = state.getValue() == null ? null : state.getValue().meshData();
                if (mesh == null || !mesh.hasGeometry()) continue;
                stamps.put(type.getId(), state.getKey(), baker.bake(stamps, mesh, type, state.getKey()));
            }
        }
        return true;
    }
}
