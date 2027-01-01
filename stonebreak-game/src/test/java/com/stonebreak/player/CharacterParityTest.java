package com.stonebreak.player;

import com.stonebreak.frozen.FrozenCharacterStats;
import com.stonebreak.items.weapon.WeaponGroup;
import com.stonebreak.rpg.backgrounds.BackgroundDefinition;
import com.stonebreak.rpg.backgrounds.BackgroundRegistry;
import com.stonebreak.rpg.classes.ClassRegistry;
import com.stonebreak.rpg.classes.PlayerClassDefinition;
import com.stonebreak.rpg.proficiency.ProficiencyRank;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A character of libstonebreak against the Java it was: both live the same random lives, made of everything a player, a save, the server and a
 * background can do to one, and after each step every answer of the two is the same, the order of every map included.
 */
class CharacterParityTest {

    private static final String[] SKILLS = {"acrobatics", "alchemy", "stealth", "tinkering", "mining", "AaAa", "BBBB", "AaBB", "BBAa", "höhe", "\uD83D\uDE00",
            "proficiency.one_handed", "proficiency.ONE_handed", "proficiency.nothing", "Proficiency.ranged", "a\"b\\c"};
    private static final String[] FEATS = {"double_jump", "quick", "tough", "AaBB", "BBAa", "keen"};
    private static final List<String> KEYS = keys();

    private final Random random = new Random(481);
    /** How often each thing happened, so that the test shows that it tries what it says. */
    private final Map<String, Integer> happened = new TreeMap<>();

    private static List<String> keys() {
        List<String> keys = new ArrayList<>();
        for (PlayerClassDefinition c : ClassRegistry.ALL) {
            // The same few classes again and again, or no life would open the higher tiers.
            if (keys.size() < 24) keys.addAll(ClassRegistry.keysOf(c));
        }
        keys.addAll(List.of("berserker:0", "ranger:2", "ranger:9", "nobody:p0:0", "berserker:p7:0", "berserker:p0:4", "berserker:p+0:0", "berserker:p00:0", "berserker:p0:0:",
                "berserker:p0", "p0:0", ":p0:0", "", "monk", "illusionist:p1:0", "arcanist:p2:0", "monk:p1:1"));
        return keys;
    }

    private <T> T any(List<T> of) {
        return of.get(random.nextInt(of.size()));
    }

    private String any(String[] of) {
        return of[random.nextInt(of.length)];
    }

    /** The two, and what each of them told its player. */
    private final class Pair {
        final int[] told = new int[2];
        String last = "";
        final CharacterStats is = new CharacterStats(player(0));
        final FrozenCharacterStats was = new FrozenCharacterStats(player(1));
        CharacterStats.RpgSnapshot isBefore = is.snapshotRpgState();
        FrozenCharacterStats.RpgSnapshot wasBefore = was.snapshotRpgState();

        private Player player(int who) {
            Player p = Mockito.mock(Player.class, Mockito.withSettings().stubOnly());
            Mockito.doAnswer(call -> told[who]++).when(p).updateDerivedStats();
            return p;
        }

        /** Does the same to both: the same answer, or both refuse. */
        void both(String what, Function<CharacterStats, Object> now, Function<FrozenCharacterStats, Object> then) {
            Arrays.fill(told, 0);
            Object a = answer(now, is), b = answer(then, was);
            assertEquals(b, a, what);
            if (!List.of("has", "lock", "rank", "ranks", "price", "class").contains(what)) last = last + " " + what + "=" + b;
            assertEquals(told[1] > 0, told[0] > 0, what + " tells the player");
            if (Boolean.TRUE.equals(b)) happened.merge(what, 1, Integer::sum);
            if (Boolean.FALSE.equals(b)) happened.merge("no " + what, 1, Integer::sum);
        }

        private <C> Object answer(Function<C, Object> call, C on) {
            try {
                return call.apply(on);
            } catch (IllegalStateException | IndexOutOfBoundsException | NumberFormatException refused) {
                happened.merge("refused", 1, Integer::sum);
                return "refused";
            }
        }

