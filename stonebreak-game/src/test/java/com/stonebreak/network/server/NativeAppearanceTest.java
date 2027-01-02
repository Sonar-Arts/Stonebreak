package com.stonebreak.network.server;

import org.junit.jupiter.api.Tag;

import java.nio.file.Path;

/** Looks on the native server: taken, refused, told to the others, saved. */
@Tag("data")
class NativeAppearanceTest extends AppearanceReplicationTest {

    @Override
    RunningServer boot(Path home, String world, RunningServer.Limits limits) throws Exception {
        return NativeServer.boot(home, world, limits);
    }

    @Override
    void aSaveWithoutALookReadsNoLook() {
        // no server in it
    }
}
