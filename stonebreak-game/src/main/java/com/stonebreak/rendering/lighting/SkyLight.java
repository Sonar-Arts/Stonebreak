package com.stonebreak.rendering.lighting;

import com.openmason.engine.atmosphere.SkyModel;
import com.openmason.engine.atmosphere.SkySettings;
import com.openmason.engine.atmosphere.SkySettings.Ramp;
import com.openmason.engine.atmosphere.SkySettings.Window;
import com.openmason.engine.atmosphere.SkyState;
import com.openmason.engine.atmosphere.SkyTrack;
import com.stonebreak.world.TimeOfDay;
import org.joml.Vector3f;

/**
 * Stonebreak's sky, as data for the engine's sky model ({@code matm_sky_at}, OpenMason #125 and #186): the palette
 * and when each light comes and goes. The model turns them into one {@link SkyState} per moment ({@link #of}), and
 * everything that is lit takes its light from that, so nothing can glow brighter than the sky it hangs in.
 *
 * <p>The palette follows the real sky:
 * <ul>
 *   <li><b>Twilight is blue.</b> With the sun just below the horizon the zenith turns deep blue. Rayleigh scattering
 *       gives about a third of that blue, and ozone's Chappuis absorption over the long grazing path about
 *       two-thirds. The bands are civil (0° to −6°), nautical (−6° to −12°) and astronomical (−12° to −18°).</li>
 *   <li><b>Moonlight reads as blue</b> but is not painted so. Physically it is slightly reddened sunlight; rod vision
 *       (the Purkinje shift) makes it look blue, and the final pass grades dim light toward that as the eye adapts
 *       ({@link SkyState#nightAdaptation()}). A full-moon sky is a dim blue, a new-moon sky close to black.</li>
 *   <li><b>The golden hour is directional.</b> The evening's gold is a warm band low on the sky, broad toward the sun
 *       and thin opposite it, under a zenith that stays blue; its shape and hues are the engine's
 *       ({@code /shaders/sky/painted_horizon.glsl}). The sun itself reddens as it sinks. Once it has set, a red
 *       afterglow stays over it, the Earth's shadow rises opposite with the pink Belt of Venus above, and the blue
 *       hour follows.</li>
 *   <li><b>Dawn is not dusk.</b> The day lifts dust, smoke and sea salt into the air and the night lets it settle, so
 *       the dusk carries more aerosol: a broader, warmer glow, a stronger afterglow, a hazier horizon.</li>
 * </ul>
 */
public final class SkyLight {

    // Palette (linear, the game's sky colour space).
    private static final float[] DAY_ZENITH = {0.53f, 0.81f, 0.92f};
    private static final float[] DAY_HORIZON = {0.60f, 0.86f, 0.95f};
    /**
     * With the sun high the zenith is deeper; the low sun's sky, down through the sunset, keeps the paler one. The
     * horizon is paler in turn, as fog and far land take the hue halfway between the two.
     */
    private static final float[] HIGH_SUN_ZENITH = {0.31f, 0.58f, 0.74f};
    private static final float[] HIGH_SUN_HORIZON = {0.74f, 0.93f, 0.97f};
    private static final float[] CIVIL_ZENITH = {0.17f, 0.24f, 0.48f};
    private static final float[] CIVIL_HORIZON = {0.30f, 0.30f, 0.42f};
    private static final float[] NAUTICAL_ZENITH = {0.09f, 0.11f, 0.29f};
    private static final float[] NAUTICAL_HORIZON = {0.18f, 0.17f, 0.30f};
    // The night sky with a little over half the blue cast it used to be painted with: the final pass's Purkinje
    // grade supplies the rest.
    private static final float[] FULL_MOON_ZENITH = {0.066f, 0.074f, 0.131f};
    private static final float[] FULL_MOON_HORIZON = {0.099f, 0.108f, 0.156f};
    private static final float[] NEW_MOON_ZENITH = {0.010f, 0.011f, 0.022f};
    private static final float[] NEW_MOON_HORIZON = {0.019f, 0.021f, 0.032f};
    /** Sunlight high up, low down (gold), and on the horizon (the README logo's sunset). */
    private static final float[] WHITE = {1f, 1f, 1f};
    private static final float[] GOLDEN_SUN = {1.0f, 0.78f, 0.52f};
    private static final float[] SUNSET = {1.0f, 0.5f, 0.3f};
    /** Moonlight on the ground: reflected sunlight, a touch warm (about 4000 K, softened). */
    private static final float[] MOONLIGHT = {1.0f, 0.96f, 0.90f};
    /** The afterglow over the set sun, deeper and redder than the gold, and its strength. */
    private static final float[] AFTERGLOW = {0.95f, 0.36f, 0.16f};
    private static final float AFTERGLOW_STRENGTH = 0.7f;

