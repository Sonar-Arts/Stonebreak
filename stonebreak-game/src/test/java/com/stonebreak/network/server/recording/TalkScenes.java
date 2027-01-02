package com.stonebreak.network.server.recording;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.items.ItemType;
import com.stonebreak.network.packet.chat.ChatMessageC2S;
import com.stonebreak.network.packet.entity.EntityDamageC2S;
import com.stonebreak.network.packet.player.PlayerAppearanceC2S;
import com.stonebreak.network.packet.player.PlayerPrefsC2S;
import com.stonebreak.network.packet.world.BlockToggleC2S;
import com.stonebreak.network.packet.world.CheatsSetC2S;
import com.stonebreak.network.packet.world.TimeSetC2S;
import com.stonebreak.network.packet.world.WeatherSetC2S;
import com.stonebreak.player.appearance.PlayerAppearance;
import com.stonebreak.world.save.model.PlayerData;
import com.stonebreak.world.save.serialization.JsonPlayerSerializer;
import com.stonebreak.world.weather.WeatherMode;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.UnaryOperator;

/** What players say, and what they say of themselves: chat and commands, the world's settings, their builds and their looks. */
final class TalkScenes {

    static final List<Scene> ALL = List.of(new Words(), new Builds(), new Looks());

    private TalkScenes() {
    }

    /** Lines of all kinds from the host and a guest, with cheats off and on; time, weather and cheats, which are the host's. */
    private static final class Words extends Steps {
        private static final List<String> COMMANDS = List.of("/obtain", "/obtain stonebreak:dirt", "/obtain nothing 3", "/obtain stonebreak:stick x", "/obtain stonebreak:stick 0", "/obtain stonebreak:stick -2", "/obtain stonebreak:stick 1000",
            "/OBTAIN stonebreak:stick 7", "/obtain cobblestone 2", "/obtain stonebreak:sword 2 and more", "/obtain stonebreak:stick 99999999999", "/pvp", "/pvp on", "/pvp", "/pvp off", "/pvp maybe", "/pvp TRUE", "/pvp disable",
            "/invincible", "/invincible", "/invincible on", "/invincible off", "/invincible 1", "/invincible 0", "/invincible perhaps", "/level", "/level 5", "/level x", "/level 0", "/level 1001", "/level 1", "/level 1000", "/ obtain stonebreak:stick",
            "/", "/nonsense 1 2", "obtain stonebreak:stick");

        Words() { super("words", 2); }

        @Override
        protected void write() {
            step(() -> begin(8, false));
            step(() -> s.say("hello"), () -> o.say("  hello back  "), () -> o.say(""), () -> o.say("   "), () -> o.say("a\tb\nc\u0007d"),
                () -> s.say("\u00e4\u00f6\u00fc \u20ac \ud83d\ude00 \u4f60\u597d"), () -> s.say("x".repeat(256)));
            pause(100);
            step(() -> {
                for (int i = 0; i < 11; i++) o.send(new ChatMessageC2S("line " + i));
            });
            pause(200);
            // what needs cheats, without them
            for (String line : List.of("/obtain stonebreak:stick 3", "/level 7", "/invincible on", "/invincible off", "/invincible", "/pvp on", "/pvp")) {
                step(() -> s.say(line), () -> o.say(line));
                pause(18);
            }
            step(() -> o.send(new CheatsSetC2S(true)), () -> o.send(new TimeSetC2S(6_000)), () -> o.send(new WeatherSetC2S(WeatherMode.STORM, true)),
                () -> o.send(new WeatherSetC2S(WeatherMode.STORM, false)));
            step(() -> s.send(new CheatsSetC2S(true)), () -> o.send(new CheatsSetC2S(false)));
            for (int i = 0; i < COMMANDS.size(); i++) {
                String line = COMMANDS.get(i);
                int n = i;
                step(() -> (n % 2 == 0 ? s : o).say(line));
                pause(10);
            }
            step(() -> s.send(new TimeSetC2S(-5)), () -> s.send(new TimeSetC2S(Long.MAX_VALUE)), () -> s.send(new TimeSetC2S(24_000L * 9 + 1_000)));
            for (WeatherMode mode : WeatherMode.values()) step(() -> s.send(new WeatherSetC2S(mode, true)), () -> s.send(new WeatherSetC2S(mode, false)));
            step(() -> s.at(4, 0, 4, 0f), () -> s.send(new WeatherSetC2S(WeatherMode.STORM, false)), () -> s.send(new WeatherSetC2S(WeatherMode.AUTO, true)),
                () -> s.send(new CheatsSetC2S(false)));
            pause(40);
        }
    }

