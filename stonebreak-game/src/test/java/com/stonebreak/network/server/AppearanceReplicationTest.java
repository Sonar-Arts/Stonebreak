package com.stonebreak.network.server;

import com.openmason.engine.cenda.CendaKernels;
import com.stonebreak.network.packet.player.PlayerAppearanceC2S;
import com.stonebreak.network.packet.player.PlayerAppearanceS2C;
import com.stonebreak.network.packet.player.PlayerJoinS2C;
import com.stonebreak.player.appearance.PlayerAppearance;
import com.stonebreak.world.save.model.PlayerData;
import com.stonebreak.world.save.repository.PlayerSaveNames;
import com.stonebreak.world.save.serialization.JsonPlayerSerializer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * #459 acceptance, over a real server and two TCP clients ({@link ServerHarness}): a look client A sets reaches client
 * B when B joins and again when A changes it; a refused look never spreads; the look is saved with the player and
 * comes back on a rejoin; a save from before #459 loads with the defaults and takes the client's offered look once.
 */
@Timeout(value = 90, unit = TimeUnit.SECONDS)
@Tag("integration")
class AppearanceReplicationTest {

    @TempDir
    Path home;

    @BeforeAll
    static void native_() {
        assumeTrue(CendaKernels.isAvailable(), "the look codec is native");
    }

    /** The server it is played on; the native one in {@link NativeAppearanceTest}. */
    RunningServer boot(Path home, String world, RunningServer.Limits limits) throws Exception {
        return ServerHarness.boot(home, world, limits);
    }

    RunningServer boot(Path home, String world) throws Exception {
        return boot(home, world, RunningServer.Limits.USUAL);
    }

    private static byte[] look(String hat, String hair) {
        return PlayerAppearance.defaults().withItem("hat", hat).withItem("hair", hair).toBinary();
    }

    private static PlayerAppearance read(byte[] bytes) {
        return PlayerAppearance.read(bytes);
    }

    @Test
    void aLookSetByOneClientReachesTheOtherAtJoinAndOnChange() throws Exception {
        assumeTrue(ServerHarness.isolatedHomeAvailable(), "worlds would land in XDG_DATA_HOME");
        try (RunningServer server = boot(home, "looks-459");
             HarnessClient a = HarnessClient.join(server, "Ann")) {
            int annId = ServerWorldContext.stablePlayerIdFor("Ann");
            // A learns its own look on joining (a new character: the defaults it created with).
            PlayerAppearanceS2C own = a.await(PlayerAppearanceS2C.class, p -> p.playerId() == annId, HarnessClient.PROMPT)
                    .orElseThrow(() -> new AssertionError("Ann never learned her look"));
            assertEquals("NONE", read(own.appearance()).item("hat"));

            assertTrue(a.send(new PlayerAppearanceC2S(look("TOP_HAT", "MALE_HAIR_1"), false)));
            assertTrue(ServerHarness.await(() -> lookOf(server, "Ann").item("hat").equals("TOP_HAT"),
                    HarnessClient.PROMPT), "the server took Ann's change");

            try (HarnessClient b = HarnessClient.join(server, "Ben")) {
                PlayerJoinS2C annJoin = b.await(PlayerJoinS2C.class, j -> j.playerId() == annId, HarnessClient.PROMPT)
                        .orElseThrow(() -> new AssertionError("Ben never heard of Ann"));
                PlayerAppearance seen = read(annJoin.appearance());
                assertEquals("TOP_HAT", seen.item("hat"), "B sees A's look after joining");
                assertEquals("MALE_HAIR_1", seen.item("hair"));

                assertTrue(a.send(new PlayerAppearanceC2S(look("PIRATE_HAT", "NONE"), false)));
                PlayerAppearanceS2C change = b.await(PlayerAppearanceS2C.class,
                        p -> p.playerId() == annId && read(p.appearance()).item("hat").equals("PIRATE_HAT"),
                        HarnessClient.PROMPT).orElseThrow(() -> new AssertionError("Ben never saw Ann's change"));
                assertEquals("NONE", read(change.appearance()).item("hair"), "B sees A's look after a change");

                // A refused look (an item the catalog lacks / in the wrong slot) never spreads; A gets its look back.
                int before = b.received(PlayerAppearanceS2C.class).size();
                assertTrue(a.send(new PlayerAppearanceC2S(
                        PlayerAppearance.defaults().withItem("hat", "MALE_HAIR_2").toBinary(), false)));
                assertTrue(a.await(PlayerAppearanceS2C.class, p -> p.playerId() == annId
                        && read(p.appearance()).item("hat").equals("PIRATE_HAT")
                        && read(p.appearance()).item("hair").equals("NONE"), HarnessClient.PROMPT).isPresent());
                Thread.sleep(200);
                assertEquals(before, b.received(PlayerAppearanceS2C.class).size(), "a refused look is not broadcast");
                assertEquals("PIRATE_HAT", lookOf(server, "Ann").item("hat"));
            }
        }
    }

