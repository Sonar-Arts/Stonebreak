package com.stonebreak.world.weather;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.WeatherAbi;
import com.stonebreak.abi.WeatherAbi.sbg_cloud_column;
import com.stonebreak.world.generation.TerrainGenerator;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.List;

/**
 * The client's view of the weather: the shared {@link CloudField} for this
 * world, the synced {@link WeatherState}, the local weather around the camera
 * ({@link WeatherMap}) and the terrain the clouds meet ({@link TerrainRelief}).
 * Weather changes ease in over the map's transition time instead of popping,
 * so {@code /weather storm} rolls clouds in rather than switching them.
 */
public final class ClientWeather implements AutoCloseable {

    private final CloudField field;
    private final WeatherState state;
    private final WeatherMap map;
    private TerrainRelief relief;
    private TerrainGenerator reliefSource;

    public ClientWeather(long worldSeed, double weatherSeconds, WeatherMode mode) {
        this(worldSeed, weatherSeconds, mode, List.of());
    }

    public ClientWeather(long worldSeed, double weatherSeconds, WeatherMode mode, List<WeatherZone> zones) {
        this.field = new CloudField(worldSeed);
        this.state = new WeatherState(weatherSeconds, mode, zones);
        this.map = new WeatherMap(field, state);
    }

    public void update(float deltaSeconds) {
        state.advance(deltaSeconds);
        map.update(deltaSeconds);
    }

    /**
     * Centres the local weather and terrain on the camera. {@code terrain} is
     * the world's generator (a different one restarts the relief), or null to
     * ignore terrain.
     */
    public void focus(double worldX, double worldZ, TerrainGenerator terrain) {
        if (terrain != reliefSource) {
            if (relief != null) relief.close();
            relief = terrain != null ? new TerrainRelief(terrain::sampleReliefHeights) : null;
            reliefSource = terrain;
        }
        map.focus(worldX, worldZ);
        if (relief != null) relief.focus(worldX, worldZ);
    }

    /** Applies an authoritative sample from the server. */
    public void sync(double serverSeconds, WeatherMode mode, List<WeatherZone> zones) {
        state.nudgeTo(serverSeconds);
        state.setMode(mode);
        state.setZones(zones);
    }

    public CloudColumn columnAt(double worldX, double worldZ) {
        return columnAt(worldX, worldZ, state.seconds());
    }

    /**
     * The cloud over a world position at {@code weatherSeconds} as rain and
     * lightning see it: under the local weather, piled up and steered around the ground, and none inside it.
     */
    public CloudColumn columnAt(double worldX, double worldZ, double weatherSeconds) {
        try (Scratch s = Scratch.open()) {
            MemorySegment place = s.bytes(16), out = s.bytes(sbg_cloud_column.BYTES);
            place.setAtIndex(ValueLayout.JAVA_DOUBLE, 0, worldX);
            place.setAtIndex(ValueLayout.JAVA_DOUBLE, 1, worldZ);
            GameLibrary.check(WeatherAbi.sbg_sky_columns(field.handle(), map.handle(), ground(), weatherSeconds, place, 1, out, MemorySegment.NULL));
            return CloudColumn.of(out);
        }
    }

    /** Rain or snow intensity falling at world column ({@code worldX}, {@code worldZ}). */
    public float precipitationAt(double worldX, double worldZ) {
        return columnAt(worldX, worldZ).precipitation();
    }

    /**
     * What falls at {@code size * size} places, x fastest, {@code step} blocks apart from ({@code x}, {@code z}) on, and the base of the cloud it
     * falls from.
     */
    public void precipitation(int x, int z, int step, int size, float[] rain, int[] baseY) {
        int count = size * size;
        try (Scratch s = Scratch.open()) {
            MemorySegment rains = s.bytes(4L * count), bases = s.bytes(4L * count);
            GameLibrary.check(WeatherAbi.sbg_sky_grid(field.handle(), map.handle(), ground(), state.seconds(), x, z, step, size, rains, bases));
            MemorySegment.copy(rains, ValueLayout.JAVA_FLOAT, 0, rain, 0, count);
            MemorySegment.copy(bases, ValueLayout.JAVA_INT, 0, baseY, 0, count);
        }
    }

    /** Lightning with {@code from <= seconds < to} within {@code range} blocks (see {@link LightningScheduler}). */
    public List<LightningScheduler.Strike> strikesBetween(double from, double to,
                                                          double x, double z, double range) {
        return LightningScheduler.strikesBetween(field, map, relief, from, to, x, z, range);
    }

    private MemorySegment ground() {
        return relief == null ? MemorySegment.NULL : relief.handle();
    }

    public CloudField field() {
        return field;
    }

    public WeatherMap map() {
        return map;
    }

    /** The relief the clouds meet, or null when terrain is ignored. */
    public TerrainRelief relief() {
        return relief;
    }

    public double seconds() {
        return state.seconds();
    }

    @Override
    public void close() {
        if (relief != null) relief.close();
        relief = null;
    }
}
