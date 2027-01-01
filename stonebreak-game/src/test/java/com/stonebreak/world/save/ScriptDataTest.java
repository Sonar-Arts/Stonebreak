package com.stonebreak.world.save;

import com.stonebreak.abi.GameAbi;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.SavesAbi;
import com.stonebreak.abi.Scratch;
import com.stonebreak.frozen.FrozenEntitySectionCodec;
import com.stonebreak.frozen.FrozenJsonPlayerSerializer;
import com.stonebreak.frozen.FrozenJsonWorldSerializer;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.network.server.PlayerPrefsValidator;
import com.stonebreak.network.server.ServerPlayer;
import com.stonebreak.network.server.ServerPlayerDataFactory;
import com.stonebreak.world.World;
import com.stonebreak.world.save.model.EntityData;
import com.stonebreak.world.save.model.PlayerData;
import com.stonebreak.world.save.model.WorldData;
import com.stonebreak.world.save.repository.FileSaveRepository;
import com.stonebreak.world.save.serialization.EntitySectionCodec;
import com.stonebreak.world.save.serialization.EntitySerializer;
import com.stonebreak.world.save.serialization.JsonPlayerSerializer;
import com.stonebreak.world.save.serialization.JsonWorldSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/** What scripts keep with a world, a player or an entity ({@code sbg_blob_*}, #480): it goes through every file and every Java object that holds a record, and leaves no trace without. */
class ScriptDataTest {

    private static final byte[] BYTES = {0, 1, 2, -1, '"', '}', ']', '\n'};

    /** {@code blobs} with one more; null takes it out. */
    private static String put(String blobs, String name, byte[] bytes) {
        try (Scratch s = Scratch.open()) {
            MemorySegment data = bytes == null ? MemorySegment.NULL : s.bytes(bytes.length + 1);
            if (bytes != null) MemorySegment.copy(bytes, 0, data, ValueLayout.JAVA_BYTE, 0, bytes.length);
            return s.text((out, cap) -> SavesAbi.sbg_blob_put(SavesAbi.SBG_BLOBS_ENTITY, s.of(blobs), s.of(name), data, bytes == null ? 0 : bytes.length, out, cap));
        }
    }

    private static byte[] get(String blobs, String name) {
        try (Scratch s = Scratch.open()) {
            MemorySegment out = s.bytes(4096);
            int size = GameLibrary.check(SavesAbi.sbg_blob_get(s.of(blobs), s.of(name), out, 4096));
            return size == GameAbi.SBG_NONE ? null : out.asSlice(0, size).toArray(ValueLayout.JAVA_BYTE);
        }
    }

    private static String name(String blobs, int index) {
        try (Scratch s = Scratch.open()) {
            return s.text((out, cap) -> SavesAbi.sbg_blob_name(s.of(blobs), index, out, cap));
        }
    }

    private static final String KEPT = put(put(null, "quests:main", BYTES), "mod/a.b-c_d", new byte[0]);

    @Test
    void bytesByName() {
        assertEquals("mod/a.b-c_d=;quests:main=AAEC/yJ9XQo=", KEPT);
        assertArrayEquals(BYTES, get(KEPT, "quests:main"));
        assertArrayEquals(new byte[0], get(KEPT, "mod/a.b-c_d"));
        assertNull(get(KEPT, "other"));
        assertNull(get(null, "other"));
        assertEquals("mod/a.b-c_d", name(KEPT, 0));
        assertEquals("quests:main", name(KEPT, 1));
        assertNull(name(KEPT, 2));
        assertEquals("mod/a.b-c_d=", put(KEPT, "quests:main", null));
        assertNull(put(put(KEPT, "quests:main", null), "mod/a.b-c_d", null), "nothing left is nothing in the file");
        for (int size = 0; size < 20; size++) {
            byte[] bytes = new byte[size];
            new java.util.Random(size).nextBytes(bytes);
            assertArrayEquals(bytes, get(put(null, "n", bytes), "n"));
        }
        for (String bad : new String[]{"", "a b", "a=b", "a;b", "é", "x".repeat(65)}) assertThrows(IllegalStateException.class, () -> put(null, bad, BYTES), bad);
        assertThrows(IllegalStateException.class, () -> put(null, "large", new byte[SavesAbi.SBG_ENTITY_BLOBS_MOST]));
        assertArrayEquals(BYTES, get("broken;=AA==;x=A;y=!!!!;quests:main=AAEC/yJ9XQo=;z", "quests:main"), "an entry that cannot be read does not take the others with it");
    }

    private static String text(byte[] file) {
        return new String(file, StandardCharsets.UTF_8);
    }