    @Test
    void anOutfitChangeIsTakenAndARequiredGarmentNeverComesOff() throws Exception {
        // cosmetics v2: the outfit's garment slots ride the same look record. A new character wears the whole outfit;
        // an optional piece comes off, a required one is refused (the sender gets the server's look back).
        assumeTrue(ServerHarness.isolatedHomeAvailable(), "worlds would land in XDG_DATA_HOME");
        try (RunningServer server = boot(home, "looks-outfit");
             HarnessClient a = HarnessClient.join(server, "Ann")) {
            int annId = ServerWorldContext.stablePlayerIdFor("Ann");
            PlayerAppearanceS2C own = a.await(PlayerAppearanceS2C.class, p -> p.playerId() == annId, HarnessClient.PROMPT)
                    .orElseThrow(() -> new AssertionError("Ann never learned her look"));
            PlayerAppearance start = read(own.appearance());
            assertEquals("LEATHER_BOOTS", start.item("boots"), "a new character wears the whole outfit");
            assertEquals("TRAVELER_JACKET", start.item("jacket"));

            assertTrue(a.send(new PlayerAppearanceC2S(start.withItem("boots", "NONE").toBinary(), false)));
            assertTrue(ServerHarness.await(() -> lookOf(server, "Ann").item("boots").equals("NONE"),
                    HarnessClient.PROMPT), "the boots came off");

            Thread.sleep(1100); // past the change rate limit
            assertTrue(a.send(new PlayerAppearanceC2S(start.withItem("trousers", "NONE").toBinary(), false)));
            Thread.sleep(300);
            assertEquals("TRAVELER_TROUSERS", lookOf(server, "Ann").item("trousers"), "a required garment stays on");
            assertEquals("NONE", lookOf(server, "Ann").item("boots"), "a refused change changes nothing");
        }
    }

    @Test
    void theLookIsSavedWithThePlayerAndOldSavesTakeTheOfferOnce() throws Exception {
        assumeTrue(ServerHarness.isolatedHomeAvailable(), "worlds would land in XDG_DATA_HOME");
        try (RunningServer server = boot(home, "looks-save-459")) {
            // A save from before #459: no appearance.
            Path record = server.folder().resolve("players").resolve(PlayerSaveNames.stem("Old") + ".json");
            Files.createDirectories(record.getParent());
            Files.write(record, new JsonPlayerSerializer().serialize(PlayerData.createDefault("looks-save-459")));
            try (HarnessClient old = HarnessClient.join(server, "Old")) {
                if (server instanceof ServerHarness java) {
                    assertFalse(java.onTick(java.player("Old")::appearanceStored), "an old save has no look");
                }
                assertEquals("NONE", lookOf(server, "Old").item("hat"), "it loads with the defaults");

                assertTrue(old.send(new PlayerAppearanceC2S(look("TOP_HAT", "NONE"), true)));
                assertTrue(ServerHarness.await(() -> lookOf(server, "Old").item("hat").equals("TOP_HAT"),
                        HarnessClient.PROMPT), "the offer is taken once");
                assertTrue(old.send(new PlayerAppearanceC2S(look("PIRATE_HAT", "NONE"), true)));
                Thread.sleep(300);
                assertEquals("TOP_HAT", lookOf(server, "Old").item("hat"), "a second offer is ignored");
            }
            assertTrue(ServerHarness.await(() -> !server.has("Old"), HarnessClient.PROMPT));
            assertTrue(ServerHarness.await(() -> "TOP_HAT".equals(savedHat(server, "Old")), HarnessClient.PROMPT), "the leave saved the look");

            try (HarnessClient again = HarnessClient.join(server, "Old")) {
                if (server instanceof ServerHarness java) assertTrue(java.onTick(java.player("Old")::appearanceStored));
                assertEquals("TOP_HAT", lookOf(server, "Old").item("hat"), "the rejoin restored the saved look");
                assertTrue(again.send(new PlayerAppearanceC2S(look("PIRATE_HAT", "NONE"), true)));
                Thread.sleep(300);
                assertEquals("TOP_HAT", lookOf(server, "Old").item("hat"), "no offer replaces a saved look");
            }
        }
    }

    @Test
    void aSaveWithoutALookReadsNoLook() {
        PlayerData data = new JsonPlayerSerializer().deserialize(
                new JsonPlayerSerializer().serialize(PlayerData.createDefault("w")));
        assertNull(data.getAppearance());
        PlayerData withLook = new PlayerData.Builder(PlayerData.createDefault("w"))
                .appearance(PlayerAppearance.defaults().withItem("hat", "TOP_HAT").toJson()).build();
        PlayerData back = new JsonPlayerSerializer().deserialize(new JsonPlayerSerializer().serialize(withLook));
        assertEquals("TOP_HAT", PlayerAppearance.readJson(back.getAppearance()).item("hat"));
    }

    private static String savedHat(RunningServer server, String name) {
        try {
            byte[] saved = Files.readAllBytes(server.folder().resolve("players").resolve(PlayerSaveNames.stem(name) + ".json"));
            String json = new JsonPlayerSerializer().deserialize(saved).getAppearance();
            return json == null ? null : PlayerAppearance.readJson(json).item("hat");
        } catch (Exception e) {
            return null; // it is being written
        }
    }

    /** The look the server has for a player, as it tells it to somebody who comes in now. */
    private static PlayerAppearance lookOf(RunningServer server, String name) {
        int id = ServerWorldContext.stablePlayerIdFor(name);
        try (HarnessClient looker = HarnessClient.join(server, "Looker")) {
            PlayerAppearance look = read(looker.await(PlayerJoinS2C.class, j -> j.playerId() == id, HarnessClient.PROMPT)
                    .orElseThrow(() -> new AssertionError("nobody told of " + name)).appearance());
            looker.close();
            assertTrue(ServerHarness.await(() -> !server.has("Looker"), HarnessClient.PROMPT));
            return look;
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }
}
