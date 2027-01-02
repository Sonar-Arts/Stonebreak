package com.stonebreak.network.server;

import com.stonebreak.network.ProtocolVersion;
import com.openmason.engine.net.PacketBuffer;
import com.stonebreak.network.packet.handshake.HandshakeC2S;
import com.stonebreak.network.packet.handshake.KeepAliveC2S;
import com.stonebreak.network.packet.handshake.KickS2C;
import com.stonebreak.network.packet.handshake.NeedsCharacterCreationS2C;
import com.stonebreak.network.packet.handshake.WelcomeS2C;
import com.stonebreak.network.packet.player.PlayerJoinS2C;
import com.stonebreak.network.packet.player.PlayerLeaveS2C;
import com.stonebreak.network.packet.world.CubeDataS2C;
import com.stonebreak.world.save.repository.PlayerSaveNames;
import com.stonebreak.world.save.serialization.JsonPlayerSerializer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Issue #347: two real TCP clients against a real {@link IntegratedServer} through the session's
 * edges — a disconnect while chunks stream, the host quitting, a rejoin over a live session, the
 * silence timeout and a socket that never handshakes. Every test boots its own server.
 */
@Tag("integration")
@Timeout(value = 90, unit = TimeUnit.SECONDS)
class SessionLifecycleIntegrationTest {

    @TempDir
    Path home;

    @BeforeEach
    void isolated() {
        assumeTrue(ServerHarness.isolatedHomeAvailable(), "worlds would land in XDG_DATA_HOME");
    }

    /** The server it is played on; the native one in {@link NativeSessionLifecycleTest}. */
    RunningServer boot(Path home, String world, RunningServer.Limits limits) throws Exception {
        return ServerHarness.boot(home, world, limits);
    }

    RunningServer boot(Path home, String world) throws Exception {
        return boot(home, world, RunningServer.Limits.USUAL);
    }

    private static int idOf(String name) {
        return ServerWorldContext.stablePlayerIdFor(name);
    }

    @Test
    void twoPlayersSeeEachOtherJoin() throws Exception {
        try (RunningServer server = boot(home, "two-347");
             HarnessClient ann = HarnessClient.join(server, "Ann");
             HarnessClient ben = HarnessClient.join(server, "Ben")) {
            assertTrue(ann.await(PlayerJoinS2C.class, j -> j.playerId() == idOf("Ben"), HarnessClient.PROMPT)
                    .isPresent(), "the one already in hears of the newcomer");
            assertTrue(ben.await(PlayerJoinS2C.class, j -> j.playerId() == idOf("Ann"), HarnessClient.PROMPT)
                    .isPresent(), "the newcomer gets the roster");
            assertEquals(2, server.roster().size());
        }
    }

    @Test
    void aDisconnectWhileChunksStreamLeavesTheServerHealthyAndThePlayerSaved() throws Exception {
        try (RunningServer server = boot(home, "stream-347");
             HarnessClient ben = HarnessClient.join(server, "Ben")) {
            HarnessClient ann = HarnessClient.join(server, "Ann");
            ann.reportAtSpawn();
            ann.requestCubesAroundSpawn(2, 1);
            assertTrue(ann.await(CubeDataS2C.class, HarnessClient.PROMPT).isPresent(), "streaming started");

            ann.close(); // drops the socket mid-stream, no DisconnectC2S

            assertTrue(ben.await(PlayerLeaveS2C.class, l -> l.playerId() == idOf("Ann"), HarnessClient.PROMPT)
                    .isPresent(), "the others are told");
            assertTrue(ServerHarness.await(() -> !server.has("Ann"), HarnessClient.PROMPT));
            assertTrue(ServerHarness.await(() -> saved(server, "Ann"), HarnessClient.PROMPT),
                    "the leaver's record was persisted");
            assertNull(server.failure(), "no tick failed while the stream was cut");
            assertTrue(ben.isConnected());
        }
    }

