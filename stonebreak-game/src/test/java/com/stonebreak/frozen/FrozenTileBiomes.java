package com.stonebreak.frozen;

import com.stonebreak.world.generation.biomes.BiomeType;

import com.stonebreak.world.operations.WorldConfiguration;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit.
 *
 * Resolves the biome for a column from the diffusion bridge's own tile data
 * (plan.md Phase 4): each {@link FrozenTile} already carries a
 * classifier-decided vanilla-Minecraft biome id per column, so this class's
 * job is translation ({@link FrozenTileBiomeMapper}) rather than climate
 * classification — that already happened server-side. Superseded design:
 * this used to sample {@code NoiseRouter} and run a noise-tuple decision
 * tree ({@code BiomeSelector}); both are gone, along with the temperature/
 * moisture debug probes that had no tile-sourced equivalent to replace them
 * with (the tile carries a finished biome id, not raw climate).
 */
public class FrozenTileBiomes {
    private static final int CHUNK_SIZE = WorldConfiguration.CHUNK_SIZE;

    private final FrozenTileSource tileSource;
    private final FrozenBeachRule beach;
    private final FrozenShadeOverlay shade;

    public FrozenTileBiomes(FrozenTileSource tileSource) {
        this(tileSource, FrozenBeachRule.LEGACY);
    }

    /** Biomes with the world's own beach rule ({@link FrozenBeachRule#of}: height-curve v2 worlds size it in metres). */
    public FrozenTileBiomes(FrozenTileSource tileSource, FrozenBeachRule beach) {
        this(tileSource, beach, FrozenShadeOverlay.NONE);
    }

    /** {@link #FrozenTileBiomes(FrozenTileSource, FrozenBeachRule)} with the world's Shade overlay ({@link FrozenShadeOverlay}). */
    public FrozenTileBiomes(FrozenTileSource tileSource, FrozenBeachRule beach, FrozenShadeOverlay shade) {
        this.tileSource = tileSource;
        this.beach = beach;
        this.shade = shade != null ? shade : FrozenShadeOverlay.NONE;
    }

    /** The open sea at block (x, z) (a model ocean id; the Shade's sea clearance, {@link FrozenShadeOverlay}). */
    private boolean isSea(long x, long z) {
        int bx = Math.toIntExact(x), bz = Math.toIntExact(z);
        return FrozenTileBiomeMapper.isOceanId(tileSource.getTile(bx, bz).biomeIdAt(bx, bz));
    }

    /** {@link #isSea} over tiles read in SAMPLE units of {@code lod} blocks (coarse LOD, the mapper's overview). */
    public static FrozenShadeOverlay.SeaProbe seaProbe(FrozenTileSource sampleTiles, int lod) {
        return (x, z) -> {
            int sx = Math.toIntExact(Math.floorDiv(x, lod)), sz = Math.toIntExact(Math.floorDiv(z, lod));
            return FrozenTileBiomeMapper.isOceanId(sampleTiles.getTile(sx, sz).biomeIdAt(sx, sz));
        };
    }

    public BiomeType getBiome(int x, int z) {
        FrozenTile tile = tileSource.getTile(x, z);
        int h = tile.heightAt(x, z);
        short id = tile.biomeIdAt(x, z);
        return shade.apply(FrozenTileBiomeMapper.map(id, h, seaLevelNear(tile, x, z, h), beach.bandBlocks()), id, x, z,
                this::isSea);
    }

    /**
     * Fills a 16x16 biome grid for the given chunk, indexed [x*16+z]. Reuses
     * the chunk's precomputed heights (same values {@code FrozenTileHeights}
     * wrote into the world) rather than re-reading height off the tile, so
     * biome and terrain shape can never disagree about a column's height.
     */
    public void populateChunkBiomes(int chunkX, int chunkZ, int[] heights, BiomeType[] out) {
        int baseX = chunkX * CHUNK_SIZE;
        int baseZ = chunkZ * CHUNK_SIZE;
        FrozenTile tile = tileSource.getTile(baseX, baseZ);
        for (int x = 0; x < CHUNK_SIZE; x++) {
            for (int z = 0; z < CHUNK_SIZE; z++) {
                int idx = x * CHUNK_SIZE + z;
                int worldX = baseX + x;
                int worldZ = baseZ + z;
                short id = tile.biomeIdAt(worldX, worldZ);
                out[idx] = shade.apply(FrozenTileBiomeMapper.map(id, heights[idx],
                        seaLevelNear(tile, worldX, worldZ, heights[idx]), beach.bandBlocks()), id, worldX, worldZ,
                        this::isSea);
            }
        }
    }

