package com.stonebreak.world.weather;

import com.stonebreak.abi.WeatherAbi;

/**
 * The middle cloud deck: altostratus and altocumulus, a thin band of cloud with clear air
 * between it and the low clouds of the same column. Real skies have this level at about
 * 2 to 7 km, between the cumulus and the cirrus. It matters most at sunset: the deck stands
 * higher than the low clouds, so it keeps the sun a little longer and glows from below while
 * they have already gone grey.
 *
 * <p>The deck is drawn only. Like the cirrus it rains nothing, makes no lightning and casts
 * no shadow on the ground, so its shape is worked out on the GPU ({@code mid_deck.glsl}) and
 * nothing on the CPU mirrors it. It does dim the low clouds under it, in the cloud march.
 * The numbers are {@code stonebreak/weather.h}'s and reach the shaders as uniforms (see {@code CloudUniforms}).</p>
 *
 * <p>Where the deck is thick and the air under it moist, but too dry to rain, pale trails of
 * ice hang below it: virga. They fall, sublimate on the way down and never reach the
 * ground, so they are drawn only, too.</p>
 *
 * <p>Pattern sizes are blocks of cloud space, or of the wind frame for the cloudlets
 * ({@link #WIND_AXIS_X}). Each must divide the cloud map's period, or the pattern would jump
 * when the cloud offset wraps.</p>
 */
public final class MidDeck {

    /**
     * The band the deck may fill. {@code CloudSunlight} lights it as about 4.9 to 5.5 km.
     * The gap above the low clouds' highest tops (y 288) is what lets light in between.
     */
    public static final int BOTTOM_Y = WeatherAbi.SBG_MID_BOTTOM_Y;
    public static final int TOP_Y = WeatherAbi.SBG_MID_TOP_Y;
    /** Thinnest the deck is drawn, blocks: its edges thin out to this as they fade away. */
    public static final float MIN_THICKNESS = WeatherAbi.SBG_MID_MIN_THICKNESS;

    /**
     * Extinction per block at full density. These are final values: the low clouds' sigmas
     * are multiplied by {@code DENSITY_SCALE} to make up for their erosion, but the deck is
     * barely eroded. Altostratus is thin enough to show a high sun through it as a dimmed disc.
     */
    public static final float ALTOSTRATUS_SIGMA = WeatherAbi.SBG_MID_ALTOSTRATUS_SIGMA;
    public static final float ALTOCUMULUS_SIGMA = WeatherAbi.SBG_MID_ALTOCUMULUS_SIGMA;
    /** Water droplets and a little ice: bright, but not as white as fresh cumulus. */
    public static final float ALBEDO = WeatherAbi.SBG_MID_ALBEDO;

    /** Coverage noise at which the deck starts, with no weather bias. */
    public static final float COVER_THRESHOLD = WeatherAbi.SBG_MID_THRESHOLD;
    /** How far one unit of coverage bias moves that: CLEAR lifts it out of the noise's reach. */
    public static final float COVER_BIAS_SPAN = WeatherAbi.SBG_MID_BIAS_SPAN;
    /** Noise range from the deck's edge to full cover: wide, so its edges fade out softly. */
    public static final float COVER_EDGE = WeatherAbi.SBG_MID_EDGE;

    /** Tile of the broad cover and of the mix between the two kinds: decks kilometres across. */
    public static final float COVER_TILE = WeatherAbi.SBG_MID_COVER_TILE;
    /** Tile of the smaller variation in cover and thickness. */
    public static final float PATCH_TILE = WeatherAbi.SBG_MID_PATCH_TILE;

