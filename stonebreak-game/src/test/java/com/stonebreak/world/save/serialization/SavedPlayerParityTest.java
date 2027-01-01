package com.stonebreak.world.save.serialization;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.frozen.FrozenJsonPlayerSerializer;
import com.stonebreak.items.Inventory.EquipmentSlot;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.player.PlayerStats;
import com.stonebreak.player.combat.magic.runes.RuneCounts;
import com.stonebreak.player.combat.magic.runes.RuneOrigin;
import com.stonebreak.player.combat.magic.runes.RunePouchSnapshot;
import com.stonebreak.player.combat.magic.runes.RuneType;
import com.stonebreak.player.combat.magic.runes.SpellPattern;
import com.stonebreak.player.combat.magic.runes.SpellSlot;
import com.stonebreak.world.save.SaveFuzz;
import com.stonebreak.world.save.model.PlayerData;
import org.joml.Vector2f;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A player's record by libstonebreak against the Java before it (#480): the same bytes written, and the same read from any. */
class SavedPlayerParityTest {

    private static final String[] LOOKS = {null, "{}", "{\"schema\":1,\"items\":{\"hat\":\"TOP_HAT\"},\"dyes\":[1,2.50,-0,1E3,true,null,\"\\u00e9\\n\\t/\"]}", "[1]", "nonsense", "", "  ", "{\"a\":1} tail", "{\"a\":1,\"a\":2,\"b\":3}",
        "{\"big\":123456789012345678901234567890,\"far\":1e400,\"small\":-1e-400,\"s\":\"\\u0001\\u001f\\u007f\\ud83d\\ude00\"}"};

    private final FrozenJsonPlayerSerializer was = new FrozenJsonPlayerSerializer();
    private final JsonPlayerSerializer is = new JsonPlayerSerializer();
    private int read, failed;

    private static ItemStack stack(SaveFuzz f) {
        if (f.one(3)) return f.one(2) ? null : new ItemStack(BlockType.AIR.getId(), 0);
        ItemStack s = new ItemStack(f.any(BlockType.STONE.getId(), BlockType.DIRT.getId(), ItemType.WOODEN_BUCKET.getId(), ItemType.BOW.getId(), 987654), f.any(1, 64, f.whole()));
        if (f.one(3)) s.setState(f.any("water", "lit", "Reeled in", f.text()));
        return s;
    }

    private static Map<String, Integer> counts(SaveFuzz f) {
        Map<String, Integer> out = new HashMap<>();
        for (int n = f.below(6); n > 0; n--) out.put(f.one(4) ? f.text() : f.name(), f.whole());
        return out;
    }

    private static Set<String> names(SaveFuzz f) {
        Set<String> out = new HashSet<>();
        for (int n = f.below(5); n > 0; n--) out.add(f.one(4) ? f.text() : f.name());
        return out;
    }

    private static RuneCounts runeCounts(SaveFuzz f) {
        Map<RuneType, Integer> out = new EnumMap<>(RuneType.class);
        for (int n = f.below(5); n > 0; n--) out.put(f.any(RuneType.values()), f.any(1, 5, 999, 1000, f.whole()));
        return RuneCounts.of(out);
    }

    private static RunePouchSnapshot runes(SaveFuzz f) {
        if (f.one(4)) return RunePouchSnapshot.EMPTY;
        List<SpellSlot> slots = new ArrayList<>();
        for (int n = f.any(4, 4, 4, 0, 6); n > 0; n--) {
            if (f.one(3)) {
                slots.add(SpellSlot.EMPTY);
                continue;
            }
            List<RuneType> spelling = new ArrayList<>(List.of(f.any(RuneType.FIRE, RuneType.KINETIC, RuneType.BLIGHT)));
            List<RuneOrigin> origins = new ArrayList<>();
            for (int k = f.any(0, 2, 5, 63); k > 0; k--) spelling.add(f.any(RuneType.values()));
            for (int k = f.below(spelling.size() + 2); k > 0; k--) origins.add(f.any(null, RuneOrigin.FRESH, RuneOrigin.STABILIZED));
            slots.add(new SpellSlot(new SpellPattern(spelling), origins));
        }
        return new RunePouchSnapshot(runeCounts(f), runeCounts(f), slots, f.any(-1L, 12L, f.large()), f.any(RuneType.values()));
    }