        void same(String after) {
            assertEquals(new String(was.toCreationJson()), new String(is.toCreationJson()), after);
            assertEquals(new ArrayList<>(was.getSpentAbilityCp().entrySet()), new ArrayList<>(is.getSpentAbilityCp().entrySet()), after);
            assertEquals(new ArrayList<>(was.getSkillLevels().entrySet()), new ArrayList<>(is.getSkillLevels().entrySet()), after);
            assertEquals(new ArrayList<>(was.getAcquiredFeatIds()), new ArrayList<>(is.getAcquiredFeatIds()), after);
            assertEquals(was.getFeats(), is.getFeats(), after);
            assertEquals(was.getClassInvestmentOrder(), is.getClassInvestmentOrder(), after);
            assertEquals(was.getSelectedClassId(), is.getSelectedClassId(), after);
            assertEquals(was.getCharacterClass(), is.getCharacterClass(), after);
            assertEquals(was.getSelectedBackground(), is.getSelectedBackground(), after);
            assertArrayEquals(numbers(was), numbers(is), after);
            assertArrayEquals(was.getAbilityScores(), is.getAbilityScores(), after);
            for (float[] f : new float[][]{{was.computeMaxHealth(), is.computeMaxHealth()}, {was.computeMaxStamina(), is.computeMaxStamina()},
                    {was.computeMaxMana(), is.computeMaxMana()}, {was.computeManaRegen(), is.computeManaRegen()}}) {
                assertEquals(Float.floatToRawIntBits(f[0]), Float.floatToRawIntBits(f[1]), after);
            }
            assertEquals(was.canUndo(), is.canUndo(), after);
            assertEquals(was.hasChangedSince(wasBefore), is.hasChangedSince(isBefore), after);
            for (WeaponGroup g : WeaponGroup.values()) {
                assertEquals(was.getProficiency(g), is.getProficiency(g), after);
                assertEquals(was.canTrainWeapon(g), is.canTrainWeapon(g), after);
            }
        }

        private int[] numbers(CharacterStats c) {
            return new int[]{c.getLevel(), c.getXp(), c.getXpForNextLevel(), c.getRemainingCp(), c.getRemainingSkillPoints(), c.getRemainingFeatPoints(),
                    c.getRemainingAp(), c.getRemainingWtp(), c.earnedWtp(), c.spentWtp(), c.derivedSpentCp(), c.getLedgerVersion(), c.getStrength(), c.getDexterity(),
                    c.getConstitution(), c.getIntelligence(), c.getWisdom()};
        }

        private int[] numbers(FrozenCharacterStats c) {
            return new int[]{c.getLevel(), c.getXp(), c.getXpForNextLevel(), c.getRemainingCp(), c.getRemainingSkillPoints(), c.getRemainingFeatPoints(),
                    c.getRemainingAp(), c.getRemainingWtp(), c.earnedWtp(), c.spentWtp(), c.derivedSpentCp(), c.getLedgerVersion(), c.getStrength(), c.getDexterity(),
                    c.getConstitution(), c.getIntelligence(), c.getWisdom()};
        }

        void sameOf(String key) {
            both("has", c -> c.hasAbility(key), c -> c.hasAbility(key));
            both("lock", c -> c.lockReason(key), c -> c.lockReason(key));
            both("removable", c -> c.canRemoveRank(key), c -> c.canRemoveRank(key));
            both("rank", c -> c.getRank(key), c -> c.getRank(key));
            String id = key.contains(":") ? key.substring(0, key.indexOf(':')) : key;
            both("ranks", c -> c.getClassRanks(id), c -> c.getClassRanks(id));
            both("price", c -> c.getCpCostPerRank(id), c -> c.getCpCostPerRank(id));
            both("class", c -> c.hasClass(id), c -> c.hasClass(id));
        }
    }

    private Map<String, Integer> some(List<String> names, int most) {
        Map<String, Integer> out = new HashMap<>();
        for (int i = random.nextInt(14); i > 0; i--) out.put(any(names), random.nextInt(most));
        return out;
    }

