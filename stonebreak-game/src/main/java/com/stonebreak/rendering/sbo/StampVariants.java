package com.stonebreak.rendering.sbo;

import com.openmason.engine.model.Facing;
import com.openmason.engine.voxel.stamp.BlockStamps;
import com.stonebreak.blocks.BlockFacing;
import com.stonebreak.blocks.BlockMeta;
import com.stonebreak.blocks.BlockRenderState;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.SboFacing;
import com.stonebreak.blocks.registry.BlockRegistry;
import com.stonebreak.blocks.slabs.HalfStamps;
import com.stonebreak.blocks.stalagmite.Stalagmite;
import com.stonebreak.blocks.stalagmite.StalagmiteState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The stamps the game derives from the SBOs' own at startup (facings, stalagmite sizes / orientations / parts, shared slab
 * and wall cells), registered under the state strings the world stores. Shared by the renderer and the headless
 * model-coverage test (no GL here).
 */
public final class StampVariants {

    private static final Logger LOGGER = LoggerFactory.getLogger(StampVariants.class);

    private StampVariants() {
    }

    /** Registers every derived variant for {@code types} (the stamped SBO blocks). */
    public static void registerAll(BlockStamps stamps, Collection<BlockType> types) {
        registerFacings(stamps, types);
        registerStalagmiteVariants(stamps);
        HalfStamps.registerAll(stamps, types);
    }

    /**
     * Registers a turned stamp for each facing of every orientable block.
     *
     * <p>The key is the state string the block writes at placement, run through the same
     * {@code BlockRenderState.meshVariantKey} projection that is applied when the state is read back. Deriving both ends
     * from one rule is what stops a block from silently meshing unturned.
     */
    private static void registerFacings(BlockStamps stamps, Collection<BlockType> types) {
        for (BlockType type : types) {
            if (SboFacing.enabled(type)) {
                registerSboFacing(stamps, type);
                continue;
            }
            int base = BlockFacing.isOrientable(type) ? stamps.find(type.getId(), null) : BlockStamps.NONE;
            if (base == BlockStamps.NONE) {
                continue;
            }
            for (Facing facing : Facing.values()) {
                stamps.put(type.getId(), BlockRenderState.meshVariantKey(BlockFacing.stateStringFor(type, facing)),
                        stamps.turned(base, facing.quarterTurns()));
            }
        }
    }

    /**
     * The generic facing ({@code SboFacing}): the default model and every SBO state's model, each turned to the
     * three other facings, under {@code BlockRenderState.facingKey(variant, facing)} - the key the mesher's
     * {@code meshVariantKey} projects a cell's state + block meta to. The authored front (-Z) is the plain variant.
     */
    static void registerSboFacing(BlockStamps stamps, BlockType type) {
        int base = stamps.find(type.getId(), null);
        if (base == BlockStamps.NONE) {
            return;
        }
        Map<String, Integer> variants = new LinkedHashMap<>();
        variants.put(null, base);
        for (String state : stamps.states(type.getId())) {
            if (state.indexOf(BlockMeta.SEP) < 0) {
                variants.put(state, stamps.find(type.getId(), state));
            }
        }
        // Every state the SBO names turns too - one without a model of its own (the furnace's Unlit) draws the
        // default model, so its turned key must exist or a turned cell would fall back to the unturned model.
        for (String name : sboStateNames(type)) {
            variants.putIfAbsent(name, base);
        }
        variants.forEach((state, stamp) -> {
            for (Facing facing : Facing.values()) {
                if (facing.quarterTurns() != 0) {
                    stamps.put(type.getId(), BlockRenderState.facingKey(state, facing),
                            stamps.turned(stamp, facing.quarterTurns()));
                }
            }
        });
    }

    /** The state names an SBO declares (empty for none / no registry entry). */
    private static List<String> sboStateNames(BlockType type) {
        return BlockRegistry.getInstance().getById(type.getId())
                .map(e -> e.sboData() != null && e.sboData().manifest() != null
                        && e.sboData().manifest().states() != null
                        ? e.sboData().manifest().states().stream().map(s -> s.name()).toList()
                        : List.<String>of())
                .orElse(List.of());
    }

    /**
     * Stalagmite variants: each size's SBO model, mirrored for hanging and turned for every facing, under its
     * {@code StalagmiteState} string - so orientation needs no SBO states. Part cells (above an upright anchor, below a
     * hanging one) draw nothing: the anchor's model already reaches through them. Their empty stamp keeps them from
     * falling back to the default model and never hides a neighbour's face.
     */
    private static void registerStalagmiteVariants(BlockStamps stamps) {
        BlockType type = BlockType.LIMESTONE_STALAGMITE;
        if (type == null || stamps.find(type.getId(), null) == BlockStamps.NONE) {
            return;
        }
        int id = type.getId(), registered = 0;
        for (int size = 1; size <= Stalagmite.MAX_SIZE; size++) {
            int upright = stamps.get(id, new StalagmiteState(size, false, null).sboStateName());
            for (int stamp : new int[]{upright, stamps.flipped(upright)}) {
                for (Facing facing : Facing.values()) {
                    String key = BlockRenderState.meshVariantKey(
                            new StalagmiteState(size, stamp != upright, facing).toStateString());
                    stamps.put(id, key, stamps.turned(stamp, facing.quarterTurns()));
                    registered++;
                }
            }
        }
        int nothing = stamps.empty();
        stamps.put(id, Stalagmite.UPPER, nothing);
        stamps.put(id, Stalagmite.LOWER, nothing);
        LOGGER.debug("[Renderer] Registered {} stalagmite variants", registered);
    }
}
