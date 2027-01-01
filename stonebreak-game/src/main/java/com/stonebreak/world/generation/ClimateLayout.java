package com.stonebreak.world.generation;

import com.stonebreak.abi.GenerationAbi;
import com.stonebreak.abi.Scratch;

/**
 * How a DaedalusTGM-Exp (EXP-2) world lays out its climate: chosen once at world creation and saved with the world
 * ({@code WorldData#getClimateLayout}), part of its identity like the seed and the terrain scale. Each layout is its
 * own world in the TGMPipe handshake (see {@code TerrainScale#worldIndex}), so tiles and every cache built from them
 * are kept apart per layout. Standard (noise) worlds carry the value but ignore it. Names are libstonebreak's.
 */
public enum ClimateLayout {

    /** Banded climate belts. */
    BELTS,
    /** Patchwork climate zones. */
    ZONES,
    /** Climate by latitude (cold towards the poles). */
    LATITUDE;

    /** The layout new worlds and old saves (no {@code climateLayout} in world.json) get. */
    public static final ClimateLayout DEFAULT = values()[GenerationAbi.SBG_DEFAULT_CLIMATE_LAYOUT];

    private final String value = name(0);
    private final String label = name(1);

    private String name(int label) {
        try (Scratch s = Scratch.open()) {
            return s.text((out, cap) -> GenerationAbi.sbg_climate_layout_name(ordinal(), label, out, cap));
        }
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
    public static ClimateLayout orDefault(ClimateLayout layout) {
        return layout == null ? DEFAULT : layout;
    }

    /** The service value ({@code zones}) or the label, any case; null for anything else (including null/blank). */
    public static ClimateLayout parse(String text) {
        try (Scratch s = Scratch.open()) {
            int layout = GenerationAbi.sbg_climate_layout_parse(s.of(text));
            return layout < 0 ? null : values()[layout];
        }
    }

    /** {@link #parse}, falling back to {@code fallback} when unrecognised. */
    public static ClimateLayout parse(String text, ClimateLayout fallback) {
        ClimateLayout l = parse(text);
        return l != null ? l : fallback;
    }

    /** The layout after {@code layout}, wrapping (for a single cycling control). */
    public static ClimateLayout next(ClimateLayout layout) {
        ClimateLayout[] all = values();
        return all[(orDefault(layout).ordinal() + 1) % all.length];
    }
}
