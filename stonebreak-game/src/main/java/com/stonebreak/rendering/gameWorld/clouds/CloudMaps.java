package com.stonebreak.rendering.gameWorld.clouds;

import com.openmason.engine.rendering.volume.NoiseVolumes;
import com.openmason.engine.rendering.volume.StreamedMap;
import com.openmason.engine.rendering.volume.StreamedMap.Format;
import com.stonebreak.world.weather.ClientWeather;
import com.stonebreak.world.weather.NativeWeather;
import com.stonebreak.world.weather.TerrainRelief;

/**
 * What the clouds are computed from, on the GPU: the pattern of the clouds and the weather around the camera (both worked
 * out by {@link NativeWeather}), the ground's height, the key light by height, and the noise their bodies are carved
 * from. The engine keeps the textures ({@link StreamedMap}, {@link NoiseVolumes}); this class says what is in them. The
 * first three repeat with the {@link #PERIOD_BLOCKS} period.
 */
final class CloudMaps {

    private static final NativeWeather.Layout LAYOUT = NativeWeather.LAYOUT;
    private static final int CELLS = LAYOUT.mapCells();
    /** Blocks one wrap of the maps spans; offsets are reduced modulo this. */
    static final int PERIOD_BLOCKS = LAYOUT.periodBlocks();
    /** Heights the key light is resolved at, from the slab's bottom to its top. */
    static final int SUNLIGHT_TEXELS = 48;

    private static final int CURL_SIZE = 128;
    /** Terrain tiles a frame, so a burst of finished ones never stalls one frame. */
    private static final int TILES_PER_FRAME = 4;
    /**
     * Share of an epoch after which the field needed at its end is worked out. Late, so that the camera and the wind have
     * not moved far from it when it is used.
     */
    private static final double PREPARE_AT = 0.85;

    /**
     * The pattern: the sky turns from the field of one epoch into the next one's, so two are on the GPU, the even epoch's
     * in the first map and the odd one's in the second. When an epoch ends its field has no weight left, and its map
     * takes the field after the next.
     */
    private final StreamedMap[] pattern = {StreamedMap.window(CELLS, Format.RGBA8), StreamedMap.window(CELLS, Format.RGBA8)};
    private final long[] patternEpoch = new long[2];
    /** The weather around the camera, eight values a texel ({@code CloudLocal}): two textures of four. */
    private final StreamedMap weather =
            StreamedMap.still(LAYOUT.weatherSize(), LAYOUT.weatherSize(), true, Format.RGBA16F, Format.RGBA16F);
    private final float[] span = new float[2];
    /** Height; 0 where unknown, which leaves clouds alone. */
    private final StreamedMap terrain =
            StreamedMap.tiled(TerrainRelief.TILE_CELLS, TerrainRelief.PERIOD_TILES, Format.R16F);
    private final StreamedMap sunlight = StreamedMap.still(SUNLIGHT_TEXELS, 1, false, Format.RGB16F);
    private NoiseVolumes noise;
    private int noiseTexels;

    private NativeWeather shown;
    private int shownWeatherVersion;
    private TerrainRelief relief;

    /** Brings the maps up to date for a camera over world ({@code worldX}, {@code worldZ}). */
    void update(ClientWeather now, double worldX, double worldZ, CloudQuality quality) {
        updatePattern(now.clouds(), now.seconds(), worldX, worldZ);
        updateWeather(now);
        updateTerrain(now.relief(), worldX, worldZ);
        if (noise == null || quality.shapeTexels != noiseTexels) {
            if (noise != null) noise.close();
            noise = new NoiseVolumes(quality.shapeTexels, quality.detailTexels, CURL_SIZE);
            noiseTexels = quality.shapeTexels;
        }
        shown = now.clouds();
    }

    private void updatePattern(NativeWeather clouds, double seconds, double worldX, double worldZ) {
        long x = (long) Math.floor((worldX - LAYOUT.windX() * seconds) / LAYOUT.cell()) - CELLS / 2;
        long z = (long) Math.floor((worldZ - LAYOUT.windZ() * seconds) / LAYOUT.cell()) - CELLS / 2;
        double turns = seconds / LAYOUT.epochSeconds();
        long current = (long) Math.floor(turns);
        for (long epoch = current; epoch <= current + 1; epoch++) {
            int i = (int) (epoch & 1);
            long e = epoch;
            StreamedMap.Fill fill = strip ->
                    clouds.fillPattern(e, strip.x(), strip.z(), strip.width(), strip.height(), strip.ints(0));
            if (clouds == shown && patternEpoch[i] == epoch) {
                pattern[i].move(x, z, fill);
            } else {
                pattern[i].restart(x, z, fill);
                patternEpoch[i] = epoch;
            }
        }
        if (turns - current > PREPARE_AT) clouds.preparePattern(current + 2, x, z, CELLS);
    }

    private void updateWeather(ClientWeather now) {
        if (now.clouds() == shown && now.mapVersion() == shownWeatherVersion) return;
        weather.refill(all -> now.clouds().texels(all.floats(0), all.floats(1), span));
        shownWeatherVersion = now.mapVersion();
    }

    private void updateTerrain(TerrainRelief current, double worldX, double worldZ) {
        if (current != relief) {
            terrain.clearTiles();
            relief = current;
        }
        if (current == null) return;
        terrain.updateTiles(Math.floorDiv((long) Math.floor(worldX), TerrainRelief.TILE_BLOCKS),
                Math.floorDiv((long) Math.floor(worldZ), TerrainRelief.TILE_BLOCKS),
                TerrainRelief.RADIUS_TILES, TILES_PER_FRAME, (x, z) -> {
                    float[] heights = current.tile((int) x, (int) z);
                    return heights == null ? null : place -> place.floats(0).put(heights);
                });
    }

    /** The key light by height, {@link #SUNLIGHT_TEXELS} colours. */
    void sunlight(float[] table) {
        sunlight.refill(all -> all.floats(0).put(table));
    }

    /** The pattern field of the even epoch under way (0), or of the odd one (1). */
    int patternTexture(int parity) {
        return pattern[parity].texture(0);
    }

    /** The weather's first four values (0), or the other four (1). */
    int weatherTexture(int part) {
        return weather.texture(part);
    }

    /** Lowest base and highest top any low cloud on the map can have, blocks. */
    float[] lowCloudSpan() {
        return span;
    }

    int terrainTexture() {
        return terrain.texture(0);
    }

    int sunlightTexture() {
        return sunlight.texture(0);
    }

    NoiseVolumes noise() {
        return noise;
    }

    void cleanup() {
        for (StreamedMap map : pattern) map.close();
        weather.close();
        terrain.close();
        sunlight.close();
        if (noise != null) noise.close();
    }
}
