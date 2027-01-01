package com.stonebreak.gameplay;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.stonebreak.assets.GameContent;
import com.stonebreak.format.sbo.SBOFormat;
import com.stonebreak.format.sbo.SBOParseResult;
import com.stonebreak.frozen.FrozenGameplay;
import com.stonebreak.frozen.FrozenGameplayCodec;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.util.Random;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** libstonebreak's reading of the game's data in an SBO against the Java codec it replaced (#479). */
class GameplayParityTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static String was(String json) throws IOException {
        return FrozenGameplayCodec.decode(JSON.readTree(json)).toString().replace("FrozenGameplay", "SboGameplay").replace("Frozen", "");
    }

    private static void compare(String json) throws IOException {
        assertEquals(was(json), SboGameplayCodec.decode(json).toString(), json);
    }

    @Test
    @Tag("data") // every shipped file
    void everyShippedFileSaysWhatItSaid() throws IOException {
        int read = 0;
        for (SBOParseResult sbo : Stream.concat(GameContent.get().blocks().stream(), GameContent.get().items().stream()).toList()) {
            String json = sbo.file().json(SBOFormat.GAME_DATA);
            assertEquals(FrozenGameplay.of(sbo).toString().replace("FrozenGameplay", "SboGameplay").replace("Frozen", ""),
                SboGameplay.of(sbo).toString(), sbo.getObjectId());
            compare(json);
            read++;
        }
        assertTrue(read > 150, "only " + read);
    }

    /** What Jackson makes of a value of another kind than the one asked for. */
    @Test
    void valuesOfAnotherKindAreReadAsJacksonReadsThem() throws IOException {
        List<String> values = List.of("null", "true", "false", "0", "1", "-3", "3.7", "-2.5", "1e3", "1e300", "12345678901", "99999999999999999999", "\"\"", "\"7\"",
            "\" 8 \"", "\"4.9\"", "\"abc\"", "\"true\"", "\" TRUE\"", "\"stone\"", "\"Wooden \"", "\"-1\"", "\"+5\"", "\"1e2\"", "[]", "[1]", "{}", "{\"a\": 1}", "0.1", "\"NaN\"", "\"Infinity\"");
        for (String v : values) {
            compare("{\"gameProperties\": " + v + "}");
            for (String field : List.of("numericId", "hardness", "solid", "breakable", "atlasX", "flower", "maxStackSize", "category", "placeable", "material", "requiredTier", "facing")) {
                compare("{\"gameProperties\": {\"" + field + "\": " + v + "}}");
            }
            for (String section : List.of("recipes", "smeltingRecipes", "fuel", "drops", "tool", "weapon", "dictionaries", "fuelTable", "connectTags", "multipart", "held")) {
                compare("{\"" + section + "\": " + v + "}");
            }
        }
        assertThrows(IllegalArgumentException.class, () -> SboGameplayCodec.decode("[1]"));
        assertThrows(IllegalArgumentException.class, () -> SboGameplayCodec.decode("{\"a\": }"));
    }

    private static final String[] TEXTS = {"\"\"", "\" \"", "\"stonebreak:stick\"", "\" stonebreak:stick \"", "\"#stonebreak:logs\"", "\"# stonebreak:logs\"", "\"Stone\"", "\"stone \"",
        "\"one_handed\"", "\"1d6\"", "\"2D4 + 1\"", "\"1d8-1\"", "\"0d6+2\"", "\"1d8 5\"", "\"d6\"", "\"12\"", "\"1.5\"", "\"-3\"", "\"full_cube\"", "\"!SAME\"", "\"! tag: x \"", "\"tag:\"", "\"near\"",
        "\"north\"", "\"grip_r\"", "\"\\u00e9\\n\\ud83d\\ude00\"", "null", "3", "true"};
    private static final String[] NUMBERS = {"0", "1", "2", "-1", "64", "0.5", "1.0", "1.5", "0.25", "2147483647", "3000000000", "-0.0", "1e-3", "null", "\"3\"", "\"iron\"", "false"};

    private static String text(Random r) { return TEXTS[r.nextInt(TEXTS.length)]; }
    private static String number(Random r) { return r.nextInt(6) == 0 ? String.valueOf(r.nextFloat() * 4 - 1) : NUMBERS[r.nextInt(NUMBERS.length)]; }

    private static String list(Random r, java.util.function.Function<Random, String> of) {
        StringBuilder out = new StringBuilder("[");
        for (int i = r.nextInt(4); i > 0; i--) out.append(of.apply(r)).append(i > 1 ? "," : "");
        return out.append("]").toString();
    }

    /** Each field is there two times in three. */
    @SafeVarargs
    private static String object(Random r, java.util.Map.Entry<String, java.util.function.Function<Random, String>>... fields) {
        StringBuilder out = new StringBuilder("{");
        for (var f : fields) {
            if (r.nextInt(3) == 0) continue;
            out.append(out.length() > 1 ? "," : "").append('"').append(f.getKey()).append("\":").append(f.getValue().apply(r));
        }
        return out.append("}").toString();
    }

    private static java.util.Map.Entry<String, java.util.function.Function<Random, String>> f(String name, java.util.function.Function<Random, String> value) {
        return java.util.Map.entry(name, value);
    }

    private static String vector(Random r) {
        return r.nextInt(8) == 0 ? text(r) : "[" + (r.nextFloat() - 0.5f) + "," + number(r).replace("null", "1") + "," + r.nextInt(5) + "]";
    }

    private static String box(Random r) {
        StringBuilder out = new StringBuilder("[");
        for (int i = 0; i < 6; i++) out.append(i > 0 ? "," : "").append(r.nextInt(12) == 0 ? number(r) : String.valueOf(i < 3 ? r.nextInt(4) / 8f : 0.5f + r.nextInt(5) / 8f));
        return out.append("]").toString();
    }

    private static String gameplay(Random r) {
        var drop = (java.util.function.Function<Random, String>) q -> object(q, f("objectId", GameplayParityTest::text), f("min", GameplayParityTest::number),
            f("max", GameplayParityTest::number), f("chance", GameplayParityTest::number));
        return object(r,
            f("gameProperties", q -> object(q, f("numericId", GameplayParityTest::number), f("hardness", GameplayParityTest::number), f("requiredTier", GameplayParityTest::number),
                f("material", GameplayParityTest::text), f("category", GameplayParityTest::text), f("solid", GameplayParityTest::number))),
            f("recipes", q -> object(q,
                f("assembly", l -> list(l, i -> object(i, f("ingredients", n -> list(n, e -> object(e, f("item", GameplayParityTest::text), f("count", GameplayParityTest::number)))),
                    f("outputCount", GameplayParityTest::number), f("alwaysSucceeds", GameplayParityTest::number)))),
                f("shaped", l -> list(l, i -> object(i, f("pattern", n -> list(n, GameplayParityTest::text)), f("outputCount", GameplayParityTest::number)))))),
            f("smeltingRecipes", q -> object(q, f("recipes", l -> list(l, i -> object(i, f("input", GameplayParityTest::text), f("outputCount", GameplayParityTest::number)))))),
            f("fuel", q -> object(q, f("burnTicks", GameplayParityTest::number))),
            f("fuelTable", q -> object(q, f("entries", l -> list(l, i -> object(i, f("ingredient", GameplayParityTest::text), f("burnTicks", GameplayParityTest::number)))))),
            f("drops", q -> object(q, f("default", l -> list(l, drop)), f("byTool", l -> list(l, i -> object(i, f("tool", GameplayParityTest::text), f("drops", n -> list(n, drop))))))),
            f("tool", q -> object(q, f("toolClass", GameplayParityTest::text), f("tier", GameplayParityTest::number), f("speedMultiplier", GameplayParityTest::number),
                f("materials", l -> list(l, GameplayParityTest::text)), f("durability", GameplayParityTest::number), f("attackDamage", GameplayParityTest::number))),
            f("weapon", q -> object(q, f("group", GameplayParityTest::text), f("damageType", GameplayParityTest::text), f("dice", GameplayParityTest::text),
                f("damage", GameplayParityTest::number), f("swingSeconds", GameplayParityTest::number))),
            f("dictionaries", q -> list(q, GameplayParityTest::text)), f("connectTags", q -> list(q, GameplayParityTest::text)),
            f("multipart", q -> list(q, i -> object(i, f("state", GameplayParityTest::text),
                f("when", n -> object(n, f("north", GameplayParityTest::text), f(" NORTH", GameplayParityTest::text), f("up", GameplayParityTest::text), f("southeast", GameplayParityTest::text))),
                f("boxes", l -> list(l, GameplayParityTest::box))))),
            f("held", q -> object(q, f("socket", GameplayParityTest::text), f("position", GameplayParityTest::vector), f("rotation", GameplayParityTest::vector), f("scale", GameplayParityTest::number),
                f("points", n -> object(n, f("tip", p -> object(p, f("position", GameplayParityTest::vector), f("rotation", GameplayParityTest::vector))), f(" TIP", p -> object(p)), f("head", GameplayParityTest::text)))))
        );
    }

    /** Mostly wrong data: what is malformed is left out in the same places. */
    @Test
    void anythingIsReadAlike() throws IOException {
        Random r = new Random(479);
        for (int i = 0; i < 3000; i++) compare(gameplay(r));
    }
}
