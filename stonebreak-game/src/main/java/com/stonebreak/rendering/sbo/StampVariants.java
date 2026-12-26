package com.stonebreak.rendering.sbo;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The stamp variants the game derives from the SBO stamps at startup (stair facings, stalagmite sizes /
 * orientations / parts, shared slab and wall cells), registered under the state strings the world stores. Shared by the renderer and the
 * headless model-coverage test (no GL here).
 */
public final class StampVariants {

    private static final Logger LOGGER = LoggerFactory.getLogger(StampVariants.class);

    private StampVariants() {
    }

    /** Registers every derived variant for {@code types} (the stamped SBO blocks). */
    public static void registerAll(com.openmason.engine.voxel.stamp.render.StampCache cache,
                                   java.util.Collection<com.stonebreak.blocks.BlockType> types) {
        registerFacingRotations(cache, types);
        registerStalagmiteVariants(cache);
        com.stonebreak.blocks.slabs.HalfStamps.registerAll(cache, types);
    }

    /**
     * Registers a pre-rotated stamp for each facing of every orientable block — stairs and the
     * spiked wall. Rotating once at startup (four cheap array copies per type) keeps the
     * per-cube mesh path exactly as it was — look the stamp up by state name and copy it.
     *
     * <p>The key is the state string the block writes at placement, run through the same
     * {@code BlockRenderState.meshVariantKey} projection the mesher applies when it reads the
     * state back. Deriving both ends from one rule is what stops a block from silently meshing
     * un-rotated.
     */
    static void registerFacingRotations(
            com.openmason.engine.voxel.stamp.render.StampCache cache,
            java.util.Collection<com.stonebreak.blocks.BlockType> types) {
        for (com.stonebreak.blocks.BlockType type : types) {
            if (com.stonebreak.blocks.SboFacing.enabled(type)) {
                registerSboFacing(cache, type);
                continue;
            }
            com.openmason.engine.voxel.stamp.StampMeshProcessor.BlockStamp base =
                    com.stonebreak.blocks.BlockFacing.isOrientable(type) ? cache.get(type) : null;
            if (base == null) {
                continue;
            }
            for (com.openmason.engine.model.Facing facing
                    : com.openmason.engine.model.Facing.values()) {
                String key = com.stonebreak.blocks.BlockRenderState.meshVariantKey(
                        com.stonebreak.blocks.BlockFacing.stateStringFor(type, facing));
                cache.put(type, key,
                        com.openmason.engine.voxel.stamp.StampRotator.rotateY(base, facing.quarterTurns()));
            }
            LOGGER.debug("[Renderer] Registered {} orientations for {}",
                    com.openmason.engine.model.Facing.values().length, type.name());
        }
    }

    /**
     * The generic facing ({@code SboFacing}): the default model and every SBO state's model, each turned to the
     * three other facings, under {@code BlockRenderState.facingKey(variant, facing)} - the key the mesher's
     * {@code meshVariantKey} projects a cell's state + block meta to. The authored front (-Z) is the plain variant.
     */
    static void registerSboFacing(com.openmason.engine.voxel.stamp.render.StampCache cache,
                                  com.stonebreak.blocks.BlockType type) {
        com.openmason.engine.voxel.stamp.StampMeshProcessor.BlockStamp base = cache.get(type);
        if (base == null) {
            return;
        }
        java.util.Map<String, com.openmason.engine.voxel.stamp.StampMeshProcessor.BlockStamp> variants =
                new java.util.LinkedHashMap<>();
        variants.put(null, base);
        java.util.Map<String, com.openmason.engine.voxel.stamp.StampMeshProcessor.BlockStamp> states =
                cache.variants(type);
        if (states != null) {
            for (java.util.Map.Entry<String, com.openmason.engine.voxel.stamp.StampMeshProcessor.BlockStamp> e
                    : java.util.List.copyOf(states.entrySet())) {
                if (e.getKey() != null && e.getKey().indexOf(com.stonebreak.blocks.BlockMeta.SEP) < 0) {
                    variants.put(e.getKey(), e.getValue());
                }
            }
        }
        // Every state the SBO names turns too - one without a model of its own (the furnace's Unlit) draws the
        // default model, so its turned key must exist or a turned cell would fall back to the unturned model.
        for (String name : sboStateNames(type)) {
            variants.putIfAbsent(name, base);
        }
        int registered = 0;
        for (java.util.Map.Entry<String, com.openmason.engine.voxel.stamp.StampMeshProcessor.BlockStamp> v
                : variants.entrySet()) {
            for (com.openmason.engine.model.Facing facing
                    : com.openmason.engine.model.Facing.values()) {
                int turns = facing.quarterTurns();
                if (turns == 0) continue;
                cache.put(type, com.stonebreak.blocks.BlockRenderState.facingKey(v.getKey(), facing),
                        com.openmason.engine.voxel.stamp.StampRotator.rotateY(v.getValue(), turns));
                registered++;
            }
        }
        LOGGER.debug("[Renderer] Registered {} facing variants for {}", registered, type.name());
    }