    /**
     * The wind frame, in which the cloudlets are laid out so their rolls lie across the wind:
     * (x, z) becomes (X·x + Z·z, −Z·x + X·z). The wind blows exactly 4:1, and whole numbers
     * matter: they turn a wrap of the cloud offset into a whole number of wraps in this frame
     * too, which a frame turned by an arbitrary angle would not do. One block is
     * {@link #windFrameScale()} units long here.
     */
    public static final int WIND_AXIS_X = WeatherAbi.SBG_MID_WIND_X;
    public static final int WIND_AXIS_Z = WeatherAbi.SBG_MID_WIND_Z;
    /** Wind-frame tile of the cloudlets. The detail noise has 4 cells to a tile: about 47 blocks each. */
    public static final float CELL_TILE = WeatherAbi.SBG_MID_CELL_TILE;
    /** The same across the wind where they join into rolls: twice as long. */
    public static final float ROLL_TILE = WeatherAbi.SBG_MID_ROLL_TILE;
    /**
     * The cloudlets' noise tile is small enough to see repeat, so the slice through the
     * volume tilts: it moves by one tile over these wind-frame distances, along and across
     * the wind. Neighbouring repeats then show different cells.
     */
    public static final float SLICE_TILE_ALONG = WeatherAbi.SBG_MID_SLICE_ALONG;
    public static final float SLICE_TILE_ACROSS = WeatherAbi.SBG_MID_SLICE_ACROSS;

    /**
     * The most optical depth the deck may add to a low cloud's sun ray. A low sun crosses the
     * band at a slant hundreds of blocks long. A real deck has breaks over such a distance, but
     * one density reading cannot see them.
     */
    public static final float MAX_SHADOW_DEPTH = WeatherAbi.SBG_MID_MAX_SHADOW;

    /** Virga hangs at least this far below the deck's underside where the air is only just moist enough, blocks... */
    public static final float VIRGA_MIN_LENGTH = WeatherAbi.SBG_MID_VIRGA_MIN_LENGTH;
    /** ...and at most this far, just short of rain. It just fills the gap above the low clouds' highest tops. */
    public static final float VIRGA_MAX_LENGTH = WeatherAbi.SBG_MID_VIRGA_MAX_LENGTH;
    /** The lowest a trail reaches. The layers sorted against surfaces start here, not at {@link #BOTTOM_Y}. */
    public static final float VIRGA_BOTTOM_Y = WeatherAbi.SBG_MID_VIRGA_BOTTOM_Y;
    /**
     * Extinction per block inside a streak, and its albedo: sparse ice crystals, so thin
     * and pale. A final value, like the deck's own.
     */
    public static final float VIRGA_SIGMA = WeatherAbi.SBG_MID_VIRGA_SIGMA;
    public static final float VIRGA_ALBEDO = WeatherAbi.SBG_MID_VIRGA_ALBEDO;
    /**
     * How far the lowest a trail can reach is swept upwind by its hook, blocks, on top of the
     * lean every cloud has ({@link CloudField#SHEAR}). Falling crystals pass from fast wind
     * into slower, so they fall behind the cloud that dropped them. The drift grows with the
     * square of the fall, as in real fallstreaks: the crystals shrink as they sublimate and
     * fall ever more slowly.
     */
    public static final float VIRGA_HOOK = WeatherAbi.SBG_MID_VIRGA_HOOK;
    /**
     * Large-scale moisture (the wetness channel plus the weather's bias, which decides where
     * storms form) at which virga starts. It grows longer toward
     * {@link CloudType#NIMBOSTRATUS_MIN_WETNESS}, but is gone by then: at that point it is rain.
     */
    public static final float VIRGA_MIN_WETNESS = WeatherAbi.SBG_MID_VIRGA_MIN_WETNESS;
    /** It fades out over this much moisture short of rain. */
    public static final float VIRGA_RAIN_MARGIN = WeatherAbi.SBG_MID_VIRGA_RAIN_MARGIN;

    /**
     * Horizontal distance at which the deck has faded out, blocks. The low clouds end at the
     * terrain's horizon, but from the ground that would end the deck well above the low sun
     * it should catch, so it reaches on past the terrain to the cloud field's own limit.
     */
    public static final float FADE_END = WeatherAbi.SBG_MID_FADE_END;

    /**
     * Dev switch for A/B comparisons: {@code -Dstonebreak.clouds.midDeck=false} (or
     * {@code off}) draws the sky without the deck.
     */
    public static final boolean ENABLED = enabled(System.getProperty("stonebreak.clouds.midDeck"));

    private MidDeck() {}

    static boolean enabled(String property) {
        if (property == null) return true;
        String v = property.trim();
        return !v.equalsIgnoreCase("false") && !v.equalsIgnoreCase("off");
    }

    /** Wind-frame units per block. */
    public static float windFrameScale() {
        return (float) Math.hypot(WIND_AXIS_X, WIND_AXIS_Z);
    }
}
