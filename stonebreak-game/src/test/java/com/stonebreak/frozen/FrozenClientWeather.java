package com.stonebreak.frozen;

import java.util.List;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit.
 */
public final class FrozenClientWeather implements AutoCloseable {

    private final FrozenCloudField field;
    private final FrozenLightningScheduler lightning;
    private final FrozenWeatherState state;
    private final FrozenWeatherMap map = new FrozenWeatherMap();
    private FrozenTerrainRelief relief;
    private FrozenTerrainRelief.HeightSource reliefSource;
    private double focusX, focusZ;
    private boolean focused;

    public FrozenClientWeather(long worldSeed, double weatherSeconds, FrozenWeatherMode mode) {
        this(worldSeed, weatherSeconds, mode, List.of());
    }

    public FrozenClientWeather(long worldSeed, double weatherSeconds, FrozenWeatherMode mode, List<FrozenWeatherZone> zones) {
        this.field = new FrozenCloudField(worldSeed);
        this.lightning = new FrozenLightningScheduler(worldSeed);
        this.state = new FrozenWeatherState(weatherSeconds, mode, zones);
        map.snap(field, state, 0, 0);
    }

    public void update(float deltaSeconds) {
        state.advance(deltaSeconds);
        map.update(field, state, focusX, focusZ, deltaSeconds);
    }

    /**
     * Centres the local weather and terrain on the camera. {@code terrain} is
     * the world's generator (a different one restarts the relief), or null to
     * ignore terrain.
     */
    public void focus(double worldX, double worldZ, FrozenTerrainRelief.HeightSource terrain) {
        if (terrain != reliefSource) {
            if (relief != null) relief.close();
            relief = terrain != null ? new FrozenTerrainRelief(terrain) : null;
            reliefSource = terrain;
        }
        boolean jumped = !focused || Math.abs(worldX - focusX) + Math.abs(worldZ - focusZ) > FrozenWeatherMap.PERIOD_BLOCKS / 4.0;
        focusX = worldX;
        focusZ = worldZ;
        focused = true;
        if (jumped) map.snap(field, state, worldX, worldZ);
        if (relief != null) relief.focus(worldX, worldZ);
    }

    /** Applies an authoritative sample from the server. */
    public void sync(double serverSeconds, FrozenWeatherMode mode, List<FrozenWeatherZone> zones) {
        state.nudgeTo(serverSeconds);
        state.setMode(mode);
        state.setZones(zones);
    }

    /** The weather (bias) at a world column, terrain aside. */
    public FrozenWeatherBias biasAt(double worldX, double worldZ) {
        return map.sample(worldX, worldZ);
    }

    /** The relief under a world column; flat where none is known. */
    public FrozenTerrainRelief.Sample reliefAt(double worldX, double worldZ) {
        return relief != null ? relief.sample(worldX, worldZ) : FrozenTerrainRelief.Sample.FLAT;
    }

    public FrozenCloudColumn columnAt(double worldX, double worldZ) {
        return columnAt(worldX, worldZ, state.seconds());
    }

    /**
     * The cloud over a world position at {@code weatherSeconds} as rain and
     * lightning see it, under the local weather ({@link FrozenTerrainFlow#columnAt}).
     */
    public FrozenCloudColumn columnAt(double worldX, double worldZ, double weatherSeconds) {
        return FrozenTerrainFlow.columnAt(field, biasAt(worldX, worldZ), reliefAt(worldX, worldZ),
                worldX, worldZ, weatherSeconds);
    }

    /** Rain or snow intensity falling at world column ({@code worldX}, {@code worldZ}). */
    public float precipitationAt(double worldX, double worldZ) {
        return columnAt(worldX, worldZ).precipitation();
    }

    /** Lightning with {@code from <= seconds < to} within {@code range} blocks (see {@link FrozenLightningScheduler}). */
    public List<FrozenLightningScheduler.Strike> strikesBetween(double from, double to,
                                                          double x, double z, double range) {
        return lightning.strikesBetween(from, to, x, z, range,
                this::columnAt);
    }

    public FrozenCloudField field() {
        return field;
    }

    public FrozenWeatherMap map() {
        return map;
    }

    /** The relief the clouds meet, or null when terrain is ignored. */
    public FrozenTerrainRelief relief() {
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
