package com.stonebreak.world.fastlod;

import com.stonebreak.abi.GenerationAbi;
import com.stonebreak.abi.GenerationAbi.sbg_lod_quality;
import com.stonebreak.abi.Scratch;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Player-facing LOD fidelity preset. Picks how far each detail level reaches, independently of the LOD distance slider (which only sets how far the
 * ring goes): cells of {@code 2^k} blocks begin {@code 2^k x blocksPerCell} blocks away, so a cell never spans more than a fixed angle on screen.
 * What belongs to each is in libstonebreak ({@code sbg_lod_qualities}).
 */
public enum FastLodQuality {
    LOW, MEDIUM, HIGH, ULTRA;

    public static final FastLodQuality DEFAULT = values()[GenerationAbi.SBG_DEFAULT_LOD_QUALITY];

    private final String label;
    private final int blocksPerCell;

    FastLodQuality() {
        try (Scratch s = Scratch.open()) {
            MemorySegment all = s.bytes(ValueLayout.ADDRESS.byteSize());
            int count = GenerationAbi.sbg_lod_qualities(all);
            MemorySegment qualities = all.get(ValueLayout.ADDRESS, 0).reinterpret(count * sbg_lod_quality.BYTES);
            long mine = ordinal() * sbg_lod_quality.BYTES;
            label = com.openmason.engine.cenda.NativeApi.text(sbg_lod_quality.get_label(qualities, mine));
            blocksPerCell = sbg_lod_quality.get_blocks_per_cell(qualities, mine);
        }
    }

    public String label() {
        return label;
    }

    /** Distance (blocks) per block of cell size: level k starts at {@code 2^k x blocksPerCell}. */
    public int blocksPerCell() {
        return BLOCKS_PER_CELL_OVERRIDE > 0 ? BLOCKS_PER_CELL_OVERRIDE : blocksPerCell;
    }

    /** Dev (measurements only): {@code -Dstonebreak.lod.blocksPerCell=<n>} replaces every preset's density. */
    private static final int BLOCKS_PER_CELL_OVERRIDE = Integer.getInteger("stonebreak.lod.blocksPerCell", 0);

    /** Parses a persisted name; unknown or null values give {@link #DEFAULT}. */
    public static FastLodQuality parse(String name) {
        try (Scratch s = Scratch.open()) {
            return values()[GenerationAbi.sbg_lod_quality_parse(s.of(name))];
        }
    }
}