    /**
     * Sun elevations (degrees) where the palette's stops sit: the real bands, with the civil stop at the blue hour's
     * top (−4°). Near the horizon the sun sinks 0.069° per real second ({@link TimeOfDay#TWILIGHT_DILATION}), so
     * civil twilight lasts about 85 s, nautical 77 s and astronomical 68 s: night falls four minutes after sunset.
     */
    private static final float ASTRONOMICAL = -18f, NAUTICAL = -12f, CIVIL = -4f, DAY = 10f,
            HIGH_SUN = 22f;

    /**
     * Sunlight's hue stops, as the sun's y: orange at 0, gold by about 12° up, white by 30°. Wide, so the sun
     * reddens over the whole descent rather than flipping to orange in its last few degrees.
     */
    private static final float GOLDEN_Y = 0.20f, WHITE_Y = 0.50f;
    /** Sunlight on the world fades from this sun y, just above the horizon, to nothing at {@link #KEY_SWITCH_Y}. */
    private static final float SUN_FULL_Y = 0.02f;
    /** The sun y below which the moon is the key light. The sun's own shadows are gone by then. */
    static final float KEY_SWITCH_Y = -0.05f;
    /** The sun y (6° down) by which the moon's light has grown in. */
    private static final float MOON_FULL_Y = -0.105f;
    /** Moonlight's diffuse strength relative to the sun's: faint, so moon shadows stay soft. */
    static final float MOON_KEY = 0.6f;
    /** The moon lights the sky only while it is up, and fully only once clear of the horizon (its y). */
    private static final float MOON_RISE_LOW = -0.05f, MOON_RISE_HIGH = 0.2f;

    /**
     * How far round its daily circle (degrees) the sun is from the horizon when the gold begins or ends: 30°, where
     * it stands 22.5° up or down. The gold grows in from about 3:15 PM to sunset at 6 PM and draws back over the
     * five real minutes after; at dawn the mirror image.
     */
    private static final float GOLDEN_SPAN = 30f;
    /** At its height the gold reaches about two-thirds round the horizon: the far side is the Earth's shadow's. */
    private static final float PEAK_COVERAGE = 0.6f;
    /** The most the gold tints the fog's and clouds' sky colour: the zenith above them stays blue. */
    static final float EVENING_CAP = 0.15f;
    /** The Earth's shadow edge stands this many degrees up per degree the sun is down, at most MAX. */
    private static final float SHADOW_RISE = 1.5f, SHADOW_MAX = 20f;
    /** Aerosol at dusk (the sun in the west) and at dawn, relative to a clear day's. */
    static final float AEROSOL_DUSK = 1.3f, AEROSOL_DAWN = 0.75f;
    /** The sun's |x| by which they are reached. */
    private static final float AEROSOL_FULL_X = 0.5f;

    /** Ambient with no moon, and the extra a full moon overhead adds. */
    static final float NIGHT_AMBIENT = 0.09f, MOON_AMBIENT = 0.13f;

    /**
     * Exposure (multiplier on linear light before the tone curve) by day, through the sunset and the blue hour,
     * measured as the best match of the tone-mapped image to the pre-HDR one: the curve's shoulder wants a little
     * under 1.
     */
    public static final float DAY_EXPOSURE = 0.82f;
    /** Sun elevation (degrees) at the blue hour's end, where the exposure starts to rise. */
    private static final float BLUE_HOUR_END = -6f;
    /** Exposure at the end of nautical twilight, where the sky has dimmed past the curve's knee. */
    static final float NAUTICAL_EXPOSURE = 1.0f;
    /**
     * Exposure in full night, moonless and under a full moon. In the dark the curve's toe (slope ~0.21 in linear
     * light) would crush everything; the moonless night wants the most.
     */
    static final float NEW_MOON_EXPOSURE = 3.9f, FULL_MOON_EXPOSURE = 1.7f;

    private SkyLight() {}