    /** Reports of what was spent and done: what may be, what may not, what is taken back in time and too late, and lies. */
    private static final class Builds extends Steps {
        private int reports;

        Builds() { super("builds", 2); }

        private void send(Stage who, boolean provisional, String json) {
            who.send(new PlayerPrefsC2S(++reports, provisional, json));
        }

        private static String json(PlayerData data) {
            return new String(new JsonPlayerSerializer().serialize(data), StandardCharsets.UTF_8);
        }

        /** The guest reports what the server has of him, but for this. */
        private void report(boolean provisional, UnaryOperator<PlayerData.Builder> but) {
            send(o, provisional, json(but.apply(held()).build()));
        }

        private PlayerData.Builder held() {
            return new PlayerData.Builder(o.self().progressionBaseline()).lastSaved(LocalDateTime.of(2027, 1, 1, 0, 0)).clientSecret(null);
        }

        private Runnable says(UnaryOperator<PlayerData.Builder> but) { return () -> report(false, but); }

        private Runnable tries(UnaryOperator<PlayerData.Builder> but) { return () -> report(true, but); }

        /** With this put in the place of that in the text: for what no record can hold. */
        private Runnable writes(String that, String in) {
            return () -> send(o, false, json(held().build()).replaceFirst(that, in));
        }

        private PlayerData now() { return o.self().progressionBaseline(); }

        private <V> Map<String, V> with(Map<String, V> map, String key, V value) {
            Map<String, V> out = new HashMap<>(map);
            out.put(key, value);
            return out;
        }

        private static <V> Map<String, V> many(int count, V value) {
            Map<String, V> out = new TreeMap<>();
            for (int i = 0; i < count; i++) out.put("key" + i, value);
            return out;
        }

        private int[] scores(int which, int more) {
            int[] out = now().getAbilityScores().clone();
            out[which] += more;
            return out;
        }

