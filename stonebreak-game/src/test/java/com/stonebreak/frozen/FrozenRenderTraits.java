package com.stonebreak.frozen;

import com.stonebreak.blocks.*;

import com.openmason.engine.format.mesh.ParsedMaterialData;
import com.stonebreak.blocks.registry.BlockRegistry;

import java.util.List;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#479): what the parity tests hold the C++ to. Never edit.
 */
public record FrozenRenderTraits(
        RenderLayer renderLayer,
        boolean transparent,
        boolean animated
) {

    /** A plain full cube: opaque, occluding, static. */
    public static final FrozenRenderTraits OPAQUE_CUBE =
            new FrozenRenderTraits(RenderLayer.OPAQUE, false, false);

    public FrozenRenderTraits {
        renderLayer = renderLayer == null ? RenderLayer.OPAQUE : renderLayer;
    }

    /** True when the block is drawn in the alpha-blended (sorted) pass. */
    public boolean translucent() {
        return renderLayer == RenderLayer.TRANSLUCENT;
    }

    /** Resolve from a registered SBO block entry. */
    public static FrozenRenderTraits from(com.stonebreak.format.sbo.SBOParseResult sbo) {
        List<ParsedMaterialData> materials = sbo != null ? sbo.materials() : null;
        boolean animated = sbo != null && sbo.hasAnimations();
        FrozenRendering rendering = sbo != null
                ? FrozenRendering.of(sbo) : null;
        return resolve(rendering, materials, animated);
    }

    /**
     * Resolve from the raw SBO pieces: the manifest's {@code rendering} (#383: core format data,
     * read from {@code gameProperties} in older files) and the model's face materials. Either may
     * be null (legacy assets), in which case the block is an opaque cube.
     */
    public static FrozenRenderTraits resolve(FrozenRendering properties,
                                            List<ParsedMaterialData> materials,
                                            boolean animated) {
        RenderLayer layer = properties != null
                ? parseRenderLayer(properties.renderLayer())
                : RenderLayer.OPAQUE;
        if (materials != null) {
            for (ParsedMaterialData material : materials) {
                layer = mostPermissive(layer, parseRenderLayer(material.renderLayer()));
            }
        }
        boolean transparent = (properties != null && properties.transparent())
                || layer != RenderLayer.OPAQUE
                || animated;
        return new FrozenRenderTraits(layer, transparent, animated);
    }

    /** Parse an SBO/OMO render-layer string; unknown or missing values are OPAQUE. */
    public static RenderLayer parseRenderLayer(String raw) {
        if (raw == null) return RenderLayer.OPAQUE;
        return switch (raw.trim().toUpperCase()) {
            case "TRANSLUCENT" -> RenderLayer.TRANSLUCENT;
            case "CUTOUT" -> RenderLayer.CUTOUT;
            default -> RenderLayer.OPAQUE;
        };
    }

    private static RenderLayer mostPermissive(RenderLayer a,
                                                              RenderLayer b) {
        // Enum order is OPAQUE < CUTOUT < TRANSLUCENT.
        return a.ordinal() >= b.ordinal() ? a : b;
    }
}
