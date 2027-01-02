package com.stonebreak.network.server;

import org.junit.jupiter.api.Tag;

import java.nio.file.Path;

/** Coming, going, falling silent and coming back on the native server. */
@Tag("data")
class NativeSessionLifecycleTest extends SessionLifecycleIntegrationTest {

    @Override
    RunningServer boot(Path home, String world, RunningServer.Limits limits) throws Exception {
        return NativeServer.boot(home, world, limits);
    }
}