        @Override
        protected void write() {
            step(() -> {
                reports = 0;
                begin(8, false);
            });
            // nothing new; lies about what the server counts; no record at all
            step(says(b -> b), says(b -> b.level(50).xp(900).remainingCp(99).remainingSp(99).remainingFp(99).remainingAp(99).health(1f)),
                () -> send(o, false, ""), () -> send(o, false, "{"), () -> send(o, false, "[1, 2]"), () -> send(o, false, "{}"),
                () -> send(o, false, "\u00e4".repeat(40_000)), writes("\"xp\": 0", "\"xp\": \"much\""));
            // ranks: one more, more than there are points, more than one takes, a talent there is not, another class
            step(says(b -> b.spentAbilityCp(with(now().getSpentAbilityCp(), "berserker:p0:0", 2))),
                says(b -> b.spentAbilityCp(with(now().getSpentAbilityCp(), "berserker:p0:0", 8))),
                says(b -> b.spentAbilityCp(with(now().getSpentAbilityCp(), "berserker:p0:0", 9))),
                says(b -> b.spentAbilityCp(with(now().getSpentAbilityCp(), "berserker:p7:0", 1))),
                says(b -> b.spentAbilityCp(with(now().getSpentAbilityCp(), "wizard:p0:0", 1))), says(b -> b.spentAbilityCp(Map.of())),
                says(b -> b.spentAbilityCp(with(now().getSpentAbilityCp(), "berserker:p0:0", -1))),
                says(b -> b.spentAbilityCp(with(now().getSpentAbilityCp(), "monk:p0:0", 1))),
                says(b -> b.spentAbilityCp(with(now().getSpentAbilityCp(), "monk:p0:0", 1)).classInvestmentOrder(List.of("berserker", "monk"))),
                says(b -> b.classInvestmentOrder(List.of("monk", "berserker", "monk"))),
                says(b -> b.classInvestmentOrder(List.of("monk", "berserker", "rogue"))), says(b -> b.classInvestmentOrder(null)),
                says(b -> b.classInvestmentOrder(List.of("a", "b", "c", "d", "e", "f", "g"))), says(b -> b.selectedClassId("wizard")),
                says(b -> b.selectedClassId(null)),
                says(b -> b.selectedClassId("berserker")));
            // skills, weapons, feats
            step(says(b -> b.skillLevels(with(now().getSkillLevels(), "stealth", 2))), says(b -> b.skillLevels(with(now().getSkillLevels(), "alchemy", 2))),
                says(b -> b.skillLevels(with(now().getSkillLevels(), "stealth", 1))), says(b -> b.skillLevels(with(now().getSkillLevels(), "", 1))),
                says(b -> b.skillLevels(with(now().getSkillLevels(), "k".repeat(65), 0))), says(b -> b.skillLevels(many(65, 0))),
                says(b -> b.skillLevels(with(now().getSkillLevels(), "proficiency.ranged", 1))),
                says(b -> b.skillLevels(with(now().getSkillLevels(), "proficiency.ranged", 2))),
                says(b -> b.skillLevels(with(now().getSkillLevels(), "proficiency.one_handed", 1))),
                says(b -> b.skillLevels(with(now().getSkillLevels(), "alchemy", -3))));
            step(says(b -> b.acquiredFeatIds(Set.of("flying"))), says(b -> b.acquiredFeatIds(Set.of("double_jump"))), says(b -> b.acquiredFeatIds(Set.of())),
                says(b -> b.acquiredFeatIds(Set.of("double_jump", "flying"))));
            // scores: nothing left to raise them with, and lowering is taking back
            step(says(b -> b.abilityScores(scores(0, 1))), says(b -> b.abilityScores(scores(0, -1))), says(b -> b.abilityScores(scores(1, 90))),
                says(b -> b.abilityScores(scores(1, -40))), writes("\"abilityScores\": \\[[^\\]]*\\]", "\"abilityScores\": [10, 10]"));
            // what was seen and counted only grows
            step(says(b -> b.statKillsByEntityType(Map.of("COW", 3L, "SHEEP", 1L)).discoveredVariantsByEntityType(Map.of("COW", Set.of("angus", "highland"))).discoveredWeaknessEntityTypes(Set.of("GOBLIN"))),
                says(b -> b.statKillsByEntityType(Map.of("COW", 2L))), says(b -> b.statKillsByEntityType(Map.of("GOBLIN", 1L))),
                says(b -> b.statKillsByEntityType(Map.of("GOBLIN", -1L))), says(b -> b.statKillsByEntityType(many(129, 1L))),
                says(b -> b.statKillsByEntityType(many(127, 1L))), says(b -> b.discoveredVariantsByEntityType(Map.of("COW", Set.of("angus")))),
                says(b -> b.discoveredVariantsByEntityType(Map.of("SHEEP", Set.of("white")))),
                says(b -> b.discoveredVariantsByEntityType(Map.of("SHEEP", many(65, 1).keySet()))),
                says(b -> b.discoveredVariantsByEntityType(Map.of("SHEEP", Set.of("v".repeat(65), "white")))), says(b -> b.discoveredWeaknessEntityTypes(Set.of())),
                says(b -> b.discoveredWeaknessEntityTypes(Set.of("GOBLIN", "w".repeat(80)))),
                says(b -> b.discoveredWeaknessEntityTypes(with(many(129, 1), "GOBLIN", 1).keySet())),
                says(b -> b.discoveredWeaknessEntityTypes(Set.of("GOBLIN", "COW"))));
            step(writes("\"entitiesKilled\": 0", "\"entitiesKilled\": 12"), writes("\"entitiesKilled\": 12", "\"entitiesKilled\": 11"),
                writes("\"distanceWalked\": [0-9.]+", "\"distanceWalked\": 250.5"), writes("\"distanceWalked\": [0-9.]+", "\"distanceWalked\": 250.25"),
                writes("\"distanceSprinted\": [0-9.]+", "\"distanceSprinted\": 7.5"), writes("\"distanceSprinted\": [0-9.]+", "\"distanceSprinted\": 7.0"),
                writes("\"damageDealt\": [0-9.]+", "\"damageDealt\": -0.5"), writes("\"totalDistance\": [0-9.]+", "\"totalDistance\": -1.0"),
                writes("\"distanceInAir\": [0-9.]+", "\"distanceInAir\": -1.0"), writes("\"timeInAir\": [0-9.]+", "\"timeInAir\": -1.0"),
                writes("\"timeFishing\": [0-9.]+", "\"timeFishing\": -1.0"), writes("\"itemsCrafted\": 0", "\"itemsCrafted\": -1"),
                writes("\"bassCaught\": 0", "\"bassCaught\": -1"), writes("\"timeFishing\": [0-9.]+", "\"timeFishing\": 1.0E3"));
            // the sheet is open: spending and taking back, until it is closed or something is struck
            step(() -> s.send(new CheatsSetC2S(true)), () -> o.say("/level 12"));
            step(tries(b -> b.spentAbilityCp(with(now().getSpentAbilityCp(), "berserker:p0:0", 6))),
                tries(b -> b.spentAbilityCp(with(now().getSpentAbilityCp(), "berserker:p0:0", 2))),
                tries(b -> b.spentAbilityCp(with(now().getSpentAbilityCp(), "berserker:p0:0", 1))),
                tries(b -> b.spentAbilityCp(with(now().getSpentAbilityCp(), "berserker:p1:0", 3))),
                says(b -> b.spentAbilityCp(with(now().getSpentAbilityCp(), "berserker:p1:0", 2))), says(b -> b),
                says(b -> b.spentAbilityCp(with(now().getSpentAbilityCp(), "berserker:p1:0", 2))));
            step(tries(b -> b.skillLevels(with(now().getSkillLevels(), "history", 5))),
                () -> o.send(new EntityDamageC2S(5, 1f, (byte) 1, (byte) 0, (byte) 0, false)),
                tries(b -> b.skillLevels(with(now().getSkillLevels(), "history", 4))));
            // a second and a third class cost more; weapons are paid for with what the first one taught
            step(says(b -> b.spentAbilityCp(with(now().getSpentAbilityCp(), "monk:p0:0", 4)).classInvestmentOrder(List.of("berserker", "monk"))),
                says(b -> b.spentAbilityCp(with(now().getSpentAbilityCp(), "rogue:p0:0", 3)).classInvestmentOrder(List.of("berserker", "monk", "rogue"))),
                says(b -> b.classInvestmentOrder(List.of("monk", "rogue", "berserker"))),
                says(b -> b.skillLevels(with(now().getSkillLevels(), "proficiency.ranged", 2))),
                says(b -> b.skillLevels(with(now().getSkillLevels(), "proficiency.two_handed", 4))),
                says(b -> b.skillLevels(with(now().getSkillLevels(), "proficiency.unarmed", 1))),
                says(b -> b.spentAbilityCp(with(now().getSpentAbilityCp(), "berserker:p0:0", 8))),
                says(b -> b.skillLevels(with(now().getSkillLevels(), "proficiency.unarmed", 1))));
            // creative: he breaks at once, but pays for what he builds; and the spectator; then without cheats none of it
            step(says(b -> b.gameMode(1).flightEnabled(true).flying(true)), () -> o.slot(0, some(BlockType.DIRT, 1)),
                () -> o.place(x + 1, y, z + 2, BlockType.DIRT), () -> o.place(x + 2, y, z + 2, BlockType.DIRT), () -> o.finishBreak(x + 1, y, z + 2),
                () -> o.finishBreak(x + 1, y - 1, z + 2),
                () -> o.finishBreak(x + 2, y - 1, z + 2), says(b -> b.gameMode(7).spectator(true)), () -> s.set(x, y, z + 3, BlockType.BED),
                () -> s.send(new TimeSetC2S(14_000)), () -> o.send(new BlockToggleC2S(x, y, z + 3, o.seq())),
                says(b -> b.gameMode(0).spectator(false).flightEnabled(false).flying(false)),
                () -> s.send(new CheatsSetC2S(false)), says(b -> b.gameMode(1).spectator(true)), () -> o.finishBreak(x - 1, y - 1, z + 2));
            // what a report says of things is not read; one that is too long is not taken
            step(says(b -> {
                com.stonebreak.items.ItemStack[] riches = new com.stonebreak.items.ItemStack[36];
                java.util.Arrays.fill(riches, some(ItemType.SWORD, 1));
                return b.inventory(riches).selectedHotbarSlot(7).position(1000, 100, 1000);
            }), says(b -> b.discoveredVariantsByEntityType(big())));
            // the host is held to the same
            step(() -> send(s, false, json(new PlayerData.Builder(s.self().progressionBaseline()).lastSaved(LocalDateTime.of(2027, 1, 1, 0, 0)).spentAbilityCp(Map.of("berserker:p0:0", 40)).build())));
            pause(10);
        }

