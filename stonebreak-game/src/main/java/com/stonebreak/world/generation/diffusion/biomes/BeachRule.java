package com.stonebreak.world.generation.diffusion.biomes;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.TerrainModelAbi;
import com.stonebreak.abi.TerrainModelAbi.sbg_tile_rule;
import com.stonebreak.world.generation.HeightCurveVersion;
import com.stonebreak.world.generation.NativeCubeGenerator.TerrainScalePreset;

import java.lang.foreign.MemorySegment;

/**
 * How far a beach reaches from the ocean and how high it climbs, per world: {@code sbg_beach} of libstonebreak decides.
 *
 * @param reach      columns from an ocean column that can be beach
 * @param bandBlocks a column is beach only below sea level + this many blocks
 * @param crossTile  read ocean neighbours from the neighbouring tile across tile edges
 */
public record BeachRule(int reach, int bandBlocks, boolean crossTile) {

    /** The rule of every world with the first height curve, and of the terrain mapper. */
    public static final BeachRule LEGACY = of(null, HeightCurveVersion.V1);

    /** The beach rule of a DaedalusTGM-Exp world at {@code scale} created with {@code curve} (null = current). */
    public static BeachRule of(TerrainScalePreset scale, HeightCurveVersion curve) {
        try (Scratch s = Scratch.open()) {
            MemorySegment rule = s.bytes(sbg_tile_rule.BYTES);
            GameLibrary.check(TerrainModelAbi.sbg_beach(scale == null ? -1 : scale.ordinal(), curve == null ? -1 : curve.number(), rule));
            return new BeachRule(sbg_tile_rule.get_beach_reach(rule), sbg_tile_rule.get_beach_band(rule), sbg_tile_rule.get_across(rule) != 0);
        }
    }
}
