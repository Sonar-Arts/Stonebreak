package com.stonebreak.player;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.stonebreak.abi.CharacterAbi;
import com.stonebreak.abi.Scratch;
import com.stonebreak.config.Settings;
import com.stonebreak.frozen.FrozenCosmeticCatalog;
import com.stonebreak.frozen.FrozenPlayerAppearance;
import com.stonebreak.player.appearance.CosmeticCatalog;
import com.stonebreak.player.appearance.PlayerAppearance;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The catalogue of what players can wear, their looks and the look in a new character's record: libstonebreak against the Java it was. */
class LooksParityTest {

    private final ObjectMapper mapper = new ObjectMapper();
    private final Random random = new Random(459);
    private int refused;

    private JsonNode shipped() throws Exception {
        try (InputStream in = CosmeticCatalog.class.getResourceAsStream(CosmeticCatalog.RESOURCE)) {
            return mapper.readTree(in);
        }
    }

    /** What both make of it, or the words both refuse it with. */
    private Object made(Supplier<Object> call) {
        try {
            return call.get();
        } catch (IllegalArgumentException why) {
            refused++;
            return "refused: " + why.getMessage();
        }
    }

    private static String all(CosmeticCatalog c) {
        return c.tints() + " " + c.groups() + " " + c.slots() + " " + c.items() + " " + c.garmentSlots() + " " + c.items().stream().map(c::socketOf).toList();
    }

    private static String all(FrozenCosmeticCatalog c) {
        return c.tints() + " " + c.groups() + " " + c.slots() + " " + c.items() + " " + c.garmentSlots() + " " + c.items().stream().map(c::socketOf).toList();
    }

    @Test
    void theShippedCatalogue() {
        assertEquals(all(FrozenCosmeticCatalog.get()), all(CosmeticCatalog.get()));
        for (FrozenCosmeticCatalog.Item item : FrozenCosmeticCatalog.get().items()) {
            String id = item.id().toLowerCase();
            assertEquals(FrozenCosmeticCatalog.get().item(id).toString(), CosmeticCatalog.get().item(id).toString());
        }
    }

    /** The shipped one with something broken in it, one or two things at a time. */
    @Test
    void brokenCatalogues() throws Exception {
        int good = 0;
        for (int i = 0; i < 3000; i++) {
            JsonNode root = shipped();
            for (int k = 1 + random.nextInt(2); k > 0; k--) spoil(root);
            Object was = made(() -> all(FrozenCosmeticCatalog.parse(root)));
            assertEquals(was, made(() -> all(CosmeticCatalog.parse(root))), root::toString);
            if (!was.toString().startsWith("refused")) good++;
        }
        assertTrue(good > 300 && refused > 1000, good + " were good, " + refused + " refused");
    }

    private void spoil(JsonNode root) {
        List<ObjectNode> objects = new ArrayList<>();
        objects.add((ObjectNode) root);
        for (String list : List.of("tints", "slots", "items", "groups")) root.path(list).forEach(n -> { if (n instanceof ObjectNode o) objects.add(o); });
        ObjectNode at = objects.get(random.nextInt(objects.size()));
        List<String> names = new ArrayList<>(List.of("required", "default", "socket", "kind", "none", "covers", "variant", "name", "asset", "id", "slot"));
        at.fieldNames().forEachRemaining(names::add);
        String name = names.get(random.nextInt(names.size()));
        switch (random.nextInt(12)) {
            case 0 -> at.remove(name);
            case 1 -> at.putNull(name);
            case 2 -> at.put(name, random.nextInt(4));
            case 3 -> at.put(name, random.nextBoolean());
            case 4 -> at.put(name, " ");
            case 5 -> at.put(name, "none");
            case 6 -> at.put(name, " hat ");
            case 7 -> at.put(name, "Garment");
            case 8 -> at.put(name, "#12aBcF");
            case 9 -> at.putArray(name).add("hat").add(random.nextBoolean() ? " x" : "");
            case 10 -> at.putObject(name).put("name", "q\"uo\\te");
            default -> {
                // The same thing twice.
                if (root.path("items") instanceof ArrayNode items && !items.isEmpty()) items.add(items.get(random.nextInt(items.size())).deepCopy());
            }
        }
    }