    /** A save: broken ones, ones from before several classes, and ones with ranks in abilities. */
    private void load(Pair p) {
        List<String> order = null;
        if (random.nextBoolean()) {
            order = new ArrayList<>();
            for (PlayerClassDefinition c : ClassRegistry.ALL) if (random.nextInt(3) == 0) order.add(random.nextInt(order.size() + 1), c.id());
        }
        List<String> classes = order;
        Map<String, Integer> ranks = some(KEYS, 6), skills = some(List.of(SKILLS), 4);
        ranks.remove("");
        Set<String> feats = new HashSet<>();
        for (int i = random.nextInt(5); i > 0; i--) feats.add(any(FEATS));
        int[] scores = random.nextInt(4) == 0 ? null : random.ints(random.nextInt(6) == 0 ? 5 : 6, 1, 21).toArray();
        int cp = random.nextInt(60), sp = random.nextInt(20), fp = random.nextInt(4), ap = random.nextInt(28), level = random.nextInt(25) - 1, xp = random.nextInt(300) - 20;
        String id = random.nextInt(3) == 0 ? null : any(ClassRegistry.ALL).id();
        p.both("load", c -> {
            c.restore(id, classes, ranks, skills, feats, cp, sp, fp, scores, ap, level, xp);
            return true;
        }, c -> {
            c.restore(id, classes, ranks, skills, feats, cp, sp, fp, scores, ap, level, xp);
            return true;
        });
    }