    /**
     * The biome of one column of {@code tile} with ground height {@code height}, by the same rule as
     * {@link #populateChunkBiomes} (the coarse-LOD profiles read tiles in sample units through it).
     */
    public static BiomeType biomeAt(FrozenTile tile, int x, int z, int height) {
        return FrozenTileBiomeMapper.map(tile.biomeIdAt(x, z), height, nearbySeaLevel(tile, x, z, 1, null));
    }

    /**
     * {@link #biomeAt(FrozenTile, int, int, int)} with a world's beach height band (coarse LOD: one sample of reach,
     * since a sample is already several blocks, and no cross-tile reads).
     */
    public static BiomeType biomeAt(FrozenTile tile, int x, int z, int height, FrozenBeachRule rule) {
        return FrozenTileBiomeMapper.map(tile.biomeIdAt(x, z), height, nearbySeaLevel(tile, x, z, 1, null),
                rule.bandBlocks());
    }

    /**
     * The sea level next to a column for the beach test, or {@link FrozenTile#NO_WATER}: skipped (no neighbour
     * reads) for columns that cannot become beach anyway - not eligible, or outside [sea level, sea level + band) -
     * so the cross-tile reads of the v2 rule only happen along low coasts.
     */
    private short seaLevelNear(FrozenTile tile, int x, int z, int height) {
        int sea = WorldConfiguration.SEA_LEVEL;
        if (height >= sea + beach.bandBlocks() || !FrozenTileBiomeMapper.beachEligible(tile.biomeIdAt(x, z))) {
            return FrozenTile.NO_WATER;
        }
        return nearbySeaLevel(tile, x, z, beach.reach(), beach.crossTile() ? tileSource : null);
    }

    /**
     * Highest water level among the OCEAN columns within {@code reach} of {@code (worldX, worldZ)} (a disc:
     * dx^2 + dz^2 <= reach^2 + reach, i.e. the 3x3 block at reach 1), or {@link FrozenTile#NO_WATER} if none of
     * them is ocean. Lakes and rivers do not count: only the true ocean makes beaches (sand rings around every
     * sea-level pit and along lowland rivers did). A dry column's own water level is always {@code NO_WATER}, so
     * detecting "next to the sea" needs a neighbour's value.
     *
     * <p>A neighbour outside this tile is read from its own tile when {@code others} is given (v2 worlds), else
     * skipped: the legacy rule, whose miss left a one-column notch in the sand wherever a coast crossed a tile edge
     * (256 blocks apart by default).
     */
    private static short nearbySeaLevel(FrozenTile tile, int worldX, int worldZ, int reach, FrozenTileSource others) {
        short best = FrozenTile.NO_WATER;
        int r2 = reach * reach + reach;
        FrozenTile other = null;
        for (int dx = -reach; dx <= reach; dx++) {
            for (int dz = -reach; dz <= reach; dz++) {
                if (dx * dx + dz * dz > r2) {
                    continue;
                }
                int nx = worldX + dx;
                int nz = worldZ + dz;
                FrozenTile t = tile;
                if (nx < tile.worldI1() || nx >= tile.worldI2() || nz < tile.worldJ1() || nz >= tile.worldJ2()) {
                    if (others == null) {
                        continue;
                    }
                    if (other == null || nx < other.worldI1() || nx >= other.worldI2() || nz < other.worldJ1()
                            || nz >= other.worldJ2()) {
                        other = others.getTile(nx, nz);
                    }
                    t = other;
                }
                if (!FrozenTileBiomeMapper.isOceanId(t.biomeIdAt(nx, nz))) {
                    continue;
                }
                short level = t.waterLevelAt(nx, nz);
                if (level != FrozenTile.NO_WATER && level > best) {
                    best = level;
                }
            }
        }
        return best;
    }
}