    private static PlayerAppearance now(FrozenPlayerAppearance was) {
        return new PlayerAppearance(was.items(), was.tints(), was.groups());
    }

    private static void same(FrozenPlayerAppearance was, PlayerAppearance is) {
        assertEquals(new ArrayList<>(was.items().entrySet()), new ArrayList<>(is.items().entrySet()));
        assertEquals(new ArrayList<>(was.tints().entrySet()), new ArrayList<>(is.tints().entrySet()));
        assertEquals(new ArrayList<>(was.groups().entrySet()), new ArrayList<>(is.groups().entrySet()));
    }

    private FrozenPlayerAppearance look() {
        List<String> slots = new ArrayList<>(List.of("cape", "", "ünder", "\uFF5E", "\uD83D\uDE00"));
        FrozenCosmeticCatalog c = FrozenCosmeticCatalog.get();
        c.slots().forEach(s -> { for (int i = 0; i < 4; i++) slots.add(s.name()); });
        Map<String, String> items = new HashMap<>();
        Map<String, Integer> tints = new HashMap<>();
        Map<String, Boolean> groups = new HashMap<>();
        for (int i = random.nextInt(6); i > 0; i--) {
            String slot = slots.get(random.nextInt(slots.size()));
            List<FrozenCosmeticCatalog.Item> fit = c.itemsFor(slot);
            items.put(slot, random.nextInt(5) == 0 ? "NONE" : random.nextInt(9) == 0 || fit.isEmpty() ? List.of("CROWN", "", "#ffffff", "TOP_HAT").get(random.nextInt(4))
                    : fit.get(random.nextInt(fit.size())).id());
        }
        for (FrozenCosmeticCatalog.Tint t : c.tints()) if (random.nextBoolean()) tints.put(t.name(), random.nextInt(1 << 24));
        if (random.nextInt(8) == 0) tints.put("glow", 0xFFFFFF);
        for (String g : c.groups()) if (random.nextBoolean()) groups.put(g, random.nextBoolean());
        if (random.nextInt(8) == 0) groups.put("tail", true);
        return new FrozenPlayerAppearance(items, tints, groups);
    }

    @Test
    void looks() {
        FrozenCosmeticCatalog catalogWas = FrozenCosmeticCatalog.get();
        CosmeticCatalog catalog = CosmeticCatalog.get();
        same(FrozenPlayerAppearance.defaults(), PlayerAppearance.defaults());
        int fine = 0, records = 0;
        for (int i = 0; i < 3000; i++) {
            FrozenPlayerAppearance was = look();
            PlayerAppearance is = now(was);
            String problem = was.problem(catalogWas);
            assertEquals(problem, is.problem(catalog));
            if (problem == null) fine++;
            same(was.withDefaults(catalogWas), is.withDefaults(catalog));
            same(was.withItem("hat", "top_hat").withTint("x", -1), is.withItem("hat", "top_hat").withTint("x", -1));
            byte[] binary = null;
            try {
                binary = was.toBinary();
            } catch (IllegalArgumentException refusedByTheEngine) {
                refused++;
            }
            if (binary == null) {
                assertTrue(made(is::toBinary).toString().startsWith("refused"));
                continue;
            }
            records++;
            assertArrayEquals(binary, is.toBinary());
            assertEquals(was.toJson(), is.toJson());
            for (byte[] record : List.of(binary, was.toJson().getBytes(StandardCharsets.UTF_8), damaged(binary))) {
                Object old = made(() -> FrozenPlayerAppearance.read(record));
                Object read = made(() -> PlayerAppearance.read(record));
                if (old instanceof FrozenPlayerAppearance o) {
                    same(o, (PlayerAppearance) read);
                    Object accepted = made(() -> PlayerAppearance.accept(catalog, record));
                    if (o.problem(catalogWas) == null) same(o.withDefaults(catalogWas), (PlayerAppearance) accepted);
                    else assertEquals("refused: " + o.problem(catalogWas), accepted);
                } else {
                    assertEquals(old, read);
                }
            }
        }
        assertTrue(fine > 500 && records > 1500 && refused > 500, fine + " fine, " + records + " written, " + refused + " refused");
    }

