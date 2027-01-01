package com.stonebreak.world.generation;

import com.stonebreak.abi.GenerationAbi;
import com.stonebreak.abi.Scratch;

/**
 * Which terrain generator a world uses. Chosen once, in the terrain mapper, and persisted
 * with the world (see {@code WorldData#getGeneratorType}).
 */
public enum TerrainGeneratorType {

    /** The noise generator: local, instant, the default. */
    STANDARD("Standard Generation"),

    /**
     * Experimental: terrain from DaedalusTGM-Exp, served by TGMPipe
     * ({@code Models/}). Building one starts TGMPipe if it is not already running. The constant keeps Heracles' name: it is what world.json
     * and the handshake carry.
     */
    DIFFUSION("DaedalusTGM-Exp");

    private final String displayName;

    TerrainGeneratorType(String displayName) {
        this.displayName = displayName;
    }

    public String displayName() {
        return displayName;
    }

    /**
     * True when making such a world's terrain starts (and blocks on) the terrain model — TGMPipe for
     * DaedalusTGM-Exp. Anything that should stay cheap, like the main menu's backdrop, must not
     * build such a generator until the player asks for the world.
     */
    public boolean needsModelService() {
        return this == DIFFUSION;
    }

    /** Parses a persisted or networked name; anything unrecognised falls back to {@code fallback}. */
    public static TerrainGeneratorType parse(String name, TerrainGeneratorType fallback) {
        try (Scratch s = Scratch.open()) {
            int type = GenerationAbi.sbg_terrain_type_parse(s.of(name));
            return type < 0 ? fallback : values()[type];
        }
    }
}
