package com.stonebreak.network.server;

import org.junit.jupiter.api.Tag;

import java.nio.file.Path;

/** Sleeping on the native server. */
@Tag("data")
class NativeBedSleepTest extends BedSleepIntegrationTest {

    @Override
    RunningServer boot(Path home, String world, RunningServer.Limits limits) throws Exception {
        return NativeServer.boot(home, world, limits);
    }

    @Override
    void theShippedBedIsAWalkThroughFacingBlock() {
        // no server in it
    }
}
