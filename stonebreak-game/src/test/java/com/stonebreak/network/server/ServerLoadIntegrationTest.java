package com.stonebreak.network.server;

import com.stonebreak.network.packet.handshake.KeepAliveC2S;
import com.stonebreak.network.packet.player.PlayerLeaveS2C;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Issue #347: abuse at the real server's edge. A packet flood is cut off by the inbound limit
 * (the flooder kicked, everyone else unaffected), and a client that stops reading is closed once
 * the server has queued more for it than the outbound cap — the server never buffers without bound.
 */
@Tag("integration")
@Timeout(value = 90, unit = TimeUnit.SECONDS)
class ServerLoadIntegrationTest {

    @TempDir
    Path home;

    @BeforeEach
    void isolated() {
        assumeTrue(ServerHarness.isolatedHomeAvailable(), "worlds would land in XDG_DATA_HOME");
    }

    /** The server it is played on; the native one in {@link NativeServerLoadTest}. */
    RunningServer boot(Path home, String world, RunningServer.Limits limits) throws Exception {
        return ServerHarness.boot(home, world, limits);
    }

    RunningServer boot(Path home, String world) throws Exception {
        return boot(home, world, RunningServer.Limits.USUAL);
    }

    @Test
    void aPacketFloodIsCutOffAndOnlyTheFlooderIsDropped() throws Exception {
        try (RunningServer server = boot(home, "flood-347");
             HarnessClient bystander = HarnessClient.join(server, "Calm");
             HarnessClient flooder = HarnessClient.join(server, "Flood")) {
            for (int i = 0; i < 20_000 && flooder.isConnected(); i++) {
                flooder.send(new KeepAliveC2S(i)); // far past 600 packets/s with a 2400 burst
            }

            // Only the close is asserted: the server sends a KickS2C first, but it closes with the
            // flood still unread in its receive buffer, so TCP resets the connection — and a reset
            // discards what the flooder had not read yet, the kick included.
            assertTrue(flooder.awaitDisconnect(HarnessClient.PROMPT), "the flooder was closed");
            assertTrue(bystander.await(PlayerLeaveS2C.class,
                    l -> l.playerId() == ServerWorldContext.stablePlayerIdFor("Flood"), HarnessClient.PROMPT)
                    .isPresent());
            assertTrue(bystander.isConnected(), "the flood cost the bystander nothing");
            assertFalse(server.has("Flood"));
            assertNull(server.failure());
        }
    }

    @Test
    void aClientThatNeverReadsIsClosedPastTheOutboundCap() throws Exception {
        long cap = 64 * 1024;
        try (RunningServer server = boot(home, "noread-347",
                RunningServer.Limits.USUAL.outbound(cap));
             HarnessClient stuck = HarnessClient.join(server, "Stuck")) {
            stuck.stopReading(); // stops reading, keeps the socket
            String line = "x".repeat(200);

            // Far more than the socket buffers on both ends can hold: what is left queues on the
            // server until the cap closes the connection.
            for (int round = 0; round < 40 && server.has("Stuck"); round++) {
                server.say(line, 2_000);
            }

            assertTrue(ServerHarness.await(() -> !server.has("Stuck"), HarnessClient.PROMPT),
                    "the connection was closed, and it left the roster like any disconnect");
            assertNull(server.failure());
        }
    }
}
