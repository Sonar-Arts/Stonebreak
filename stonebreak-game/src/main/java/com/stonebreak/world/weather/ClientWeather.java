package com.stonebreak.world.weather;

import com.stonebreak.world.generation.TerrainGenerator;

import java.nio.FloatBuffer;
import java.util.List;

/**
 * The client's view of the weather: this world's clouds ({@link NativeWeather}), the synced {@link WeatherState}, the
 * land that feeds them ({@link WeatherLand}) and the ground that cuts them off ({@link TerrainRelief}). The weather around the camera eases toward what the server
 * says, so {@code /weather storm} rolls clouds in rather than switching them.
 */
public final class ClientWeather implements AutoCloseable {

    private final NativeWeather clouds;
    private final WeatherState state;
    private int mapVersion;
    private TerrainRelief relief;
    private WeatherLand land;
    /** Cells of land around the camera that the weather map lies over. */
    private static final int LAND_RADIUS = 16;
    private TerrainGenerator reliefSource;
    private double focusX, focusZ;
    private boolean focused;
    /** The map holds another weather than the state, and is to show the new one at once. */
    private boolean stale;

    public ClientWeather(long worldSeed, double weatherSeconds, WeatherMode mode) {
        this(worldSeed, weatherSeconds, mode, List.of(), List.of());
    }

    public ClientWeather(long worldSeed, double weatherSeconds, WeatherMode mode, List<WeatherZone> zones,
                         List<Supercell> supercells) {
        this.clouds = new NativeWeather(worldSeed);
        this.state = new WeatherState(weatherSeconds, mode, zones);
        state.setSupercells(supercells);
        mapVersion = clouds.update(state, 0, 0, 0f, true);
    }

    /** {@code day}: the hour, as {@code TimeOfDay.getNormalizedTime}. */
    public void update(float deltaSeconds, float day) {
        boolean jump = WeatherState.isPinned() && Math.abs(day - state.day()) > 0.02f;
        state.setDay(day);
        state.advance(deltaSeconds);
        mapVersion = clouds.update(state, focusX, focusZ, deltaSeconds, jump || stale);
        stale = false;
    }

    /**
     * Centres the weather and the ground on the camera. {@code terrain} is the world's generator (a different one
     * restarts the relief), or null to ignore terrain.
     */
    public void focus(double worldX, double worldZ, TerrainGenerator terrain) {
        if (terrain != reliefSource) {
            closeGround();
            relief = terrain != null ? new TerrainRelief(terrain::sampleReliefHeights) : null;
            land = terrain != null ? new WeatherLand(terrain) : null;
            reliefSource = terrain;
        }
        boolean jumped = !focused || Math.abs(worldX - focusX) + Math.abs(worldZ - focusZ)
                > NativeWeather.LAYOUT.periodBlocks() / 4.0;
        focusX = worldX;
        focusZ = worldZ;
        focused = true;
        // The weather of a world just entered is the one over its own land, from the start.
        boolean landed = land != null && land.update(clouds, worldX, worldZ, LAND_RADIUS);
        if (jumped || landed) mapVersion = clouds.update(state, worldX, worldZ, 0f, true);
        if (relief != null) relief.focus(worldX, worldZ);
    }

    /** Applies an authoritative sample from the server. */
    public void sync(double serverSeconds, WeatherMode mode, List<WeatherZone> zones, List<Supercell> supercells) {
        state.nudgeTo(serverSeconds);
        stale |= WeatherState.isPinned() && (mode != state.mode() || !zones.equals(state.zones())
                || !supercells.equals(state.supercells()));
        state.setMode(mode);
        state.setZones(zones);
        state.setSupercells(supercells);
    }

    public CloudColumn columnAt(double worldX, double worldZ) {
        return columnAt(worldX, worldZ, state.seconds());
    }

    /** The cloud over a world position at {@code weatherSeconds} as rain and lightning see it. */
    public CloudColumn columnAt(double worldX, double worldZ, double weatherSeconds) {
        return clouds.column(worldX, worldZ, weatherSeconds, relief != null ? relief.height(worldX, worldZ) : 0f);
    }

    /** How dark a supercell's dry base makes the air below it, 0..1. */
    public float gloomAt(double worldX, double worldZ) {
        return clouds.gloom(worldX, worldZ);
    }

    /** Whether the clock is held still (a dev hook). */
    public boolean isHeld() {
        return WeatherState.isPinned();
    }

    /** Rain or snow intensity falling at world column ({@code worldX}, {@code worldZ}). */
    public float precipitationAt(double worldX, double worldZ) {
        return columnAt(worldX, worldZ).precipitation();
    }

    /**
     * What falls at {@code size * size} places, x fastest, {@code step} blocks apart from ({@code x}, {@code z}) on, and
     * the base of the cloud it falls from.
     */
    public void precipitation(int x, int z, int step, int size, float[] rain, float[] baseY) {
        for (int k = 0; k < size * size; k++) {
            CloudColumn column = columnAt(x + k % size * step, z + k / size * step);
            rain[k] = column.precipitation();
            baseY[k] = column.baseY();
        }
    }

    /** Lightning with {@code from <= seconds < to} within {@code range} blocks. */
    public List<LightningStrike> strikesBetween(double from, double to, double x, double z, double range) {
        return clouds.strikesBetween(from, to, x, z, range);
    }

    /** The storms round a world position, for the renderer ({@link NativeWeather#storms}). */
    public int storms(double worldX, double worldZ, double range, FloatBuffer out) {
        return clouds.storms(state, worldX, worldZ, range, out);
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
        closeGround();
        clouds.close();
    }

    private void closeGround() {
        if (relief != null) relief.close();
        if (land != null) land.close();
        relief = null;
        land = null;
    }
}
