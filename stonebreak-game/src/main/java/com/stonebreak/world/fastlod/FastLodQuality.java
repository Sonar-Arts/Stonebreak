package com.stonebreak.world.fastlod;

/**
 * Player-facing LOD fidelity preset. Picks how far each detail level reaches,
 * independently of the LOD distance slider (which only sets how far the ring
 * goes): level {@code Lk} (cells of {@code 2^k} blocks) is allowed once a node
 * is at least {@code 2^k × blocksPerCell} blocks away, so a cell never spans
 * more than a fixed angle on screen (measured
 * at 1080p with a 70° vertical FOV).
 */
public enum FastLodQuality {
    LOW("Low", 48, 0),
    MEDIUM("Medium", 64, 1),
    HIGH("High", 96, 2),
    ULTRA("Ultra", 128, 3);

    public static final FastLodQuality DEFAULT = MEDIUM;

    private final String label;
    private final int blocksPerCell;
    private final int treeLevel;

    FastLodQuality(String label, int blocksPerCell, int treeLevel) {
        this.label = label;
        this.blocksPerCell = blocksPerCell;
        this.treeLevel = treeLevel;
    }

    public String label() {
        return label;
    }

    /** Distance (blocks) per block of cell size: level k starts at {@code 2^k × blocksPerCell}. */
    public int blocksPerCell() {
        return BLOCKS_PER_CELL_OVERRIDE > 0 ? BLOCKS_PER_CELL_OVERRIDE : blocksPerCell;
    }

    /** Dev (measurements only): {@code -Dstonebreak.lod.blocksPerCell=<n>} replaces every preset's density. */
    private static final int BLOCKS_PER_CELL_OVERRIDE = Integer.getInteger("stonebreak.lod.blocksPerCell", 0);

    /**
     * The coarsest level (cells of 2^level blocks) sampled with caves: ravines, sinkholes and cave mouths. The carve mask
     * is nearly all of a sample's cost, so below ULTRA cells of 8 blocks and more, 384 to 768 blocks out, read the raw
     * terrain height instead.
     */
    public int carveLevel() {
        return this == ULTRA ? 4 : 2;
    }

    /**
     * The coarsest level drawn with trees: about 256 blocks (MEDIUM), 768 (HIGH), 2048 (ULTRA, the whole ring). Every tree
     * the generator plants stands there, so forests keep their density.
     */
    public int treeLevel() {
        return treeLevel;
    }

    /** Parses a persisted name; unknown or null values give {@link #DEFAULT}. */
    public static FastLodQuality parse(String name) {
        if (name != null) {
            for (FastLodQuality q : values()) {
                if (q.name().equalsIgnoreCase(name)) {
                    return q;
                }
            }
        }
        return DEFAULT;
    }
}
