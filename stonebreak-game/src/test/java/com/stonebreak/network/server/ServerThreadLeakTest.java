package com.stonebreak.network.server;

import com.openmason.engine.net.NetAddress;
import com.openmason.engine.net.NetworkClient;
import com.openmason.engine.net.PacketBuffer;
import com.stonebreak.network.ProtocolVersion;
import com.stonebreak.network.StonebreakProtocol;
import com.stonebreak.network.packet.handshake.HandshakeC2S;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Issue #347: starting and stopping servers, joining, being refused and failing to connect leave
 * no threads behind, the engine's socket threads included (they may take two seconds to send what is left).
 */
@Tag("integration")
@Tag("slow")
@Timeout(value = 180, unit = TimeUnit.SECONDS)
class ServerThreadLeakTest {

    private static final int CYCLES = 5;

    private static final Path TASKS = Path.of("/proc/self/task");

    @TempDir
    Path home;

    /** The engine's socket threads that are alive, by the name it gives them. */
    private static long socketThreads() {
        try (var tasks = Files.list(TASKS)) {
            return tasks.filter(ServerThreadLeakTest::isSocketThread).count();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static boolean isSocketThread(Path task) {
        try {
            return Files.readString(task.resolve("comm")).strip().equals("mason-net");
        } catch (IOException gone) {
            return false; // it ended while we looked
        }
    }

    private static int unusedPort() throws Exception {
        try (ServerSocket probe = new ServerSocket(0)) {
            return probe.getLocalPort();
        }
    }

    @Test
    void serversJoinsRefusalsAndFailedConnectsLeaveNoEventLoopsBehind() throws Exception {
        assumeTrue(ServerHarness.isolatedHomeAvailable(), "worlds would land in XDG_DATA_HOME");
        assumeTrue(Files.isDirectory(TASKS), "Linux lists a process's threads");
        long before = socketThreads();

        for (int cycle = 0; cycle < CYCLES; cycle++) {
            try (ServerHarness server = ServerHarness.boot(home, "leak-347");
                 HarnessClient joined = HarnessClient.join(server, "Leak" + cycle);
                 HarnessClient refused = HarnessClient.connect(server)) {
                refused.send(new HandshakeC2S(ProtocolVersion.CURRENT - 1, "Old" + cycle, "",
                        PacketBuffer.blobMethods()));
                assertTrue(refused.awaitDisconnect(HarnessClient.PROMPT), "the old client was kicked");
                assertTrue(joined.isConnected());
                assertTrue(socketThreads() >= before + 2, "the server's and the client's are counted");
            }
            // A join that never connects: nothing listens on the port.
            NetworkClient failed = new NetworkClient(StonebreakProtocol.registry());
            int port = unusedPort();
            assertThrows(Exception.class, () -> failed.connect(NetAddress.tcp("127.0.0.1", port)));
            failed.shutdown();
        }

        boolean settled = ServerHarness.await(() -> socketThreads() <= before, Duration.ofSeconds(60));
        assertTrue(settled, "threads still alive: " + socketThreads() + " (started with " + before + ")");
    }
}
