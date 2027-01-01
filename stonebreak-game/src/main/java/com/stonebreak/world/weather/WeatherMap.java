package com.stonebreak.world.weather;

import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.WeatherAbi;
import com.stonebreak.abi.WeatherAbi.sbg_bias;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;

/**
 * The weather bias over the land around the camera: a {@link #SIZE}² grid of
 * {@link #TEXEL_BLOCKS}-block world-space texels, addressed toroidally (texel
 * = cell mod SIZE), each holding the regional weather plus zones there. libstonebreak ({@code sbg_weather_map}) makes it again twice a second and
 * eases each texel toward its new value, so a {@code /weather} change rolls in instead of popping.
 *
 * <p>The single source of local weather for both sides: rain and lightning go by it, and the renderer uploads {@link #texels} for the clouds, which
 * filter them the same bilinear way. It belongs to the game's thread.</p>
 */
public final class WeatherMap {

    public static final int SIZE = WeatherAbi.SBG_WEATHER_MAP;
    public static final int TEXEL_BLOCKS = WeatherAbi.SBG_WEATHER_MAP_TEXEL;
    /** One wrap of the grid spans the cloud map's 12288 blocks. */
    public static final int PERIOD_BLOCKS = SIZE * TEXEL_BLOCKS;

    private final CloudField field;
    private final WeatherState state;
    /** {@code sbg_weather_map*}; it goes with this object. */
    private final MemorySegment map;

    /** The weather of {@code state} around (0, 0). */
    WeatherMap(CloudField field, WeatherState state) {
        this.field = field;
        this.state = state;
        MemorySegment made = WeatherAbi.sbg_weather_map_create(field.handle(), state.handle());
        if (made.equals(MemorySegment.NULL)) throw new IllegalStateException(GameLibrary.error());
        map = made.reinterpret(Arena.ofAuto(), WeatherAbi::sbg_weather_map_destroy);
    }

    /** The {@code sbg_weather_map*}. */
    MemorySegment handle() {
        return map;
    }

    /** Centres the map. The first time and after a jump (a teleport) it holds the weather there at once. */
    void focus(double worldX, double worldZ) {
        GameLibrary.check(WeatherAbi.sbg_weather_map_focus(map, field.handle(), state.handle(), worldX, worldZ));
    }

    /**
     * Advances by {@code deltaSeconds}; on a refresh, recomputes the window
     * around the place of the last {@link #focus}. Texels newly in the
     * window take their value at once, the rest ease toward it.
     */
    void update(float deltaSeconds) {
        GameLibrary.check(WeatherAbi.sbg_weather_map_update(map, field.handle(), state.handle(), deltaSeconds));
    }

    /** Whether any place on the map has a strong enough inversion to form a deck ({@link Inversion#ONSET}). */
    public boolean hasDeck() {
        return WeatherAbi.sbg_weather_map_has_deck(map) != 0;
    }

    /** The bias at a world position, bilinear between texel centres as a filtered GPU lookup is. */
    WeatherBias sample(double worldX, double worldZ) {
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(sbg_bias.BYTES);
            GameLibrary.check(WeatherAbi.sbg_weather_map_at(map, worldX, worldZ, out));
            return WeatherBias.of(out);
        }
    }

    /** Writes every texel, x fastest: coverage, wetness and inversion bias and instability, four floats. */
    public void texels(MemorySegment out) {
        GameLibrary.check(WeatherAbi.sbg_weather_map_texels(map, out));
    }

    /** Changes every refresh, so the GPU copy knows when to re-upload. */
    public int version() {
        return WeatherAbi.sbg_weather_map_version(map);
    }
}
