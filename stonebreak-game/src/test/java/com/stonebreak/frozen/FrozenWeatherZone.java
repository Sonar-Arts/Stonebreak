package com.stonebreak.frozen;

import java.util.ArrayList;
import java.util.List;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit.
 */
public record FrozenWeatherZone(double x, double z, float radius, FrozenWeatherMode mode) {

    /** Radius a zone placed by {@code /weather <mode>} gets, blocks. */
    public static final float DEFAULT_RADIUS = 1500f;
    /** Share of the radius the zone fades out over. */
    public static final float EDGE_FRACTION = 1f / 3f;

    /** How much of this zone's weather a world column sees: 1 inside, 0 outside, smooth between. */
    public float weight(double worldX, double worldZ) {
        double dx = worldX - x, dz = worldZ - z;
        float d = (float) Math.sqrt(dx * dx + dz * dz);
        return 1f - FrozenCloudField.smoothstep(radius * (1f - EDGE_FRACTION), radius, d);
    }

    /** Zones as one save-file string, {@code "x,z,radius,MODE;..."}; see {@link #parseAll}. */
    public static String formatAll(List<FrozenWeatherZone> zones) {
        StringBuilder sb = new StringBuilder();
        for (FrozenWeatherZone z : zones) {
            if (!sb.isEmpty()) sb.append(';');
            sb.append(z.x).append(',').append(z.z).append(',').append(z.radius).append(',').append(z.mode.name());
        }
        return sb.toString();
    }

    /** Reads {@link #formatAll}'s string; null, blank and malformed entries give no zone. */
    public static List<FrozenWeatherZone> parseAll(String text) {
        if (text == null || text.isBlank()) return List.of();
        List<FrozenWeatherZone> out = new ArrayList<>();
        for (String entry : text.split(";")) {
            String[] f = entry.split(",");
            if (f.length != 4) continue;
            try {
                FrozenWeatherMode mode = FrozenWeatherMode.parse(f[3]);
                if (mode == null || mode == FrozenWeatherMode.AUTO) continue;
                out.add(new FrozenWeatherZone(Double.parseDouble(f[0]), Double.parseDouble(f[1]),
                        Float.parseFloat(f[2]), mode));
            } catch (NumberFormatException ignored) {
                // a hand-edited entry; drop it
            }
        }
        return List.copyOf(out);
    }

    /** Whether ({@code worldX}, {@code worldZ}) feels this zone at all. */
    public boolean covers(double worldX, double worldZ) {
        return weight(worldX, worldZ) > 0f;
    }
}
