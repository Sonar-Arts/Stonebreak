package com.stonebreak.network.server;

import org.junit.jupiter.api.Tag;

import java.nio.file.Path;

/** Who leaves the native server finds his things again. */
@Tag("data")
class NativePlayerPersistenceTest extends PlayerPersistenceOrderTest {

    @Override
    RunningServer boot(Path home, String world, RunningServer.Limits limits) throws Exception {
        return NativeServer.boot(home, world, limits);
    }

    @Override
    void interleavedSavesAndLoadsOfOnePlayerHappenInOrder() {
        // the Java service alone; no server in it
    }
}