    private void step(Pair p) {
        String key = any(KEYS), skill = any(SKILLS), feat = any(FEATS);
        int n = random.nextInt(8) - 1;
        WeaponGroup group = WeaponGroup.values()[random.nextInt(4)];
        switch (random.nextInt(34)) {
            case 0 -> { int xp = random.nextInt(900) - 50; p.both("xp", c -> { c.addXp(xp); return true; }, c -> { c.addXp(xp); return true; }); }
            case 1 -> { int level = random.nextInt(40) - 1; p.both("level", c -> { c.setLevel(level); return true; }, c -> { c.setLevel(level); return true; }); }
            case 2 -> {
                List<String> held = new ArrayList<>(p.was.getSpentAbilityCp().keySet());
                String of = held.isEmpty() ? key : any(held);
                p.both("remove", c -> c.removeRank(of), c -> c.removeRank(of));
            }
            case 3, 4 -> p.both("skill", c -> { c.investSkillPoint(skill); return true; }, c -> { c.investSkillPoint(skill); return true; });
            case 5 -> p.both("feat", c -> { boolean open = c.canAcquireFeat(feat); c.acquireFeat(feat); return open; },
                    c -> { boolean open = c.canAcquireFeat(feat); c.acquireFeat(feat); return open; });
            case 6 -> p.both("raise", c -> { c.incrementAbilityScore(n); return true; }, c -> { c.incrementAbilityScore(n); return true; });
            case 7 -> p.both("lower", c -> { c.decrementAbilityScore(n); return true; }, c -> { c.decrementAbilityScore(n); return true; });
            case 8, 9 -> p.both("train", c -> c.trainWeapon(group), c -> c.trainWeapon(group));
            case 10 -> {
                ProficiencyRank rank = ProficiencyRank.values()[random.nextInt(4)];
                p.both("set rank", c -> { c.setProficiency(group, rank); return true; }, c -> { c.setProficiency(group, rank); return true; });
            }
            case 11 -> {
                BackgroundDefinition b = random.nextBoolean() ? any(BackgroundRegistry.ALL)
                        : new BackgroundDefinition("x", "X", "", random.nextBoolean() ? null : new int[]{-30, 1, 2, 3, -1, 0}, new String[0], some(List.of(SKILLS), 3));
                p.both("background", c -> { c.applyBackground(b); return true; }, c -> { c.applyBackground(b); return true; });
            }
            case 12, 13 -> p.both("undo", CharacterStats::undoLastAllocation, FrozenCharacterStats::undoLastAllocation);
            case 14 -> { if (random.nextInt(4) == 0) p.both("forget", c -> { c.clearUndoHistory(); return true; }, c -> { c.clearUndoHistory(); return true; }); }
            case 15 -> { p.isBefore = p.is.snapshotRpgState(); p.wasBefore = p.was.snapshotRpgState(); }
            case 16 -> { if (random.nextInt(3) == 0) p.both("put back", c -> { c.restoreRpgState(p.isBefore); return true; }, c -> { c.restoreRpgState(p.wasBefore); return true; }); }
            case 17, 18, 19 -> p.both("refund rank", c -> c.refundSessionRank(key, p.isBefore), c -> c.refundSessionRank(key, p.wasBefore));
            case 20 -> p.both("refund skill", c -> c.refundSessionSkillPoint(skill, p.isBefore), c -> c.refundSessionSkillPoint(skill, p.wasBefore));
            case 21 -> p.both("refund weapon", c -> c.refundSessionWeaponRank(group, p.isBefore), c -> c.refundSessionWeaponRank(group, p.wasBefore));
            case 22 -> p.both("refund feat", c -> c.refundSessionFeat(feat, p.isBefore), c -> c.refundSessionFeat(feat, p.wasBefore));
            case 23 -> p.both("refund score", c -> c.refundSessionAbilityPoint(n, p.isBefore), c -> c.refundSessionAbilityPoint(n, p.wasBefore));
            case 24 -> {
                int[] v = random.ints(6, -2, 40).toArray();
                p.both("server", c -> { c.applyServerProgression(v[0], v[1], v[2], v[3], v[4], v[5]); return true; },
                        c -> { c.applyServerProgression(v[0], v[1], v[2], v[3], v[4], v[5]); return true; });
            }
            case 25 -> { String id = random.nextBoolean() ? null : any(KEYS).split(":")[0]; p.both("pick", c -> { c.selectClass(id); return true; }, c -> { c.selectClass(id); return true; }); }
            case 26 -> { String id = random.nextBoolean() ? "merc\"enary\\" : null; p.both("name", c -> { c.setSelectedBackground(id); return true; }, c -> { c.setSelectedBackground(id); return true; }); }
            case 27 -> { if (random.nextInt(3) == 0) load(p); }
            case 28 -> {
                // Somebody else's record comes in, sometimes an older one or a damaged one.
                Pair other = new Pair();
                load(other);
                String json = new String(other.was.toCreationJson(), java.nio.charset.StandardCharsets.UTF_8);
                if (random.nextInt(3) == 0) json = json.replaceAll("\"classOrder\":\\[[^]]*],", "");
                if (random.nextInt(5) == 0) json = json.replace("\"remainingSp\":", "\"remainingSp\" : 99999999999");
                if (random.nextInt(5) == 0) json = json.replace("\"abilityScores\":[", "\"abilityScores\" : [ x, ");
                if (random.nextInt(5) == 0) json = json.substring(0, random.nextInt(json.length()));
                byte[] bytes = json.getBytes(java.nio.charset.StandardCharsets.UTF_8);
                p.both("join", c -> { c.applyFromJoinData(bytes); return true; }, c -> { c.applyFromJoinData(bytes); return true; });
            }
            default -> p.both("add", c -> c.addRank(key), c -> c.addRank(key));
        }
        p.sameOf(any(KEYS));
    }

    @Test
    void livesAreTheSame() {
        for (int life = 0; life < 60; life++) {
            Pair p = new Pair();
            p.both("level", c -> { c.setLevel(20); return true; }, c -> { c.setLevel(20); return true; });
            for (int i = 0; i < 250; i++) {
                step(p);
                p.same("life " + life + ", step " + i + p.last);
                p.last = "";
            }
            KEYS.forEach(p::sameOf);
        }
        for (String what : List.of("add", "no add", "remove", "no remove", "feat", "train", "no train", "undo", "refund rank", "no refund rank", "refund skill", "refund weapon",
                "refund feat", "refund score", "put back", "load", "join", "has")) {
            assertTrue(happened.getOrDefault(what, 0) >= 20, what + " hardly happened: " + happened);
        }
        assertTrue(happened.get("refused") >= 2, "nothing was refused: " + happened);
    }

