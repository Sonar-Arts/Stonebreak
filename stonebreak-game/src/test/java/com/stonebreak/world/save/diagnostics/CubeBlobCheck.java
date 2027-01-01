package com.stonebreak.world.save.diagnostics;

/** Lends {@link CubeStoreCheck#checkBlob} to tests elsewhere. */
public final class CubeBlobCheck {

    private CubeBlobCheck() {
    }

    public static String of(byte[] blob) {
        return CubeStoreCheck.checkBlob(blob);
    }
}
