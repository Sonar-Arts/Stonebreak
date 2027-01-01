package com.stonebreak.frozen;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit.
 */
public final class FrozenShadeNight {

    /** Sun height (sin of elevation) at which the fog starts to form... */
    public static final float FORM_SUN_Y = 0.03f;
    /** ...and at which it is fully formed. */
    public static final float FULL_SUN_Y = -0.15f;

    private FrozenShadeNight() {}

    /**
     * How formed the fog is with the sun at height {@code sunY} (sin of its elevation):
     * 0 by day, rising to 1 as the sun sinks below the horizon, and back at dawn.
     */
    public static float fogStrength(float sunY) {
        float t = Math.max(0f, Math.min(1f, (FORM_SUN_Y - sunY) / (FORM_SUN_Y - FULL_SUN_Y)));
        return t * t * (3f - 2f * t);
    }

    /** {@link #fogStrength(float)} for the sun of {@code time}. */
    public static float fogStrength(FrozenTimeOfDay time) {
        return time == null ? 0f : fogStrength(time.getSunDirection().y);
    }
}