    /** Every value above in the engine's terms. */
    private static SkySettings settings() {
        SkySettings s = new SkySettings();
        s.ambient = TimeOfDay.AMBIENT_CURVE;
        s.zenith = ramp(NEW_MOON_ZENITH, NAUTICAL_ZENITH, CIVIL_ZENITH, DAY_ZENITH, HIGH_SUN_ZENITH);
        s.horizon = ramp(NEW_MOON_HORIZON, NAUTICAL_HORIZON, CIVIL_HORIZON, DAY_HORIZON, HIGH_SUN_HORIZON);
        s.moonlitZenith = FULL_MOON_ZENITH;
        s.moonlitHorizon = FULL_MOON_HORIZON;
        s.moonRiseLow = MOON_RISE_LOW;
        s.moonRiseHigh = MOON_RISE_HIGH;

        s.exposure = SkyTrack.of(
                SkyTrack.key(ASTRONOMICAL, SkySettings.stops(NEW_MOON_EXPOSURE)),
                SkyTrack.key(NAUTICAL, SkySettings.stops(NAUTICAL_EXPOSURE), SkyTrack.Ease.SMOOTH),
                SkyTrack.key(BLUE_HOUR_END, SkySettings.stops(DAY_EXPOSURE), SkyTrack.Ease.SMOOTH));
        s.moonlitExposure = SkySettings.stops(FULL_MOON_EXPOSURE);
        s.daylight = new Ramp(0f, DAY);
        s.nightAdaptation = new Ramp(-4f, NAUTICAL);

        s.nightAmbient = NIGHT_AMBIENT;
        s.moonAmbient = MOON_AMBIENT;
        s.nightAmbientDeg = ASTRONOMICAL;

        s.sunColorLow = SUNSET;
        s.sunColorGolden = GOLDEN_SUN;
        s.sunColorHigh = WHITE;
        s.sunGoldenY = GOLDEN_Y;
        s.sunWhiteY = WHITE_Y;
        s.sunFullY = SUN_FULL_Y;
        s.keySwitchY = KEY_SWITCH_Y;
        s.moonColor = MOONLIGHT;
        s.moonKey = MOON_KEY;
        s.moonFullY = MOON_FULL_Y;

        s.goldenSpanDeg = GOLDEN_SPAN;
        s.goldenCoverage = PEAK_COVERAGE;
        s.eveningCap = EVENING_CAP;
        s.afterglow = new float[] {AFTERGLOW[0] * AFTERGLOW_STRENGTH, AFTERGLOW[1] * AFTERGLOW_STRENGTH,
                AFTERGLOW[2] * AFTERGLOW_STRENGTH};
        // From just before the sun sets to nautical twilight; slowly from 10° up, so the red does not bloom at once.
        s.afterglowWindow = Window.of(-14f, -5f, -2f, 10f);
        s.shadowRise = SHADOW_RISE;
        s.shadowMaxDeg = SHADOW_MAX;
        // Once the sun is down, until the dark sky swallows it.
        s.twilightBand = Window.of(0f, -1.5f, -8f, -16f);
        // The hand-painted sky grows in with the golden hour, is the whole sky through the sunset and the blue hour,
        // and hands it back to the physical night.
        s.painted = Window.of(22f, 12f, BLUE_HOUR_END, NAUTICAL);
        s.aerosolDusk = AEROSOL_DUSK;
        s.aerosolDawn = AEROSOL_DAWN;
        s.aerosolFullX = AEROSOL_FULL_X;
        return s;
    }

    private static SkyTrack ramp(float[] night, float[] nautical, float[] civil, float[] day,
                                 float[] highSun) {
        return SkyTrack.of(
                SkyTrack.key(ASTRONOMICAL, night[0], night[1], night[2], SkyTrack.Ease.LINEAR),
                SkyTrack.key(NAUTICAL, nautical[0], nautical[1], nautical[2], SkyTrack.Ease.SMOOTH),
                SkyTrack.key(CIVIL, civil[0], civil[1], civil[2], SkyTrack.Ease.SMOOTH),
                SkyTrack.key(DAY, day[0], day[1], day[2], SkyTrack.Ease.SMOOTH),
                SkyTrack.key(HIGH_SUN, highSun[0], highSun[1], highSun[2], SkyTrack.Ease.SMOOTH));
    }

    /** The engine's sky model on Stonebreak's values. */
    static final SkyModel MODEL = new SkyModel(settings());

    /** The last answer: every pass asks each frame. */
    private record Moment(long ticks, SkyState sky) {
    }

    private static volatile Moment last;

    /** The sky at {@code time}'s moment. */
    public static SkyState of(TimeOfDay time) {
        long ticks = time.getTotalTicks();
        Moment m = last;
        if (m == null || m.ticks() != ticks) {
            m = new Moment(ticks, MODEL.at(time.sky()));
            last = m;
        }
        return m.sky();
    }

    /** Rec. 601-ish weights, as the weather code measures brightness. */
    public static float luminance(Vector3f c) {
        return 0.3f * c.x + 0.55f * c.y + 0.15f * c.z;
    }

    /** How far daylight pales the horizon. */
    private static final float PALE_HORIZON = 0.8f;

    /**
     * The sky at the horizon as it is drawn, into {@code dest}: by day the air there is paler than {@code clearSkyColor},
     * the palette's, save in the golden hour, when the painted sky stands in for the physical one. Whatever fades into the distance (land, water, cloud) must fade toward this, or what has gone
     * entirely still stands before the sky as a silhouette.
     */
    public static Vector3f drawnHorizon(SkyState sky, Vector3f clearSkyColor, Vector3f dest) {
        float bright = Math.max(clearSkyColor.x, Math.max(clearSkyColor.y, clearSkyColor.z));
        return dest.set(clearSkyColor).lerp(new Vector3f(0.92f, 0.96f, 1f).mul(bright),
                PALE_HORIZON * (sky != null ? sky.daylight() * (1f - sky.painted()) : 1f));
    }
}
