package com.stonebreak.network.server;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.network.packet.chat.ChatMessageS2C;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** The other way round: the client in C++ ({@code native/tests/guest}, or what {@code -Dstonebreak.guest.path} names) visits the Java server over TCP. */
@Tag("integration")
@Tag("data")
@Timeout(value = 90, unit = TimeUnit.SECONDS)
class NativeGuestTest {

    @TempDir
    Path home;

    private static Path program() {
        String given = System.getProperty("stonebreak.guest.path");
        String name = "stonebreak-guest" + (System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win") ? ".exe" : "");
        Path program = given != null ? Path.of(given) : Path.of("native/build/release/tests/guest").resolve(name);
        if (given == null && !Files.exists(program)) program = Path.of("stonebreak-game").resolve(program);
        Path found = program;
        assumeTrue(Files.isRegularFile(found), () -> "the client in C++ is not built: " + found.toAbsolutePath());
        return found;
    }

    @Test
    void aClientInCppVisitsTheJavaServer() throws Exception {
        Path program = program(), character = Files.write(home.resolve("character.json"), HarnessClient.creationJson());
        List<String> said = new ArrayList<>();
        try (ServerHarness server = ServerHarness.boot(home, "guest");
             HarnessClient ben = HarnessClient.join(server, "Ben")) {
            Process guest = new ProcessBuilder(program.toString(), Integer.toString(server.port()), "Cee", character.toString(),
                    Integer.toString(BlockType.CHEST.getId())).redirectErrorStream(true).start();
            try (BufferedReader in = new BufferedReader(new InputStreamReader(guest.getInputStream(), StandardCharsets.UTF_8))) {
                for (String line; (line = in.readLine()) != null; ) {
                    said.add(line);
                    if (line.equals("waits")) {
                        assertTrue(server.players().contains("Cee"));
                        server.give("Cee", "stonebreak:chest", 1);
                    }
                }
            } finally {
                guest.destroyForcibly();
            }
            String all = String.join("\n", said);
            assertTrue(guest.waitFor(10, TimeUnit.SECONDS) && guest.exitValue() == 0, all);

            assertTrue(said.getFirst().startsWith("welcome " + ServerWorldContext.stablePlayerIdFor("Cee") + " seed " + RunningServer.SEED + " spawn "), all);
            assertEquals(27, said.stream().filter(l -> l.startsWith("cube ")).count(), all);
            assertTrue(ben.await(ChatMessageS2C.class, m -> m.text().equals("hello from Cee") && m.senderName().equals("Cee"), HarnessClient.PROMPT).isPresent());
            String[] at = said.stream().filter(l -> l.startsWith("placed ")).findFirst().orElseThrow(() -> new AssertionError(all)).split(" ");
            assertEquals(BlockType.CHEST, server.onTick(() -> server.ctx().world().getBlockAt(Long.parseLong(at[1]), Long.parseLong(at[2]), Long.parseLong(at[3]))));
            assertTrue(ServerHarness.await(() -> !server.has("Cee"), HarnessClient.PROMPT), "he left");
            assertNull(server.failure());
        }
    }
}
