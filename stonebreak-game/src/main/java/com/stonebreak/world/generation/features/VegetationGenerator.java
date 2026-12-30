package com.stonebreak.world.generation.features;

import com.stonebreak.blocks.BlockType;

/**
 * Tree vocabulary of the native generator's column sampler. Trees and flowers are placed by the
 * native generator's population ({@code stonebreak-game/native}, #446); the Java vegetation generator is
 * gone (#447). Kind ordinals match the native {@code sbw_tree} enum.
 */
public final class VegetationGenerator {

    private VegetationGenerator() {
    }

    /** Tree variety identifier, carries the leaf block its saplings drop from. */
    public enum TreeKind {
        OAK(BlockType.LEAVES),
        ELM(BlockType.ELM_LEAVES),
        PINE(BlockType.PINE_LEAVES),
        CYPRESS(BlockType.CYPRESS_LEAVES),
        /** The Shade's tree. */
        DRY_OAK(BlockType.DRY_OAK_LEAVES);

        private final BlockType leaves;
        TreeKind(BlockType leaves) { this.leaves = leaves; }
        public BlockType leavesBlock() { return leaves; }
    }

    /** A tree the generator plants at a column. */
    public record TreeSample(TreeKind kind, int trunkHeight) {}
}
