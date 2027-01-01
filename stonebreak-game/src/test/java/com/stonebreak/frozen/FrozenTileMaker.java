package com.stonebreak.frozen;

import java.nio.file.Path;
import java.util.Map;

/**
 * Stands where {@code tgmpipe.NativeTerrain} stood, the binding of libstonebreak_terrain: the same methods, over tiles a test makes up.
 */
public abstract class FrozenTileMaker implements AutoCloseable {

    public record Tile(int rows, int cols, short[][] planes, Map<String, byte[]> surface) {
    }

    @FunctionalInterface
    public interface Opener {
        FrozenTileMaker open(Path engine, Path folder, int device, Path kernels, Path nvrtc, long hostCache, long poolKeep);
    }

    public static volatile String unavailable;
    public static volatile Path library = Path.of("/lib/terrain.so");
    public static volatile Opener opener;

    static String unavailableReason() {
        return unavailable;
    }

    static Path libraryPath() {
        return library;
    }

    static FrozenTileMaker open(Path engine, Path folder, int device, Path kernels, Path nvrtc, long hostCache, long poolKeep) {
        return opener.open(engine, folder, device, kernels, nvrtc, hostCache, poolKeep);
    }

    public abstract int lanes();

    public abstract int setLanes(int n);

    public abstract String info();

    public abstract void warmup();

    public abstract void setWorld(int index, String json);

    public abstract Tile tile(int lane, int world, long seed, int tileX, int tileZ, int lod);

    public abstract String stats();

    public abstract void release();

    public abstract void trim();

    @Override
    public abstract void close();
}