    private byte[] damaged(byte[] record) {
        byte[] out = Arrays.copyOf(record, random.nextInt(3) == 0 ? random.nextInt(record.length) : record.length);
        if (out.length > 0) out[random.nextInt(out.length)] ^= (byte) (1 << random.nextInt(8));
        return out;
    }

    /** As PlayerLooks.withLook did it. */
    private byte[] withLook(byte[] creation, String look) {
        try {
            if (!(mapper.readTree(creation) instanceof ObjectNode root)) return creation;
            root.set("appearance", mapper.readTree(look));
            return mapper.writeValueAsBytes(root);
        } catch (java.io.IOException | RuntimeException e) {
            return creation;
        }
    }

    @Test
    void aNewCharacterTakesItsLookAlong() {
        String look = FrozenPlayerAppearance.defaults().withItem("hat", "TOP_HAT").toJson();
        String before = Settings.getInstance().getPreferredLook();
        try {
            Settings.getInstance().setPreferredLook(look);
            CharacterStats character = new CharacterStats(null);
            character.addRank("ranger:p1:0");
            character.investSkillPoint("stealth");
            List<String> records = new ArrayList<>(List.of(new String(character.toCreationJson(), StandardCharsets.UTF_8), "{}", "[]", "", "nothing", "{\"a\":1.50,\"b\":[null,true]}",
                    "{\"appearance\":7,\"ä\\\"\":\"x\\ny\"}", "{\"a\":"));
            character.setSelectedBackground("a\nb");
            records.add(new String(character.toCreationJson(), StandardCharsets.UTF_8));
            for (String record : records) {
                byte[] bytes = record.getBytes(StandardCharsets.UTF_8);
                assertEquals(new String(withLook(bytes, look), StandardCharsets.UTF_8), new String(PlayerLooks.withLook(bytes), StandardCharsets.UTF_8));
            }
        } finally {
            Settings.getInstance().setPreferredLook(before);
        }
    }

    /** What EntitySightingTracker did for each creature. */
    private static boolean inSight(Vector3d eye, Vector3f front, Vector3d pos) {
        float frontLen = front.length();
        if (frontLen < 0.001f) return false;
        frontLen = 1f / frontLen;
        float dx = (float) (pos.x - eye.x);
        float dy = (float) (pos.y - eye.y);
        float dz = (float) (pos.z - eye.z);
        if (dx * dx + dy * dy + dz * dz > 256f) return false;
        float dot = (dx * front.x + dy * front.y + dz * front.z) * frontLen;
        return !(dot < 0.6f);
    }

    @Test
    void whoIsInSight() {
        int seen = 0, count = 40;
        for (int i = 0; i < 500; i++) {
            Vector3d eye = new Vector3d(random.nextDouble() * 1e7, 70, random.nextDouble() * 100);
            Vector3f front = new Vector3f(random.nextFloat() - 0.5f, random.nextFloat() - 0.5f, random.nextFloat() - 0.5f).mul(i % 50 == 0 ? 0.0001f : 2);
            try (Scratch s = Scratch.open()) {
                MemorySegment from = s.bytes(24), at = s.bytes(24L * count), out = s.bytes(count);
                MemorySegment.copy(new double[]{eye.x, eye.y, eye.z}, 0, from, ValueLayout.JAVA_DOUBLE, 0, 3);
                List<Vector3d> there = new ArrayList<>();
                for (int k = 0; k < count; k++) {
                    Vector3d p = new Vector3d(random.nextDouble() - 0.5, random.nextDouble() - 0.5, random.nextDouble() - 0.5).mul(random.nextInt(4) == 0 ? 2 : 30).add(eye);
                    there.add(p);
                    MemorySegment.copy(new double[]{p.x, p.y, p.z}, 0, at, ValueLayout.JAVA_DOUBLE, 24L * k, 3);
                }
                int found = CharacterAbi.sbg_sight(from, s.floats(front.x, front.y, front.z), at, count, out);
                int was = 0;
                for (int k = 0; k < count; k++) {
                    boolean in = inSight(eye, front, there.get(k));
                    assertEquals(in, out.get(ValueLayout.JAVA_BYTE, k) != 0);
                    if (in) was++;
                }
                assertEquals(was, found);
                seen += was;
            }
        }
        assertTrue(seen > 1000 && seen < 15000, "seen: " + seen);
    }
}
