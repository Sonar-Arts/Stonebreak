package com.stonebreak.frozen;

import java.util.Locale;

/** The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit. */
public enum FrozenClimateLayout {

    /** Banded climate belts (the service default). */
    BELTS("belts", "Belts"),
    /** Patchwork climate zones. */
    ZONES("zones", "Zones"),
    /** Climate by latitude (cold towards the poles). */
    LATITUDE("latitude", "Latitude");

    /** The layout new worlds and old saves (no {@code climateLayout} in world.json) get. */
    public static final FrozenClimateLayout DEFAULT = BELTS;

    private final String value;
    private final String label;

    FrozenClimateLayout(String value, String label) {
        this.value = value;
        this.label = label;
    }

    /** The service's spelling ({@code WorldConfig.climate_layout}): {@code belts}, {@code zones}, {@code latitude}. */
    public String value() {
        return value;
    }

    /** The name menus and logs show. */
    public String label() {
        return label;
    }

    /** {@code layout}, or {@link #DEFAULT} when null. */
    public static FrozenClimateLayout orDefault(FrozenClimateLayout layout) {
        return layout == null ? DEFAULT : layout;
    }

    /**
     * The service value ({@code zones}), the label or the constant name, any case; null for anything else (including
     * null/blank).
     */
    public static FrozenClimateLayout parse(String text) {
        if (text == null) {
            return null;
        }
        String t = text.trim().toLowerCase(Locale.ROOT);
        if (t.isEmpty()) {
            return null;
        }
        for (FrozenClimateLayout l : values()) {
            if (l.value.equals(t) || l.label.toLowerCase(Locale.ROOT).equals(t)
                    || l.name().toLowerCase(Locale.ROOT).equals(t)) {
                return l;
            }
        }
        return null;
    }

    /** {@link #parse}, falling back to {@code fallback} when unrecognised. */
    public static FrozenClimateLayout parse(String text, FrozenClimateLayout fallback) {
        FrozenClimateLayout l = parse(text);
        return l != null ? l : fallback;
    }

    /** The layout after {@code layout}, wrapping (for a single cycling control). */
    public static FrozenClimateLayout next(FrozenClimateLayout layout) {
        FrozenClimateLayout[] all = values();
        return all[(orDefault(layout).ordinal() + 1) % all.length];
    }
}
