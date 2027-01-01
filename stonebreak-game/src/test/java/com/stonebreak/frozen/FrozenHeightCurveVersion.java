package com.stonebreak.frozen;

/** The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit. */
public enum FrozenHeightCurveVersion {

    /** The original curve: the deep-ocean rate runs right up to the shore (coastal seas 2-5 blocks deep at 1:4) and
     *  the sea bed is clamped at -4 km. Worlds saved before 2026-11-19 (no {@code heightCurve} in world.json). */
    V1(1),
    /** 2026-11-19: a shelf band (finer metres per block from the shore down to ~-200 m: coastal seas tens of blocks
     *  deep with a visible floor), and the sea bed reaches the trenches. */
    V2(2);

    /** The curve of worlds saved without one (older saves). */
    public static final FrozenHeightCurveVersion LEGACY = V1;
    /** The curve new worlds get. */
    public static final FrozenHeightCurveVersion CURRENT = V2;

    private final int number;

    FrozenHeightCurveVersion(int number) {
        this.number = number;
    }

    /** The persisted / handshake number ({@code WorldConfig.curve_version}): 1, 2, ... */
    public int number() {
        return number;
    }

    /** {@code version}, or {@link #CURRENT} when null (callers that build a new terrain: previews, new worlds). */
    public static FrozenHeightCurveVersion orCurrent(FrozenHeightCurveVersion version) {
        return version == null ? CURRENT : version;
    }

    /** The version numbered {@code number}; null for an unknown number. */
    public static FrozenHeightCurveVersion of(int number) {
        for (FrozenHeightCurveVersion v : values()) {
            if (v.number == number) {
                return v;
            }
        }
        return null;
    }

    /**
     * A persisted value: the number ({@code 2}) or the constant name ({@code V2}); {@code fallback} when missing or
     * unrecognised (a save written before the field existed reads as {@link #LEGACY}).
     */
    public static FrozenHeightCurveVersion parse(String text, FrozenHeightCurveVersion fallback) {
        if (text == null || text.isBlank()) {
            return fallback;
        }
        String t = text.trim();
        try {
            FrozenHeightCurveVersion v = of(Integer.parseInt(t));
            return v != null ? v : fallback;
        } catch (NumberFormatException e) {
            for (FrozenHeightCurveVersion v : values()) {
                if (v.name().equalsIgnoreCase(t)) {
                    return v;
                }
            }
            return fallback;
        }
    }
}
