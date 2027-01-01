package com.stonebreak.gameplay;

import com.stonebreak.assets.SboInCode;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;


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
    void parserNormalizesNamesAndDropsInvalidSections() {
        SboGameplay.WeaponData w = SboGameplayCodec.decode("""
                {"weapon": {"group": " Two_Handed ", "damageType": "BLUNT", "damage": 5, "swingSeconds": 0.9}}""").weapon();
        assertEquals(new SboGameplay.WeaponData("two_handed", "blunt", DamageDice.flat(5f), 0.9f), w);

        SboGameplay.WeaponData both = SboGameplayCodec.decode("""
                {"weapon": {"group": "a", "damageType": "b", "damage": 5, "dice": "2d4+1", "swingSeconds": 1}}""").weapon();
        assertNotNull(both);
        assertEquals(DamageDice.parse("2d4+1"), both.dice(), "dice win over the older flat damage");
        assertNull(SboGameplayCodec.decode("""
                {"weapon": {"group": "a", "damageType": "b", "dice": "lots", "swingSeconds": 1}}""").weapon(),
                "unreadable dice ⇒ section ignored");

        assertNull(SboGameplayCodec.decode("{}").weapon(), "absent section ⇒ null");
        assertNull(SboGameplayCodec.decode("{\"weapon\": null}").weapon());
        assertNull(SboGameplayCodec.decode(
                "{\"weapon\": {\"group\": \"one_handed\", \"damageType\": \"blunt\", \"damage\": 1}}").weapon(),
                "missing swing time ⇒ section ignored");
    }
}
