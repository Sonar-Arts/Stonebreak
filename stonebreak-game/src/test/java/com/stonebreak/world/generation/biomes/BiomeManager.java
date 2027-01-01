package com.stonebreak.world.generation.biomes;

import com.stonebreak.world.generation.StandardTerrain;
import com.stonebreak.world.generation.heightmap.DistilledShape;
import com.stonebreak.world.generation.heightmap.HeightMapGenerator;
import com.stonebreak.world.generation.noise.MultiNoiseSample;
import com.stonebreak.world.generation.noise.NoiseRouter;

// TODO(native-port): Drop BiomeVisualizer's BiomeManager parameter, move ShadeBiomeTest onto native samples, then
//   delete.
/**
 * Coordinates biome queries: samples the noise router at the shaped terrain height
 * (so altitude chill applies) and delegates selection to {@link BiomeSelector}.
 *
 * <p>Terrain shape is decided upstream by {@link HeightMapGenerator}; this class only
 * decides which biome "skins" that shape.
 *
 * @deprecated Java Standard biome sampler (mirror of the native biome pick); only tests build it. ui terrainMapper
 * impl.BiomeVisualizer still takes one in its constructor (StandardPreview passes null). Part of the Java mirror of the
 * native Standard generator (shapes 1-2; the Java height path is deprecated since 2026-12-01, Cenda required since
 * 2026-12-03).
 */
@Deprecated
public class BiomeManager {

    private final NoiseRouter noise;
    private final HeightMapGenerator heightMap;
    private final BiomeSelector selector;
    /** The Shade ({@link #withShade}): world seed, or none. */
    private boolean shade;
    private long shadeSeed;
    /** World blocks per coordinate unit this manager is asked in (the terrain mapper asks in shape space). */
    private double blocksPerUnit = 1.0;

    public BiomeManager(NoiseRouter noise, HeightMapGenerator heightMap) {
        this.noise = noise;
        this.heightMap = heightMap;
        this.selector = new BiomeSelector(noise.isV2());
    }

    /**
     * The Shade of a world with seed {@code seed}, as the native generator places it in a world created with it
     * ({@link BiomeSelector#shadeOver}); {@code shapeScale} = shape units per world block of the coordinates this
     * manager is asked in (1 = world blocks).
     */
    public BiomeManager withShade(long seed, double shapeScale) {
        this.shade = true;
        this.shadeSeed = seed;
        this.blocksPerUnit = 1.0 / shapeScale;
        return this;
    }

    public BiomeType getBiome(int x, int z) {
        DistilledShape.Column c = new DistilledShape.Column();
        heightMap.column(x, z, c);
        MultiNoiseSample s = NoiseRouter.sampleOf(c, noise.temperature(x, z, c.shapedHeight), noise.moisture(x, z));
        BiomeType biome = selector.select(s, isSubmerged(c.height) && !c.lake);
        if (!shade) {
            return biome;
        }
        return BiomeSelector.shadeOver(biome, s, shadeSeed, (long) Math.floor(x * blocksPerUnit),
                (long) Math.floor(z * blocksPerUnit));
    }

    /**
     * Selection from an already-assembled sample (batched paths).
     *
     * @param height the column's final surface height (with detail), Standard frame
     */
    public BiomeType selectBiome(MultiNoiseSample sample, int height) {
        return selector.select(sample, isSubmerged(height));
    }

    /** The water rule {@link HeightMapGenerator#waterLevel} applies: a surface under sea level is sea. */
    private static boolean isSubmerged(int height) {
        return height < StandardTerrain.SEA_LEVEL;
    }
}
