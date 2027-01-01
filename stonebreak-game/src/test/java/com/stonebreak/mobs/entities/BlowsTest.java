package com.stonebreak.mobs.entities;

import com.stonebreak.items.weapon.DamageType;
import com.stonebreak.mobs.entities.LivingEntity.DamageSource;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Which hits on a creature count, so that callers pay out Rage, lifesteal and debuffs only for those (#374); from what it is safe for a moment; and what
 * its kind makes of each type of damage.
 */
class BlowsTest {

    private static final int SWORD = 1001;
    private static final int DAGGER = 1002;

    private final StubMob mob = new StubMob(EntityType.GOBLIN);

    private boolean swing(int weaponId) {
        return mob.damage(1f, DamageSource.PLAYER, DamageType.SLASHING, weaponId, null, false);
    }

    private boolean hit(DamageSource source) {
        return mob.damage(1f, source, source.defaultDamageType(), LivingEntity.NO_WEAPON, null, false);
    }

    @Test
    void theSameWeaponIsBlockedUntilTheWindowEnds() {
        assertTrue(swing(SWORD));
        assertFalse(swing(SWORD));
        mob.update(0.49f);
        assertFalse(swing(SWORD));
        mob.update(0.02f);
        assertTrue(swing(SWORD));
    }

    @Test
    void aDifferentWeaponLandsInsideTheWindow() {
        assertTrue(swing(SWORD));
        assertTrue(swing(DAGGER));
        assertFalse(swing(DAGGER));
    }

    @Test
    void otherSourcesAreNotBlockedByAMeleeHit() {
        assertTrue(swing(SWORD));
        assertTrue(hit(DamageSource.ARROW));
        assertTrue(hit(DamageSource.PLAYER)); // an ability: PLAYER with no weapon
        assertFalse(hit(DamageSource.ARROW));
    }

    // ---- Whether a hit counted

    @Test
    void localHitCounts() {
        StubMob mob = new StubMob(EntityType.COW);
        assertTrue(mob.damage(1f, DamageSource.PLAYER));
    }

    @Test
    void hitOnDeadEntityDoesNotCount() {
        StubMob mob = new StubMob(EntityType.COW);
        mob.damage(10_000f, DamageSource.PLAYER);
        assertFalse(mob.isAlive());
        assertFalse(mob.damage(1f, DamageSource.PLAYER));
    }

    @Test
    void shadowWithNetworkIdForwardsTheHit() {
        StubMob shadow = new StubMob(EntityType.COW);
        shadow.setNetworkShadow(true);
        shadow.setNetworkId(5);
        float before = shadow.getHealth();
        assertTrue(shadow.damage(1f, DamageSource.PLAYER));
        assertEquals(before, shadow.getHealth(), "a shadow never mutates local health");
    }

    @Test
    void shadowWithoutNetworkIdDropsTheHit() {
        StubMob shadow = new StubMob(EntityType.COW);
        shadow.setNetworkShadow(true); // like a RemotePlayer: no id, nothing to forward to
        assertFalse(shadow.damage(1f, DamageSource.PLAYER));
    }

    @Test
    void remotePlayersAreNotAttackable() {
        assertFalse(new RemotePlayer(null, new Vector3d(0, 64, 0), 2, "other").isPlayerAttackable());
    }

    @Test
    void onlyLivingMobsAreAttackable() {
        assertTrue(new StubMob(EntityType.COW).isPlayerAttackable());
        StubMob dead = new StubMob(EntityType.COW);
        dead.damage(10_000f, DamageSource.PLAYER);
        assertFalse(dead.isPlayerAttackable());
    }

    // ---- Types of damage

    private static float damageTaken(EntityType type, DamageType damageType) {
        StubMob mob = new StubMob(type);
        float before = mob.getHealth();
        mob.damage(4f, DamageSource.UNKNOWN, damageType, null, false);
        return before - mob.getHealth();
    }

    @Test
    void resistedWeakAndNeutralHitsScale() {
        assertEquals(3f, damageTaken(EntityType.COW, DamageType.BLUNT), 1e-4f);
        assertEquals(5f, damageTaken(EntityType.COW, DamageType.SLASHING), 1e-4f);
        assertEquals(4f, damageTaken(EntityType.COW, DamageType.PIERCING), 1e-4f);
        assertEquals(4f, damageTaken(EntityType.COW, DamageType.UNTYPED), 1e-4f);
    }

    @Test
    void sourcesWithoutATypeKeepTheirNaturalOne() {
        StubMob goose = new StubMob(EntityType.GOOSE);
        float before = goose.getHealth();
        goose.damage(4f, DamageSource.ARROW);
        assertEquals(4f * EntityType.GOOSE.resistance(DamageType.PIERCING), before - goose.getHealth(), 1e-4f);
        assertEquals(DamageType.FIRE, DamageSource.FIRE.defaultDamageType());
        assertEquals(DamageType.UNTYPED, DamageSource.PLAYER.defaultDamageType());
    }

    @Test
    void typesWithoutResistancesTakeFullDamageAndSayNone() {
        for (DamageType t : DamageType.values()) {
            assertEquals(1f, EntityType.REMOTE_PLAYER.resistance(t));
        }
        assertEquals("None", EntityType.ILLUSION_DECOY.getResistances());
    }

    @Test
    void whatAStudyOfItSaysNamesEachFactor() {
        assertEquals("Slashing x1.25, Blunt x0.75", EntityType.COW.getResistances()); // with a point in every language
    }
}
