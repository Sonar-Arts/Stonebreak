package com.stonebreak.world.save.serialization;

import com.stonebreak.player.combat.magic.runes.RuneCounts;
import com.stonebreak.player.combat.magic.runes.RunePouch;
import com.stonebreak.player.combat.magic.runes.RunePouchSnapshot;
import com.stonebreak.player.combat.magic.runes.SpellPattern;
import com.stonebreak.world.save.model.PlayerData;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

import static com.stonebreak.player.combat.magic.runes.RuneType.*;
import static org.junit.jupiter.api.Assertions.*;

/** The rune pouch survives player.json, and old or damaged saves read forgivingly. */
class RunePouchPersistenceTest {

    private static final JsonPlayerSerializer serializer = new JsonPlayerSerializer();

    private static RunePouchSnapshot sample() {
        RunePouch p = new RunePouch();
        p.restore(RunePouchSnapshot.EMPTY
                .withFresh(RuneCounts.EMPTY.plus(FIRE, 3).plus(PROJECTILE, 2))
                .withStable(RuneCounts.EMPTY.plus(WATER, 4).plus(DURATION, 1))
                .withLastRestDay(12));
        p.redesign(0, SpellPattern.of(FIRE, PROJECTILE));       // fills from the fresh pool
        p.redesign(2, SpellPattern.of(WATER, DURATION, RADIUS)); // stabilized Water + Duration; no Radius held
        p.chooseCantrip(LUMINOSITY);
        return p.snapshot();
    }

    private static String json(PlayerData data) {
        return new String(serializer.serialize(data), StandardCharsets.UTF_8);
    }

    private static PlayerData read(String json) {
        return serializer.deserialize(json.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void thePouchSurvivesASave() {
        RunePouchSnapshot pouch = sample();
        PlayerData back = read(json(PlayerData.builder().runes(pouch).build()));
        assertEquals(pouch, back.getRunes());
    }

    @Test
    void aSaveFromBeforeRunesReadsAsAnEmptyPouch() {
        String withRunes = json(PlayerData.builder().runes(sample()).build());
        String legacy = Pattern.compile(",\\s*\"runes\"\\s*:\\s*\\{.*}(\\s*}\\s*)$", Pattern.DOTALL)
                .matcher(withRunes).replaceFirst("$1");
        assertFalse(legacy.contains("\"runes\""), legacy);
        assertEquals(RunePouchSnapshot.EMPTY, read(legacy).getRunes());
    }

    @Test
    void unknownRunesAndBrokenSpellingsAreDropped() {
        String withRunes = json(PlayerData.builder().runes(sample()).build());
        String damaged = Pattern.compile("\"runes\"\\s*:\\s*\\{.*}(\\s*}\\s*)$", Pattern.DOTALL).matcher(withRunes)
                .replaceFirst("\"runes\": {\"freshRunes\": {\"FIRE\": 5, \"BOGUS\": 2},"
                        + " \"spellSlots\": [{\"spelling\": [\"PROJECTILE\"]}, {\"spelling\": [\"WATER\"]}],"
                        + " \"cantrip\": \"POWER\"}$1");
        RunePouchSnapshot back = read(damaged).getRunes();
        assertEquals(RuneCounts.EMPTY.plus(FIRE, 5), back.fresh());
        assertFalse(back.slot(0).hasPattern(), "a spelling must open with its element");
        assertEquals(SpellPattern.of(WATER), back.slot(1).pattern());
        assertEquals(RunePouchSnapshot.NEVER_RESTED, back.lastRestDay());
        assertEquals(FIRE, back.cantrip(), "a cantrip must be an element; Fire is the default");
    }

    @Test
    void momentumFromAnOldSaveReadsAsKinetic() {
        String withRunes = json(PlayerData.builder().runes(sample()).build());
        String old = Pattern.compile("\"runes\"\\s*:\\s*\\{.*}(\\s*}\\s*)$", Pattern.DOTALL).matcher(withRunes)
                .replaceFirst("\"runes\": {\"freshRunes\": {\"MOMENTUM\": 2},"
                        + " \"stableRunes\": {\"MOMENTUM\": 1},"
                        + " \"spellSlots\": [{\"spelling\": [\"MOMENTUM\", \"PROJECTILE\"]}],"
                        + " \"cantrip\": \"MOMENTUM\"}$1");
        RunePouchSnapshot back = read(old).getRunes();
        assertEquals(KINETIC, back.cantrip(), "Momentum was renamed Kinetic");
        assertEquals(SpellPattern.of(KINETIC, PROJECTILE), back.slot(0).pattern());
        assertEquals(RuneCounts.EMPTY.plus(KINETIC, 2), back.fresh());
        assertEquals(RuneCounts.EMPTY.plus(KINETIC, 1), back.stable());
    }

    @Test
    void theCantripSurvivesASaveAndOldSavesStartOnFire() {
        assertEquals(LUMINOSITY, read(json(PlayerData.builder().runes(sample()).build())).getRunes().cantrip());
        String withRunes = json(PlayerData.builder().runes(sample()).build());
        String old = withRunes.replaceFirst(",\\s*\"cantrip\"\\s*:\\s*\"LUMINOSITY\"", "");
        assertFalse(old.contains("cantrip"), old);
        assertEquals(FIRE, read(old).getRunes().cantrip());
    }
}
