package com.stonebreak.frozen;

import com.openmason.engine.atmosphere.CelestialState;
import com.openmason.engine.atmosphere.MasonAtmosphere;
import org.joml.Vector3f;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit.
 */
public final class FrozenMoonCycle {

    /** Days from one new moon to the next. Real: 29.53; shortened so players see it turn. */
    public static final int CYCLE_DAYS = FrozenTimeOfDay.MOON_CYCLE_DAYS;

    private static final String[] NAMES = {
            "New Moon", "Waxing Crescent", "First Quarter", "Waxing Gibbous",
            "Full Moon", "Waning Gibbous", "Last Quarter", "Waning Crescent"};

    private FrozenMoonCycle() {}

    /** Phase in [0, 1): 0 = new, 0.25 = first quarter, 0.5 = full, 0.75 = last quarter. */
    public static float phase(long day, long ticks) {
        return FrozenTimeOfDay.celestial().moonPhase(day, ticks);
    }

    public static float phase(FrozenTimeOfDay time) {
        return time.sky().moonPhase();
    }

    /** Angle between sun and moon as seen from the ground, radians in [0, 2π). */
    public static float elongation(float phase) {
        return MasonAtmosphere.moonElongation(phase);
    }

    /** Share of the disc that is sunlit, 0 (new) to 1 (full). */
    public static float illuminatedFraction(float phase) {
        return MasonAtmosphere.moonIlluminated(phase);
    }

    /** The moon's light relative to a full moon (1), from the observed phase curve. */
    public static float relativeBrightness(float phase) {
        return MasonAtmosphere.moonBrightness(phase);
    }

    /**
     * Direction to the moon: the sun turned back along the sky's daily wheel by the
     * elongation. A rotation, so the angle to the sun is the elongation itself and
     * crescents really do hang beside the sun.
     */
    public static Vector3f direction(FrozenTimeOfDay time) {
        // A positive turn about the pole carries the sun forward; the moon is turned back.
        CelestialState sky = time.sky();
        return new Vector3f(sky.moonX(), sky.moonY(), sky.moonZ());
    }

    /** "Waxing Gibbous" and the like: the name of the nearest of the eight phases. */
    public static String phaseName(float phase) {
        int i = Math.floorMod(Math.round(phase * NAMES.length), NAMES.length);
        return NAMES[i];
    }
}