    static PlayerData player(SaveFuzz f) {
        ItemStack[] slots = new ItemStack[36], worn = new ItemStack[EquipmentSlot.COUNT];
        for (int i = 0; i < slots.length; i++) slots[i] = stack(f);
        for (int i = 0; i < worn.length; i++) worn[i] = stack(f);
        PlayerStats stats = new PlayerStats();
        stats.restore(f.large(), f.real(), f.real(), f.real(), f.real(), f.real(), f.real());
        stats.restoreActivity(f.real(), f.large(), f.large());
        Map<EntityType, Long> kills = new EnumMap<>(EntityType.class);
        for (int n = f.below(5); n > 0; n--) kills.put(f.any(EntityType.values()), Math.abs(f.large()));
        stats.restoreKillsByType(kills);
        Map<String, Set<String>> variants = new HashMap<>();
        for (int n = f.below(4); n > 0; n--) variants.put(f.any(EntityType.values()).name(), names(f));
        List<String> order = f.one(3) ? null : new ArrayList<>(names(f));
        PlayerData.Builder b = PlayerData.builder().position(new Vector3d(f.real(), f.real(), f.real())).rotation(new Vector2f(f.single(), f.single())).health(f.single())
            .flightEnabled(f.one(2)).flying(f.one(2)).spectator(f.one(2)).gameMode(f.whole()).inventory(slots).equipment(worn).selectedHotbarSlot(f.below(9)).lastSaved(f.time())
            .worldName(f.one(4) ? null : f.text()).clientSecret(f.one(2) ? null : f.text()).appearance(f.any(LOOKS)).selectedClassId(f.one(3) ? null : f.name()).classInvestmentOrder(order)
            .spentAbilityCp(counts(f)).skillLevels(counts(f)).acquiredFeatIds(names(f)).remainingCp(f.whole()).remainingSp(f.whole()).remainingFp(f.whole()).remainingAp(f.whole())
            .abilityScores(new int[]{f.whole(), 10, 12, f.whole(), 8, 9}).level(f.whole()).xp(f.whole()).stats(stats).discoveredVariantsByEntityType(variants).discoveredWeaknessEntityTypes(names(f))
            .runes(runes(f));
        if (f.one(2)) b.vehiclePosition(new Vector3d(f.real(), f.real(), f.real()));
        return b.build();
    }

    private void same(byte[] file) {
        String expected = SaveFuzz.outcome(() -> was.deserialize(file));
        assertEquals(expected, SaveFuzz.outcome(() -> is.deserialize(file)), () -> new String(file, StandardCharsets.UTF_8));
        assertEquals(SaveFuzz.all(FrozenJsonPlayerSerializer.appearanceOf(file)), SaveFuzz.all(JsonPlayerSerializer.appearanceOf(file)));
        if (expected.startsWith("FAILS")) failed++;
        else read++;
    }

