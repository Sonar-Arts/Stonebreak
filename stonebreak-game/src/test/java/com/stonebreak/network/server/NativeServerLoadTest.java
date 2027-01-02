package com.stonebreak.network.server;

import org.junit.jupiter.api.Tag;

import java.nio.file.Path;

/** Floods and clients that do not read, on the native server. */
@Tag("data")
class NativeServerLoadTest extends ServerLoadIntegrationTest {

    @Override
    RunningServer boot(Path home, String world, RunningServer.Limits limits) throws Exception {
        return NativeServer.boot(home, world, limits);
    }
}
