package com.stonebreak.blocks;

/**
 * How a block takes part in the chunk render passes, as libstonebreak resolved it from the block's SBO ({@code sbg_sbo}): the most see-through
 * ({@code TRANSLUCENT > CUTOUT > OPAQUE}) of what the file says and of its model's face materials, so one translucent face is enough. There is
 * no list of transparent blocks in code.
 *
 * @param renderLayer pass the block's chunk-mesh geometry is drawn in
 * @param transparent whether neighbouring faces stay visible through this block: the file says so, the layer is not opaque, or it is animated
 *                    (its model is drawn for itself, so the mesh round it keeps its faces)
 * @param animated    whether a state of the SBO has a clip
 */
public record BlockRenderTraits(RenderLayer renderLayer, boolean transparent, boolean animated) {

    /** A plain full cube: opaque, occluding, static. */
    public static final BlockRenderTraits OPAQUE_CUBE = new BlockRenderTraits(RenderLayer.OPAQUE, false, false);

    public BlockRenderTraits {
        renderLayer = renderLayer == null ? RenderLayer.OPAQUE : renderLayer;
    }

    /** True when the block is drawn in the alpha-blended (sorted) pass. */
    public boolean translucent() {
        return renderLayer == RenderLayer.TRANSLUCENT;
    }
}
