package com.stonebreak.rendering.gameWorld.fog;

import com.openmason.engine.atmosphere.FogSettings;
import com.openmason.engine.atmosphere.MasonAtmosphere;
import com.stonebreak.world.operations.WorldConfiguration;

/**
 * Stonebreak's air: the values the engine's fog model ({@code matm_fog_*}, {@code /shaders/atmosphere/fog.glsl})
 * is given. The model is the engine's; what the haze of THIS world looks like is here, as data.
 *
 * <p>Two layers of height haze, both pooled at sea level and gone within a few blocks under it (caves stay
 * clear): a low one that fills valleys and lies on the sea, and a thin tall one that gives the far ranges their
 * distance. They scatter the sky's own horizon colour, so a far ridge pales into the sky behind it, gold toward a
 * setting sun and slate under the Earth's shadow, long before the LOD ring's edge dissolves it. Nothing within
 * {@link #START} blocks of the eye is touched. The ground fog is the Shade's ({@link ShadeFog}).
 */
public final class AtmosphereLook {

    /** {@code -Dstonebreak.fog.haze=off} draws without the height haze (A/B and captures). */
    public static final boolean HAZE = !"off".equalsIgnoreCase(System.getProperty("stonebreak.fog.haze", ""));

    /** Blocks from the eye before the haze begins: the near field is untouched, and costs nothing. */
    public static final float START = 48f;
    /** The valley haze: extinction per block at sea level, and the height over which it thins to 1/e. */
    public static final float LOW_DENSITY = 0.0005f, LOW_SCALE_HEIGHT = 70f;
    /** The far ranges' haze: thinner, and much taller. */
    public static final float HIGH_DENSITY = 0.00010f, HIGH_SCALE_HEIGHT = 380f;
    /** Blocks under the sea's level over which both are gone: the air of a cave is clear. */
    public static final float BELOW_SCALE_HEIGHT = 10f;
    /** The most the haze hides: the far land never quite becomes sky before the LOD ring's own dissolve. */
    public static final float MAX_OPACITY = 0.92f;
    /** Rain washes the air: the haze under a full storm, relative to a clear day's (the rain fog replaces it). */
    public static final float STORM_HAZE = 0.45f;

    private AtmosphereLook() {
    }

    /** The fog settings handed to the engine. */
    public static FogSettings fog() {
        FogSettings s = MasonAtmosphere.fogDefaults();
        layer(s.layers[0], LOW_DENSITY, LOW_SCALE_HEIGHT);
        layer(s.layers[1], HIGH_DENSITY, HIGH_SCALE_HEIGHT);
        s.hazeTint[0] = s.hazeTint[1] = s.hazeTint[2] = 1f;
        s.startDistance = START;
        ShadeFog.look(s.ground);
        return s;
    }

    private static void layer(FogSettings.Layer layer, float density, float scaleHeight) {
        layer.density = density;
        layer.baseHeight = WorldConfiguration.SEA_LEVEL;
        layer.falloffAbove = 1f / scaleHeight;
        layer.falloffBelow = 1f / BELOW_SCALE_HEIGHT;
        layer.maxOpacity = MAX_OPACITY;
    }

    /**
     * How much haze the air holds this frame, relative to {@link #fog()}'s: the day's aerosol ({@code
     * SkyState.aerosol}: hazier evenings, clearer dawns), thinned as rain washes it out; none with the haze
     * switched off.
     *
     * @param aerosol    the sky's, relative to a clear day's
     * @param storminess 0 clear .. 1 full storm
     */
    public static float hazeScale(float aerosol, float storminess) {
        if (!HAZE) return 0f;
        float washed = 1f + (STORM_HAZE - 1f) * Math.clamp(storminess, 0f, 1f);
        return aerosol * washed;
    }
}
