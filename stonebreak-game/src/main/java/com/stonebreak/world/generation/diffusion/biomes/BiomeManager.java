package com.stonebreak.world.generation.diffusion.biomes;

import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.TerrainModelAbi;
import com.stonebreak.abi.TerrainModelAbi.sbg_tile_column;
import com.stonebreak.abi.TerrainModelAbi.sbg_tile_rule;
import com.stonebreak.world.generation.biomes.BiomeType;
import com.stonebreak.world.generation.diffusion.TGMPipeException;
import com.stonebreak.world.generation.diffusion.TerrainTileSource;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

/**
 * The biome of a column of a DaedalusTGM-Exp world, for the terrain mapper: what the model decided, in the game's words, with beaches beside the
 * open sea and the Shade in its regions. The rules are libstonebreak's ({@code sbg_tile_column_get}).
 */
public class BiomeManager {

    private static final BiomeType[] BIOMES = BiomeType.values();

    private final TerrainTileSource tileSource;
    /** {@code sbg_tile_rule} */
    private final MemorySegment rule = sbg_tile_rule.allocate(Arena.ofAuto());

    public BiomeManager(TerrainTileSource tileSource) {
        this(tileSource, BeachRule.LEGACY);
    }

    /** Biomes with the world's own beach rule ({@link BeachRule#of}). */
    public BiomeManager(TerrainTileSource tileSource, BeachRule beach) {
        this(tileSource, beach, ShadeOverlay.NONE);
    }

    /** {@link #BiomeManager(TerrainTileSource, BeachRule)} with the world's Shade overlay ({@link ShadeOverlay}). */
    public BiomeManager(TerrainTileSource tileSource, BeachRule beach, ShadeOverlay shade) {
        this.tileSource = tileSource;
        sbg_tile_rule.set_beach_reach(rule, beach.reach());
        sbg_tile_rule.set_beach_band(rule, beach.bandBlocks());
        sbg_tile_rule.set_across(rule, beach.crossTile() ? 1 : 0);
        shade.write(rule);
    }

    /** The open sea, over tiles read in SAMPLE units of {@code lod} blocks (the mapper's overview). */
    public static ShadeOverlay.SeaProbe seaProbe(TerrainTileSource sampleTiles, int lod) {
        return (x, z) -> sampleTiles.lend(from -> TGMPipeException.check(TerrainModelAbi.sbg_tile_is_sea(from, lod, x, z))) != 0;
    }

    public BiomeType getBiome(int x, int z) {
        return tileSource.lend(from -> {
            try (Scratch s = Scratch.open()) {
                MemorySegment column = s.bytes(sbg_tile_column.BYTES);
                TGMPipeException.check(TerrainModelAbi.sbg_tile_column_get(from, rule, x, z, column));
                return BIOMES[sbg_tile_column.get_biome(column)];
            }
        });
    }
}