    @Test
    void everyRecordKeepsIt() throws Exception {
        WorldData world = WorldData.builder().seed(1).worldName("w").build();
        PlayerData player = PlayerData.createDefault("w");
        EntityData entity = EntityData.builder().entityType(EntityType.CHICKEN).addCustomData("aiState", "IDLE").build();
        JsonWorldSerializer worlds = new JsonWorldSerializer();
        JsonPlayerSerializer players = new JsonPlayerSerializer();

        byte[] worldFile = worlds.serialize(new WorldData.Builder(world).scriptData(KEPT).build());
        byte[] playerFile = players.serialize(new PlayerData.Builder(player).scriptData(KEPT).build());
        byte[] section = EntitySectionCodec.encode(List.of(EntityData.builder().entityType(EntityType.CHICKEN).addCustomData("aiState", "IDLE").scriptData(KEPT).build(), entity));
        assertEquals(KEPT, worlds.deserialize(worldFile).getScriptData());
        assertEquals(KEPT, players.deserialize(playerFile).getScriptData());
        assertEquals(KEPT, EntitySectionCodec.decode(section).get(0).getScriptData());
        assertNull(EntitySectionCodec.decode(section).get(1).getScriptData());

        // One more line at the end, which the Java before it reads past; and none when nothing is kept.
        String line = ",\n  \"scriptData\": \"" + KEPT + "\"\n}";
        assertEquals(text(worlds.serialize(world)).replaceAll("\n}$", "").concat(line), text(worldFile));
        assertEquals(text(players.serialize(player)).replaceAll("\n}$", "").concat(line), text(playerFile));
        assertEquals(SaveFuzz.all(new FrozenJsonWorldSerializer().deserialize(worlds.serialize(world))), SaveFuzz.all(new FrozenJsonWorldSerializer().deserialize(worldFile)));
        assertEquals(SaveFuzz.all(new FrozenJsonPlayerSerializer().deserialize(players.serialize(player))), SaveFuzz.all(new FrozenJsonPlayerSerializer().deserialize(playerFile)));
        List<EntityData> before = FrozenEntitySectionCodec.decode(section);
        assertEquals(SaveFuzz.all(before.get(1)), SaveFuzz.all(before.get(0)));
    }

    /** A name that is also a field's is never taken for it: the whole is one text. */
    @Test
    void namesDoNotReachTheRecord() {
        String tricky = put(put(put(null, "level", BYTES), "clientSecret", BYTES), "vehicle", BYTES);
        PlayerData read = new JsonPlayerSerializer().deserialize(new JsonPlayerSerializer().serialize(new PlayerData.Builder(PlayerData.createDefault("w")).scriptData(tricky).build()));
        assertEquals(1, read.getLevel());
        assertNull(read.getClientSecret());
        assertNull(read.getVehiclePosition());
        assertEquals(tricky, read.getScriptData());
    }

    @Test
    void theJavaThatHoldsRecordsHandsItOn(@TempDir Path folder) throws Exception {
        WorldData world = WorldData.builder().seed(1).worldName("w").scriptData(KEPT).build();
        assertEquals(KEPT, world.withAddedPlayTime(5).withWorldTime(7).withCheatsEnabled(true).getScriptData());
        FileSaveRepository files = new FileSaveRepository(folder.toString());
        files.saveWorld(world);
        files.savePlayer(new PlayerData.Builder(PlayerData.createDefault("w")).scriptData(KEPT).build());
        SaveService.LoadResult opened = files.load();
        assertEquals(KEPT, opened.getWorldData().getScriptData());
        assertEquals(KEPT, opened.getPlayerData().getScriptData());

        // an entity of a cube, loaded and saved again
        World empty = mock(World.class);
        EntityData kept = EntityData.builder().entityType(EntityType.DINGHY).health(3).scriptData(KEPT).build();
        Entity entity = EntitySerializer.deserialize(EntitySectionCodec.decode(EntitySectionCodec.encode(List.of(kept))).getFirst(), empty);
        assertNotNull(entity);
        assertEquals(KEPT, entity.getScriptData());
        assertEquals(KEPT, EntitySerializer.serialize(entity).getScriptData());

        // a player of the server: from the record it was loaded with to the one that is saved
        ServerPlayer sp = new ServerPlayer(mock(com.openmason.engine.net.ServerConnection.class), 9);
        sp.setUsername("Tester");
        sp.acceptBaseline(opened.getPlayerData());
        assertEquals(KEPT, ServerPlayerDataFactory.build(sp, "w").getScriptData());
    }

    /** It is the server's. What a client sends under that name never counts, and never costs it a report. */
    @Test
    void aClientCannotWriteIt() {
        PlayerData claimed = new PlayerData.Builder(PlayerPrefsValidator.freshCharacter(null, null, "w", null)).scriptData(KEPT).build();
        PlayerData created = PlayerPrefsValidator.normalizeCreation(claimed);
        assertNotNull(created);
        assertNull(created.getScriptData());

        ServerPlayer sp = new ServerPlayer(mock(com.openmason.engine.net.ServerConnection.class), 9);
        sp.setUsername("Tester");
        String servers = put(null, "servers", new byte[9000]);
        sp.acceptBaseline(new PlayerData.Builder(PlayerPrefsValidator.freshCharacter(null, null, "w", null)).scriptData(servers).build());
        PlayerData accepted = PlayerPrefsValidator.normalize(sp.serverStats(), sp.progressionBaseline(), sp.spendFloor(), claimed);
        assertNotNull(accepted);
        assertEquals(servers, accepted.getScriptData());
        assertFalse(text(new JsonPlayerSerializer().serialize(created)).contains("scriptData"));
        assertTrue(text(new JsonPlayerSerializer().serialize(accepted)).contains("scriptData"));
    }
}
