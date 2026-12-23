package com.stonebreak.items.weapon;

import com.stonebreak.items.ItemType;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link WeaponRules} gives each weapon its group, damage type and swing time,
 * keeps the damage numbers the game shipped with, and treats everything else as a fist.
 */
class WeaponRulesTest {

    @Test
    void swordIsAOneHandedSlashingWeapon() {
        WeaponStats sword = WeaponRules.statsFor(ItemType.SWORD);
        assertEquals(WeaponGroup.ONE_HANDED, sword.group());
        assertEquals(DamageType.SLASHING, sword.damageType());
    }

    @Test
    void autoRegisteredDaggerResolvesByObjectId() {
        ItemType dagger = ItemType.getByObjectId("stonebreak:dagger");
        assertNotNull(dagger);
        assertEquals(DamageType.PIERCING, WeaponRules.statsFor(dagger).damageType());
    }

    @Test
    void twoHandedWeaponsSwingSlowerThanOneHanded() {
        float sword = WeaponRules.statsFor(ItemType.SWORD).swingSeconds();
        assertTrue(WeaponRules.statsFor(ItemType.WAR_AXE).swingSeconds() > sword);
        assertTrue(WeaponRules.statsFor(ItemType.PATTY_SMACKER).swingSeconds() > sword);
    }

    @Test
    void shippedDice() {
        assertEquals("1d2", WeaponStats.UNARMED.dice().toString());
        assertEquals("1d4", dice("stonebreak:dagger"));
        assertEquals("1d6", dice("stonebreak:staff"));
        assertEquals("1d6", dice("stonebreak:sword"));
        assertEquals("1d10", dice("stonebreak:patty_smacker"));
        assertEquals("1d12", dice("stonebreak:war_axe"));
        assertEquals("1d8", WeaponRules.statsFor(ItemType.WOODEN_AXE).dice().toString());
        assertEquals("1d8+1", WeaponRules.statsFor(ItemType.STONE_AXE).dice().toString());
        assertEquals("1d4+1", WeaponRules.statsFor(ItemType.STONE_PICKAXE).dice().toString());
    }

    private static String dice(String objectId) {
        return WeaponRules.statsFor(ItemType.getByObjectId(objectId)).dice().toString();
    }

    @Test
    void nonWeaponsStrikeLikeAFist() {
        assertSame(WeaponStats.UNARMED, WeaponRules.statsFor(null));
        assertSame(WeaponStats.UNARMED, WeaponRules.statsFor(ItemType.STICK));
        assertSame(WeaponStats.UNARMED, WeaponRules.statsFor(ItemType.BANANA));
    }
}
