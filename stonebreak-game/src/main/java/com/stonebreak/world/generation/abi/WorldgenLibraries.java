package com.stonebreak.world.generation.abi;

import com.openmason.engine.cenda.NativeLibraryLocator;

import java.util.List;

/** Where the game's own native libraries are; the generated bindings beside this class open them ({@code bindings.txt}). */
public final class WorldgenLibraries {

    /** {@code libstonebreak_worldgen}: the world generator. */
    public static final NativeLibraryLocator.Spec WORLDGEN = new NativeLibraryLocator.Spec(
        "stonebreak_worldgen", "stonebreak.worldgen.path", "STONEBREAK_WORLDGEN_PATH",
        List.of(
            "stonebreak-game/native/build/release/",
            "stonebreak-game/native/build/debug/",
            "native/build/release/",
            "native/build/debug/",
            "../stonebreak-game/native/build/release/",
            "../stonebreak-game/native/build/debug/"),
        resource -> WorldgenLibraries.class.getResourceAsStream("/" + resource));

    /** {@code libstonebreak_terrain}: the terrain model's tile pipeline. */
    public static final NativeLibraryLocator.Spec TERRAIN = new NativeLibraryLocator.Spec(
        "stonebreak_terrain", "stonebreak.terrain.path", "STONEBREAK_TERRAIN_PATH",
        List.of(
            "stonebreak-game/native/build/release/src/terrain/",
            "stonebreak-game/native/build/agent-terrain/src/terrain/",
            "native/build/release/src/terrain/",
            "../stonebreak-game/native/build/release/src/terrain/"),
        resource -> WorldgenLibraries.class.getResourceAsStream("/" + resource));

    private WorldgenLibraries() {
    }
}
