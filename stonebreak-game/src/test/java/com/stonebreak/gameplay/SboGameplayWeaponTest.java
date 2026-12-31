package com.stonebreak.gameplay;

import com.stonebreak.assets.SboInCode;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.*;

/** The {@code weapon} section of an SBO. */
@Tag("regression")
class SboGameplayWeaponTest {

    @Test
    void theWeaponOfAnItem() {
        SboGameplay sword = SboGameplay.of(SboInCode.read("""
                "weapon": {"group": "one_handed", "damageType": "slashing", "dice": "1d8+1", "swingSeconds": 0.5}"""));
        assertTrue(sword.hasWeapon());
        assertEquals(new SboGameplay.WeaponData("one_handed", "slashing", DamageDice.parse("1d8+1"), 0.5f), sword.weapon());
        assertFalse(SboGameplay.of(SboInCode.read("")).hasWeapon());
    }

    @Test
    void parserNormalizesNamesAndDropsInvalidSections() throws IOException {
        var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
        SboGameplay.WeaponData w = SboGameplayCodec.readWeapon(mapper.readTree("""
                {"weapon": {"group": " Two_Handed ", "damageType": "BLUNT", "damage": 5, "swingSeconds": 0.9}}"""));
        assertEquals(new SboGameplay.WeaponData("two_handed", "blunt", DamageDice.flat(5f), 0.9f), w);

        SboGameplay.WeaponData both = SboGameplayCodec.readWeapon(mapper.readTree("""
                {"weapon": {"group": "a", "damageType": "b", "damage": 5, "dice": "2d4+1", "swingSeconds": 1}}"""));
        assertNotNull(both);
        assertEquals(DamageDice.parse("2d4+1"), both.dice(), "dice win over the older flat damage");
        assertNull(SboGameplayCodec.readWeapon(mapper.readTree("""
                {"weapon": {"group": "a", "damageType": "b", "dice": "lots", "swingSeconds": 1}}""")),
                "unreadable dice ⇒ section ignored");

        assertNull(SboGameplayCodec.readWeapon(mapper.readTree("{}")), "absent section ⇒ null");
        assertNull(SboGameplayCodec.readWeapon(mapper.readTree("{\"weapon\": null}")));
        assertNull(SboGameplayCodec.readWeapon(mapper.readTree(
                "{\"weapon\": {\"group\": \"one_handed\", \"damageType\": \"blunt\", \"damage\": 1}}")),
                "missing swing time ⇒ section ignored");
    }

    @Test
    void recordValidation() {
        assertThrows(IllegalArgumentException.class, () -> new SboGameplay.WeaponData(" ", "blunt", DamageDice.flat(1f), 1f));
        assertThrows(IllegalArgumentException.class, () -> new SboGameplay.WeaponData("a", "", DamageDice.flat(1f), 1f));
        assertThrows(IllegalArgumentException.class, () -> new SboGameplay.WeaponData("a", "b", DamageDice.flat(-1f), 1f));
        assertThrows(IllegalArgumentException.class, () -> new SboGameplay.WeaponData("a", "b", DamageDice.flat(1f), 0f));
        assertThrows(IllegalArgumentException.class, () -> new SboGameplay.WeaponData("a", "b", DamageDice.flat(Float.NaN), 1f));
        assertThrows(NullPointerException.class, () -> new SboGameplay.WeaponData(null, "b", DamageDice.flat(1f), 1f));
    }
}
