package com.stonebreak.world.weather;

import com.stonebreak.world.generation.TerrainGenerator;

import java.util.List;

/**
 * The client's view of the weather: this world's clouds ({@link NativeWeather}), the synced {@link WeatherState}, and the
 * ground that cuts the clouds off ({@link TerrainRelief}). The weather around the camera eases toward what the server
 * says, so {@code /weather storm} rolls clouds in rather than switching them.
 */
public final class ClientWeather implements AutoCloseable {

    private final NativeWeather clouds;
    private final WeatherState state;
    private int mapVersion;
    private TerrainRelief relief;
    private TerrainGenerator reliefSource;
    private double focusX, focusZ;
    private boolean focused;

    public ClientWeather(long worldSeed, double weatherSeconds, WeatherMode mode) {
        this(worldSeed, weatherSeconds, mode, List.of());
    }

    public ClientWeather(long worldSeed, double weatherSeconds, WeatherMode mode, List<WeatherZone> zones) {
        this.clouds = new NativeWeather(worldSeed);
        this.state = new WeatherState(weatherSeconds, mode, zones);
        mapVersion = clouds.update(state, 0, 0, 0f, true);
    }

    public void update(float deltaSeconds) {
        state.advance(deltaSeconds);
        mapVersion = clouds.update(state, focusX, focusZ, deltaSeconds, false);
    }

    /**
     * Centres the weather and the ground on the camera. {@code terrain} is the world's generator (a different one
     * restarts the relief), or null to ignore terrain.
     */
    public void focus(double worldX, double worldZ, TerrainGenerator terrain) {
        if (terrain != reliefSource) {
            if (relief != null) relief.close();
            relief = terrain != null ? new TerrainRelief(terrain::sampleReliefHeights) : null;
            reliefSource = terrain;
        }
        boolean jumped = !focused || Math.abs(worldX - focusX) + Math.abs(worldZ - focusZ)
                > NativeWeather.LAYOUT.periodBlocks() / 4.0;
        focusX = worldX;
        focusZ = worldZ;
        focused = true;
        if (jumped) mapVersion = clouds.update(state, worldX, worldZ, 0f, true);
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

    /** The cloud over a world position at {@code weatherSeconds} as rain and lightning see it. */
    public CloudColumn columnAt(double worldX, double worldZ, double weatherSeconds) {
        return clouds.column(worldX, worldZ, weatherSeconds, relief != null ? relief.height(worldX, worldZ) : 0f);
    }

    /** Rain or snow intensity falling at world column ({@code worldX}, {@code worldZ}). */
    public float precipitationAt(double worldX, double worldZ) {
        return columnAt(worldX, worldZ).precipitation();
    }

    /** Lightning with {@code from <= seconds < to} within {@code range} blocks. */
    public List<LightningStrike> strikesBetween(double from, double to, double x, double z, double range) {
        return clouds.strikesBetween(from, to, x, z, range);
    }

    /** What the renderer fills its maps from. */
    public NativeWeather clouds() {
        return clouds;
    }

    /** Goes up when the weather around the camera is worth uploading again. */
    public int mapVersion() {
        return mapVersion;
    }

    /** The ground under the clouds, or null when terrain is ignored. */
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
        clouds.close();
    }
}
