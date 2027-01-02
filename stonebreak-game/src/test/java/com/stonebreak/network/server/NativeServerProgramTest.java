package com.stonebreak.network.server;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The native server as a program: it ends when it is told to, with everything saved, and opens the same world again. */
@Tag("integration")
@Tag("data")
@Timeout(value = 120, unit = TimeUnit.SECONDS)
class NativeServerProgramTest {

    @TempDir
    Path home;

    @Test
    void itEndsOnStopWhileItsConsoleStaysOpen() throws Exception {
        NativeServer server = NativeServer.boot(home, "stop");
        assertEquals(0, server.endByCommand());
        assertTrue(Files.isRegularFile(server.folder().resolve("metadata.json")));
    }

    @Test
    void itEndsOnASignalAndOpensTheWorldAgain() throws Exception {
        NativeServer server = NativeServer.boot(home, "signal");
        server.setTime(123_456);
        try (HarnessClient ann = HarnessClient.join(server, "Ann")) {
            assertEquals(0, server.endBySignal());
            assertTrue(ann.awaitDisconnect(HarnessClient.PROMPT));
        }
        try (NativeServer again = NativeServer.boot(home, "signal")) {
            long time = again.time();
            assertTrue(time >= 123_456 && time < 130_000, "the clock went on from where it was: " + time);
        }
    }
}