        private static Map<String, Set<String>> big() {
            Map<String, Set<String>> out = new HashMap<>();
            for (int i = 0; i < 20; i++) out.put("KIND" + i, many(60, 1).keySet().stream().map(k -> k + "v".repeat(20)).collect(java.util.stream.Collectors.toCollection(java.util.TreeSet::new)));
            out.put("COW", Set.of("angus", "highland"));
            return out;
        }
    }

    /** Looks: changed, offered, refused by the catalogue, and too many at once. */
    private static final class Looks extends Steps {

        Looks() { super("looks", 2); }

        private static void ask(Stage who, PlayerAppearance look, boolean offer) {
            who.send(new PlayerAppearanceC2S(look.toBinary(), offer));
        }

        private PlayerAppearance his() { return o.self().appearance(); }

        @Override
        protected void write() {
            step(() -> begin(6, false));
            step(() -> ask(o, his().withItem("hat", "TOP_HAT"), false), () -> ask(o, his().withItem("hat", "PIRATE_HAT"), true),
                () -> ask(s, PlayerAppearance.defaults().withTint("hair_tint", 0x112233).withItem("accessory", "GOLD_EARRING"), false),
                () -> ask(o, his().withItem("hat", "MALE_HAIR_1"), false), () -> ask(o, his().withItem("hat", "CROWN"), false),
                () -> ask(o, his().withItem("shirt", null), false), () -> ask(o, his().withItem("tail", "TOP_HAT"), false),
                () -> ask(o, his().withTint("nose_tint", 3), false), () -> o.send(new PlayerAppearanceC2S(new byte[0], false)),
                () -> o.send(new PlayerAppearanceC2S("no look".getBytes(StandardCharsets.UTF_8), false)),
                () -> o.send(new PlayerAppearanceC2S("{\"hat\": \"TOP_HAT\"}".getBytes(StandardCharsets.UTF_8), false)),
                () -> o.send(new PlayerAppearanceC2S(new PlayerAppearance(Map.of("hat", "BANDANA_RED"), Map.of(), Map.of()).toBinary(), false)));
            pause(120);
            during(3, n -> {
                for (int i = 0; i < 6; i++) ask(o, PlayerAppearance.defaults().withTint("skin_tint", n * 100 + i), false);
            });
            pause(15);
            step(() -> ask(o, PlayerAppearance.defaults(), false));
            pause(5);
        }
    }
}