    private static byte[] file(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void theSameBytesBothWays() {
        SaveFuzz f = new SaveFuzz(480);
        for (int i = 0; i < SaveFuzz.rounds(150); i++) {
            PlayerData player = player(f);
            byte[] file = was.serialize(player);
            assertEquals(new String(file, StandardCharsets.UTF_8), new String(is.serialize(player), StandardCharsets.UTF_8));
            same(file);
        }
        assertTrue(read > 100, "read " + read + ", failed " + failed);
    }

    @Test
    void damagedFilesReadTheSame() {
        SaveFuzz f = new SaveFuzz(481);
        for (int i = 0; i < SaveFuzz.rounds(1000); i++) same(f.damaged(was.serialize(player(f))));
        assertTrue(read > 400 && failed > 80, "read " + read + ", failed " + failed);
    }

    @Test
    void whatCanStandForAValue() {
        String file = new String(was.serialize(PlayerData.builder().worldName("w").clientSecret("s").vehiclePosition(new Vector3d(1, 2, 3)).appearance("{\"a\":1}").lastSaved(java.time.LocalDateTime.of(2024, 1, 2, 3, 4))
            .skillLevels(Map.of("mining", 3)).classInvestmentOrder(List.of("ranger")).inventory(new ItemStack[36]).build()), StandardCharsets.UTF_8);
        String[] lines = file.split("\n");
        for (int line = 0; line < lines.length; line++) {
            if (!lines[line].contains(": ")) continue;
            String before = lines[line];
            for (String value : new String[]{"", "\"\"", "null", "-0", "1.0E-4", "2147483648", "99999999999999999999", "\"x\"", "{}", "{ }", "[]", "[ , ]", "[\"\", \"b\", \"c\"]", "[\"a\" \"b\", 3, \"\"]", "{\"a\": 1, \"b\" : -2,\"a\":7, \"\": 3, \"c\": x}",
                "{\"a\": 99999999999}", "{\"x\": 1, \"y\": 2}", "{ \"x\": 1, \"y\": 2, \"x\": 3, \"y\": 4.5.6 }", "{ \"x\": 12\"y\": 3}", "{ \"x\": -1.5e3, \"y\": 1.0E-4}", "{ \"x\": ., \"y\": -}", "{ \"x\" : 5. , \"y\" : .5 }",
                "{\"x\": 1e5, \"y\": 1E+2, \"z\": -0.0}", "{\"x\": 1, \"y\": 2, \"z\": }", "[1, 2, 3, +4, x, 2147483648, 7]", "[ 1 2 , 3 ,, 4,]", "[{\"id\": 3, \"count\": 2}}, {\"id\": 1, \"count\": -5, \"state\": \" \"}]", "[{\"id\": 3, \"count\": 2} x]",
                "[{\"id\": 3, \"count\": 2, \"state\": \"\", \"state\": \"lit\"}]", "[{\"id\": 3}]", "[{\"count\": 3, \"id\": 99999999999}]", "[\u2003]", "[\u00A0]"}) {
                lines[line] = before.substring(0, before.indexOf(": ") + 2) + value + ",";
                same(file(String.join("\n", lines)));
            }
            lines[line] = "";
            same(file(String.join("\n", lines)));
            lines[line] = before;
        }
        assertTrue(read > 1500 && failed > 20, "read " + read + ", failed " + failed);
    }

    @Test
    void runesAndLooksAreReadAsJacksonDid() {
        String deep = "[".repeat(998) + "]".repeat(998), deeper = "[".repeat(999) + "]".repeat(999), number = "1".repeat(1000);
        for (String runes : new String[]{"{}", "[]", "null", "3", "{\"freshRunes\":{\"FIRE\":3,\"MOMENTUM\":2,\"KINETIC\":4,\"fire\":1,\"WATER\":-3,\"WIND\":\"5\",\"POWER\":2.9,\"RADIUS\":1e10,\"BLIGHT\":4294967297,\"DURATION\":99999999999999999999,\"PROJECTILE\":true}}",
            "{\"freshRunes\":{\"KINETIC\":2147483647,\"MOMENTUM\":1},\"stableRunes\":[1,2]}", "{\"lastRestDay\":\"12\"}", "{\"lastRestDay\":\" +7 \"}", "{\"lastRestDay\":\"1.9e2\"}", "{\"lastRestDay\":\"x\"}", "{\"lastRestDay\":\"-\"}",
            "{\"lastRestDay\":\"99999999999999999999\"}", "{\"lastRestDay\":-7}", "{\"lastRestDay\":3.99}", "{\"lastRestDay\":1e300}", "{\"lastRestDay\":true}", "{\"lastRestDay\":null}", "{\"lastRestDay\":[3]}", "{\"lastRestDay\":18446744073709551629}",
            "{\"cantrip\":\"MOMENTUM\"}", "{\"cantrip\":\"POWER\"}", "{\"cantrip\":4}", "{\"cantrip\":null}", "{\"cantrip\":\"WATER\",\"cantrip\":\"WIND\"}",
            "{\"spellSlots\":[{\"spelling\":[\"FIRE\",\"POWER\"],\"inscribed\":[\"FRESH\"]},{\"spelling\":[\"POWER\"]},{\"spelling\":[\"WATER\",\"X\"]},{\"spelling\":[\"MOMENTUM\"],\"inscribed\":[null,\"STABILIZED\"]},{\"spelling\":[\"FIRE\"]}]}",
            "{\"spellSlots\":{\"a\":{\"spelling\":{\"k\":\"FIRE\"},\"inscribed\":{\"k\":\"STABILIZED\"}},\"b\":7}}", "{\"spellSlots\":[{\"spelling\":[\"FIRE\",null]},{\"spelling\":[\"FIRE\"],\"inscribed\":[\"fresh\"]}]}",
            "{\"x\":" + deep + "}", "{\"x\":" + deeper + "}", "{\"x\":[" + deep + "]}", "{\"x\":" + number + "}", "{\"x\":1" + number + "}", "{\"x\":1.}", "{\"x\":+1}", "{\"x\":01}", "{\"x\":1e}", "{\"x\":.5}", "{\"x\":\"\u0001\"}", "{\"x\":\"\\x\"}",
            "{\"x\":\"\\ud83d\"}", "{\"x\":\"\\ud83d\\u0041\"}", "{\"x\":\"\\ud83d\\ud83d\\ude00\"}", "{\"\\ud83d\":1}", "{\"a\\ude00\":1}", "{\"\\ud83d\\ude00\":1}", "{\"\\ud83d\\u0041\":1}", "{\"x\":\"\\u12\"}", "{\"x\":1,}", "{x:1}", "{'x':1}", "{\"x\":tru}", "{\"x\":truex}", "{\"x\" 1}", "{\"x\":/**/1}", "{\"x\":NaN}", "{\"x\":1}}", "{\"x\":1 2}"}) {
            same(file("{\"inventory\": [], \"lastSaved\": \"2024-01-01T00:00:00\", \"runes\": " + runes + "}"));
            same(file("{\"inventory\": [], \"lastSaved\": \"2024-01-01T00:00:00\", \"appearance\": " + runes + "} and more"));
            PlayerData withLook = PlayerData.builder().appearance(runes).build();
            assertEquals(new String(was.serialize(withLook), StandardCharsets.UTF_8), new String(is.serialize(withLook), StandardCharsets.UTF_8));
        }
        same(file("\uFEFF{\"inventory\": [], \"lastSaved\": \"2024-01-01T00:00:00\", \"runes\": {\"lastRestDay\": 3}}"));
        same(file("{\"runes\": {\"lastRestDay\": 3}, \"inventory\": [], \"lastSaved\": \"2024-01-01T00:00:00\", \"broken"));
    }
}