    @Test
    void theHostQuittingClosesEveryClientAndPersistsTheirPlayers() throws Exception {
        HarnessClient ann;
        HarnessClient ben;
        try (RunningServer server = boot(home, "quit-347")) {
            ann = HarnessClient.join(server, "Ann");
            ben = HarnessClient.join(server, "Ben");
        } // the host quits: shutdown persists the connected players and closes the listener
        try {
            assertTrue(ann.awaitDisconnect(HarnessClient.PROMPT));
            assertTrue(ben.awaitDisconnect(HarnessClient.PROMPT));
        } finally {
            ann.close();
            ben.close();
        }

        try (RunningServer again = boot(home, "quit-347");
             HarnessClient back = HarnessClient.connect(again)) {
            back.send(new HandshakeC2S(ProtocolVersion.CURRENT, "Ann", "", PacketBuffer.blobMethods()));
            assertTrue(back.await(WelcomeS2C.class, HarnessClient.PROMPT).isPresent());
            assertTrue(back.received(NeedsCharacterCreationS2C.class).isEmpty(),
                    "the saved character came back — no new one was asked for");
        }
    }

    @Test
    void aRejoinPresentingTheSecretTakesTheLiveSessionOver() throws Exception {
        try (RunningServer server = boot(home, "rejoin-347");
             HarnessClient watcher = HarnessClient.join(server, "Ben");
             HarnessClient old = HarnessClient.join(server, "Ann")) {
            String secret = old.await(WelcomeS2C.class, HarnessClient.PROMPT).orElseThrow().clientSecret();

            try (HarnessClient fresh = HarnessClient.join(server, "Ann", secret)) {
                KickS2C kick = old.await(KickS2C.class, HarnessClient.PROMPT).orElseThrow();
                assertEquals("You logged in from another location.", kick.reason());
                assertTrue(old.awaitDisconnect(HarnessClient.PROMPT));
                assertTrue(fresh.isConnected());
                assertTrue(fresh.received(NeedsCharacterCreationS2C.class).isEmpty(),
                        "the new session continues the live record");
                assertEquals(2, server.roster().size(), "one Ann, one Ben");
                assertTrue(watcher.await(PlayerLeaveS2C.class, l -> l.playerId() == idOf("Ann"),
                        HarnessClient.PROMPT).isPresent(), "the others drop the stale figure");
            }
        }
    }

    @Test
    @Tag("slow")
    void aSilentClientIsKickedWhileAChattyOneStays() throws Exception {
        try (RunningServer server = boot(home, "silence-347",
                RunningServer.Limits.USUAL.silence(1, 20));
             HarnessClient quiet = HarnessClient.join(server, "Quiet");
             HarnessClient chatty = HarnessClient.join(server, "Chatty")) {
            long until = System.nanoTime() + Duration.ofSeconds(5).toNanos();
            while (System.nanoTime() < until && quiet.isConnected()) {
                chatty.send(new KeepAliveC2S(0L)); // any inbound packet counts as a sign of life
                Thread.sleep(200);
            }

            assertTrue(quiet.awaitDisconnect(Duration.ofSeconds(5)), "the silent peer timed out");
            assertTrue(chatty.isConnected(), "the live peer stays");
            assertFalse(server.has("Quiet"));
            assertTrue(server.has("Chatty"));
        }
    }

    @Test
    @Tag("slow")
    void aSocketThatNeverHandshakesIsClosed() throws Exception {
        try (RunningServer server = boot(home, "admission-347",
                RunningServer.Limits.USUAL.admission(500));
             HarnessClient stranger = HarnessClient.connect(server)) {
            assertTrue(stranger.awaitDisconnect(Duration.ofSeconds(5)), "closed at the admission deadline");
            assertEquals(0, server.roster().size());
            assertFalse(stranger.isConnected());
        }
    }

    /** A whole record of {@code name} is on the disk. */
    private static boolean saved(RunningServer server, String name) {
        try {
            byte[] record = Files.readAllBytes(server.folder().resolve("players").resolve(PlayerSaveNames.stem(name) + ".json"));
            return new JsonPlayerSerializer().deserialize(record) != null;
        } catch (Exception e) {
            return false;
        }
    }
}
