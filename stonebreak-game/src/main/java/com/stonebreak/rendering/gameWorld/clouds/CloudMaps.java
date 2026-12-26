package com.stonebreak.rendering.gameWorld.clouds;

import com.openmason.engine.rendering.volume.NoiseVolumes;
import com.openmason.engine.rendering.volume.StreamedMap;
import com.openmason.engine.rendering.volume.StreamedMap.Format;
import com.stonebreak.world.weather.ClientWeather;
import com.stonebreak.world.weather.CloudCells;
import com.stonebreak.world.weather.CloudField;
import com.stonebreak.world.weather.TerrainRelief;
import com.stonebreak.world.weather.WeatherMap;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.stream.IntStream;

/**
 * What the clouds are computed from, on the GPU: the {@link CloudField}'s raw channels around the camera, the local
 * weather, the terrain's relief, the stratocumulus cells, the key light by height, and the noise their bodies are
 * carved from. The engine keeps the textures ({@link StreamedMap}, {@link NoiseVolumes}); this class says what is in
 * them. All repeat, the first three with the {@link #PERIOD_BLOCKS} period, and are filtered as the CPU side samples
 * them.
 */
final class CloudMaps {

    /** Cells of the cloud map a side. */
    private static final int CLOUD_CELLS = 1024;
    /** Cells from which a fill is spread over the cores. */
    private static final int PARALLEL_CELLS = CLOUD_CELLS * 32;
    /** Blocks one wrap of the map spans; offsets are reduced modulo this. */
    static final int PERIOD_BLOCKS = CLOUD_CELLS * CloudField.CELL;

    /**
     * Texels per side of the shape volume, and the blocks one tile of it spans: 1.5 blocks per texel, billows 24
     * blocks (R) and turrets 48 (G). Kept at 64³ RG8 (512 KiB): a 128³ RG8 volume over 192 blocks (4 MiB) left
     * the GPU's L2 and cost ~1 ms more per frame in a storm view (measured 2026-11-21), for less tiling only.
     */
    private static final int SHAPE_SIZE = 64;
    static final float SHAPE_TILE_BLOCKS = 96f;
    private static final int DETAIL_SIZE = 32;
    static final float DETAIL_TILE_BLOCKS = 48f;
    private static final int CURL_SIZE = 128;
    static final float CURL_TILE_BLOCKS = 384f;   // divides the map period (12288): cloud-space lookups wrap with it

    /** Terrain tiles a frame, so a burst of finished ones never stalls one frame. */
    private static final int TILES_PER_FRAME = 4;

    /** {@link CloudField#raw} and {@link CloudField#rawLife}. */
    private final StreamedMap clouds = StreamedMap.window(CLOUD_CELLS, Format.RGBA8, Format.RGBA8);
    /** Coverage, wetness and inversion bias, and instability. */
    private final StreamedMap weather = StreamedMap.still(WeatherMap.SIZE, WeatherMap.SIZE, true, Format.RGBA16F);
    /** Height; and pile-up, steering shift x, z, steer. Zero = flat ground, which leaves clouds alone. */
    private final StreamedMap terrain = StreamedMap.tiled(TerrainRelief.TILE_CELLS, TerrainRelief.PERIOD_TILES,
            Format.R16F, Format.RGBA16F);
    private final StreamedMap cells = StreamedMap.still(CloudCells.SIZE, CloudCells.SIZE, true, Format.R8);
    private final StreamedMap sunlight = StreamedMap.still(CloudSunlight.TEXELS, 1, false, Format.RGB16F);
    private final NoiseVolumes noise = new NoiseVolumes(SHAPE_SIZE, DETAIL_SIZE, CURL_SIZE);

    private CloudField field;
    private WeatherMap shownWeather;
    private int shownWeatherVersion;
    private TerrainRelief relief;

    CloudMaps() {
        cells.refill(all -> all.bytes(0).put(CloudCells.texels()));
    }

    /** Brings the maps up to date for a camera over world ({@code worldX}, {@code worldZ}). */
    void update(ClientWeather now, double worldX, double worldZ) {
        updateClouds(now.field(), CloudField.cellX(worldX, now.seconds()), CloudField.cellZ(worldZ, now.seconds()));
        updateWeather(now.map());
        updateTerrain(now.relief(), worldX, worldZ);
    }

    /** Neither weather changes nor the clouds' own coming and going touch this map: both are applied on the GPU. */
    private void updateClouds(CloudField current, int centerX, int centerZ) {
        int x = centerX - CLOUD_CELLS / 2;
        int z = centerZ - CLOUD_CELLS / 2;
        StreamedMap.Fill raw = strip -> {
            IntBuffer channels = strip.ints(0);
            IntBuffer life = strip.ints(1);
            int width = strip.width();
            // The strips of a moving camera are small; a new world is a million cells.
            IntStream rows = IntStream.range(0, strip.height());
            (width * strip.height() >= PARALLEL_CELLS ? rows.parallel() : rows).forEach(j -> {
                for (int i = 0; i < width; i++) {
                    int cellX = (int) strip.x() + i;
                    int cellZ = (int) strip.z() + j;
                    channels.put(j * width + i, current.raw(cellX, cellZ));
                    life.put(j * width + i, current.rawLife(cellX, cellZ));
                }
            });
        };
        if (current == field) {
            clouds.move(x, z, raw);
        } else {
            clouds.restart(x, z, raw);
            field = current;
        }
    }

    private void updateWeather(WeatherMap map) {
        if (map == shownWeather && map.version() == shownWeatherVersion) return;
        weather.refill(all -> {
            FloatBuffer out = all.floats(0);
            float[] coverage = map.coverage(), wetness = map.wetness(), inversion = map.inversion(),
                    instability = map.instability();
            for (int i = 0; i < coverage.length; i++) {
                out.put(coverage[i]).put(wetness[i]).put(inversion[i]).put(instability[i]);
            }
        });
        shownWeather = map;
        shownWeatherVersion = map.version();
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
                    TerrainRelief.Tile tile = current.tile((int) x, (int) z);
                    return tile == null ? null : place -> write(tile, place.floats(0), place.floats(1));
                });
    }

    private static void write(TerrainRelief.Tile tile, FloatBuffer height, FloatBuffer flow) {
        int n = TerrainRelief.TILE_CELLS;
        for (int j = 0; j < n; j++) {
            for (int i = 0; i < n; i++) {
                height.put(tile.at(TerrainRelief.HEIGHT, i, j));
                flow.put(tile.at(TerrainRelief.PILEUP, i, j)).put(tile.at(TerrainRelief.SHIFT_X, i, j))
                        .put(tile.at(TerrainRelief.SHIFT_Z, i, j)).put(tile.at(TerrainRelief.STEER, i, j));
            }
        }
    }

    /** The key light by height, {@link CloudSunlight#TEXELS} colours ({@link CloudSunlight#bake}). */
    void sunlight(float[] table) {
        sunlight.refill(all -> all.floats(0).put(table));
    }

    int cloudTexture() {
        return clouds.texture(0);
    }

    int cloudLifeTexture() {
        return clouds.texture(1);
    }

    int weatherTexture() {
        return weather.texture(0);
    }

    int terrainHeightTexture() {
        return terrain.texture(0);
    }

    int terrainFlowTexture() {
        return terrain.texture(1);
    }

    int cellsTexture() {
        return cells.texture(0);
    }

    int sunlightTexture() {
        return sunlight.texture(0);
    }

    NoiseVolumes noise() {
        return noise;
    }

    void cleanup() {
        clouds.close();
        weather.close();
        terrain.close();
        cells.close();
        sunlight.close();
        noise.close();
    }
}