    /** A rank that others stand on: they go with it, unless weapons are trained with what would go. */
    @Test
    void refundsTakeWhatStandsOnARank() {
        int cascades = 0, kept = 0;
        for (int life = 0; life < 150; life++) {
            Pair p = new Pair();
            p.both("level", c -> { c.setLevel(30); return true; }, c -> { c.setLevel(30); return true; });
            List<String> keys = ClassRegistry.keysOf(ClassRegistry.ALL.get(life % 6));
            for (int i = 0; i < 70; i++) {
                String key = any(keys);
                p.both("add", c -> c.addRank(key), c -> c.addRank(key));
                WeaponGroup group = WeaponGroup.values()[random.nextInt(4)];
                if (life % 2 == 0) p.both("train", c -> c.trainWeapon(group), c -> c.trainWeapon(group));
                if (i == 20 + life % 40) {
                    p.isBefore = p.is.snapshotRpgState();
                    p.wasBefore = p.was.snapshotRpgState();
                }
            }
            for (int i = 0; i < 25; i++) {
                String key = any(keys);
                int before = p.was.derivedSpentCp();
                boolean mine = p.was.getRank(key) > p.wasBefore.spentAbilityCp().getOrDefault(key, 0);
                p.both("refund rank", c -> c.refundSessionRank(key, p.isBefore), c -> c.refundSessionRank(key, p.wasBefore));
                if (before - p.was.derivedSpentCp() > 1) cascades++;
                if (mine && before == p.was.derivedSpentCp()) kept++;
                p.same("life " + life + ", refund " + i);
            }
        }
        assertTrue(cascades >= 20, "cascades: " + cascades);
        assertTrue(kept >= 20, "refused, as weapons are trained with it: " + kept);
    }

    @Test
    void recordsThatAreNoCharactersYet() {
        for (int i = 0; i < 3000; i++) {
            Map<String, Integer> ranks = some(KEYS, 9), skills = some(List.of(SKILLS), 5);
            List<String> order = new ArrayList<>();
            for (int k = random.nextInt(5); k > 0; k--) order.add(any(KEYS).split(":")[0]);
            assertEquals(FrozenCharacterStats.cpCostOf(ranks, order), CharacterStats.cpCostOf(ranks, order));
            assertEquals(FrozenCharacterStats.earnedWtp(ranks, order), CharacterStats.earnedWtp(ranks, order));
            assertEquals(FrozenCharacterStats.spentWtp(skills), CharacterStats.spentWtp(skills));
            assertEquals(FrozenCharacterStats.classRanksIn(ranks, "berserker"), CharacterStats.classRanksIn(ranks, "berserker"));
            int[] scores = random.ints(6, 1, 20).toArray(), bonuses = random.nextInt(4) == 0 ? null : random.ints(6, -25, 5).toArray();
            assertArrayEquals(FrozenCharacterStats.withBackgroundBonuses(scores, bonuses), CharacterStats.withBackgroundBonuses(scores, bonuses));
            BackgroundDefinition b = random.nextInt(5) == 0 ? null : new BackgroundDefinition("x", "X", "", bonuses, new String[0], some(List.of(SKILLS), 3));
            assertEquals(new ArrayList<>(FrozenCharacterStats.withBackgroundSkills(skills, b).entrySet()), new ArrayList<>(CharacterStats.withBackgroundSkills(skills, b).entrySet()));
        }
        for (int level = -3; level < 300; level++) {
            assertEquals(FrozenCharacterStats.grantedCp(level), CharacterStats.grantedCp(level));
            assertEquals(FrozenCharacterStats.grantedSp(level), CharacterStats.grantedSp(level));
            assertEquals(FrozenCharacterStats.grantedFp(level), CharacterStats.grantedFp(level));
            assertEquals(FrozenCharacterStats.cpCostForSlot(level), CharacterStats.cpCostForSlot(level));
            assertEquals(new FrozenCharacterStats(null).getModifier(level), new CharacterStats(null).getModifier(level));
        }
    }
}