    /** The state names an SBO declares (empty for none / no registry entry). */
    private static java.util.List<String> sboStateNames(com.stonebreak.blocks.BlockType type) {
        return com.stonebreak.blocks.registry.BlockRegistry.getInstance().getById(type.getId())
                .map(e -> e.sboData() != null && e.sboData().manifest() != null
                        && e.sboData().manifest().states() != null
                        ? e.sboData().manifest().states().stream().map(s -> s.name()).toList()
                        : java.util.List.<String>of())
                .orElse(java.util.List.of());
    }

    /**
     * Stalagmite variants, registered the way stairs register their facings: each size's SBO
     * model, mirrored for hanging and turned for every stair facing, under its
     * {@code StalagmiteState} string — so orientation needs no SBO states. Part cells (above an
     * upright anchor, below a hanging one) draw nothing: the anchor's model already reaches
     * through them. Their empty stamp keeps the cache from falling back to the default model
     * there and, having no flush geometry, never hides a neighbour's face.
     */
    static void registerStalagmiteVariants(
            com.openmason.engine.voxel.stamp.render.StampCache cache) {
        com.stonebreak.blocks.BlockType type = com.stonebreak.blocks.BlockType.LIMESTONE_STALAGMITE;
        if (type == null || !cache.has(type)) {
            return;
        }
        int registered = 0;
        for (int size = 1; size <= com.stonebreak.blocks.stalagmite.Stalagmite.MAX_SIZE; size++) {
            String sboState = new com.stonebreak.blocks.stalagmite.StalagmiteState(size, false, null).sboStateName();
            com.openmason.engine.voxel.stamp.StampMeshProcessor.BlockStamp upright = cache.get(type, sboState);
            if (upright == null) {
                continue;
            }
            com.openmason.engine.voxel.stamp.StampMeshProcessor.BlockStamp hanging =
                    com.openmason.engine.voxel.stamp.StampRotator.flipY(upright);
            for (boolean hang : new boolean[]{false, true}) {
                for (com.openmason.engine.model.Facing facing
                        : com.openmason.engine.model.Facing.values()) {
                    String key = com.stonebreak.blocks.BlockRenderState.meshVariantKey(
                            new com.stonebreak.blocks.stalagmite.StalagmiteState(size, hang, facing).toStateString());
                    cache.put(type, key, com.openmason.engine.voxel.stamp.StampRotator
                            .rotateY(hang ? hanging : upright, facing.quarterTurns()));
                    registered++;
                }
            }
        }

        int faceCount = com.openmason.engine.voxel.stamp.render.StampFaceConventions.FACE_COUNT;
        com.openmason.engine.voxel.stamp.StampMeshProcessor.FaceStamp[] faces =
                new com.openmason.engine.voxel.stamp.StampMeshProcessor.FaceStamp[faceCount];
        com.openmason.engine.voxel.stamp.StampMeshProcessor.FaceStamp empty =
                new com.openmason.engine.voxel.stamp.StampMeshProcessor.FaceStamp(
                        new float[0], new float[0], new float[0], new float[0], 0);
        java.util.Arrays.fill(faces, empty);
        com.openmason.engine.voxel.stamp.StampMeshProcessor.BlockStamp nothing =
                new com.openmason.engine.voxel.stamp.StampMeshProcessor.BlockStamp(
                        faces, faces.clone(), new boolean[faceCount]);
        cache.put(type, com.stonebreak.blocks.stalagmite.Stalagmite.UPPER, nothing);
        cache.put(type, com.stonebreak.blocks.stalagmite.Stalagmite.LOWER, nothing);
        LOGGER.debug("[Renderer] Registered {} stalagmite variants", registered);
    }

}
