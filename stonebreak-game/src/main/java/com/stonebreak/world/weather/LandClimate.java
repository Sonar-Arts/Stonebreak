package com.stonebreak.world.weather;

import com.stonebreak.world.generation.biomes.BiomeType;

/**
 * What a stretch of land gives the air over it, for the weather ({@code Land} in native/src/weather/air.hpp).
 *
 * @param heat      -1 ice .. 0 meadow .. 1 desert
 * @param moisture  -1 desert .. 0 meadow .. 1 open water
 * @param swing     0..1: how far the day heats it and the night cools it
 */
public record LandClimate(float heat, float moisture, float swing) {

    public static LandClimate of(BiomeType biome) {
        return switch (biome) {
            case PLAINS, MEADOW -> new LandClimate(0f, 0f, 0.7f);
            case DESERT -> new LandClimate(0.9f, -0.9f, 1f);
            case RED_SAND_DESERT, BADLANDS -> new LandClimate(0.8f, -0.8f, 1f);
            case SHADE -> new LandClimate(0.1f, -0.3f, 0.6f);
            case SWAMP -> new LandClimate(0.3f, 0.8f, 0.6f);
            case OCEAN -> new LandClimate(0f, 0.7f, 0.1f);
            case BEACH -> new LandClimate(0.1f, 0.4f, 0.4f);
            case TAIGA -> new LandClimate(-0.3f, 0.2f, 0.5f);
            case STONY_PEAKS -> new LandClimate(-0.4f, -0.1f, 0.7f);
            case TUNDRA -> new LandClimate(-0.6f, -0.2f, 0.4f);
            case SNOWY_PLAINS -> new LandClimate(-0.7f, -0.1f, 0.3f);
            case ICE_FIELDS -> new LandClimate(-0.9f, -0.3f, 0.2f);
        };
    }

    /** The mean of {@code biomes}' climates. */
    static LandClimate mean(BiomeType[] biomes) {
        float heat = 0f, moisture = 0f, swing = 0f;
        for (BiomeType biome : biomes) {
            LandClimate c = of(biome);
            heat += c.heat;
            moisture += c.moisture;
            swing += c.swing;
        }
        return new LandClimate(heat / biomes.length, moisture / biomes.length, swing / biomes.length);
    }
}
