package com.stonebreak.mobs.entities;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.stonebreak.mobs.entities.status.StatusEffectType;
import com.stonebreak.player.PlayerConstants;
import com.stonebreak.items.weapon.FixedRolls;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * End-to-end coverage of the status-effect refresh path in {@link LivingEntity}: applying an
 * effect twice extends its duration AND replaces its magnitude with the latest application
 * (issue #232). DOT effects (BLEED/BURNING) therefore tick at the newly refreshed rate, and
 * strength-backed debuffs (SHAKEN) scale with reapplication rather than freezing at the first
 * application's value.
 */
class LivingEntityStatusEffectTest {

    /** A two-point tick is a d4, so every die showing 2 deals exactly the effect's magnitude. */
    @BeforeEach
    void everyDieShowsTwo() {
        FixedRolls.install(2, false);
    }

    @AfterEach
    void restoreDice() {
        FixedRolls.restore();
    }

    @Test
    void reapplicationUpdatesMagnitudeNotJustDuration() {
        StubMob mob = new StubMob(EntityType.COW);
        mob.applyStatusEffect(StatusEffectType.SHAKEN, 2f, 0.15f);
        assertEquals(0.15f, mob.getStatusEffectMagnitude(StatusEffectType.SHAKEN));

        mob.applyStatusEffect(StatusEffectType.SHAKEN, 2f, 0.45f);
        assertEquals(0.45f, mob.getStatusEffectMagnitude(StatusEffectType.SHAKEN),
                "a reapplication must raise the effect's magnitude — 3 Doubt stacks must "
                + "hesitate at 0.45s, not stay frozen at the one-stack 0.15s (issue #232)");
    }

    @Test
    void reapplicationTicksAtTheNewDotRate() {
        FixedRolls.install(12, false); // every die shows its most: a d4 for one point a second, a d10 for five
        StubMob mob = new StubMob(EntityType.COW);
        float startHealth = mob.getHealth();

        mob.applyStatusEffect(StatusEffectType.BLEED, 10f, 5f);
        mob.applyStatusEffect(StatusEffectType.BLEED, 10f, 1f); // a weaker source should win on reapply

        mob.updateStatusEffects(1.1f); // one full DOT tick elapses

        assertEquals(startHealth - 4f, mob.getHealth(), 1e-3f,
                "BLEED must tick at the latest refreshed magnitude (1 DPS), not the first (5 DPS)");
    }

    @Test
    void blightRotsLikeTheOtherDots() {
        StubMob mob = new StubMob(EntityType.COW);
        float startHealth = mob.getHealth();

        mob.applyStatusEffect(StatusEffectType.BLIGHTED, 6f, 2f);
        mob.updateStatusEffects(1.1f); // one full DOT tick elapses

        assertEquals(startHealth - 2f, mob.getHealth(), 1e-3f, "BLIGHTED deals its magnitude each second");
    }

    @Test
    void aDirectArcaneHitDoesNotSwallowTheRotTick() {
        StubMob mob = new StubMob(EntityType.COW);
        float startHealth = mob.getHealth();

        mob.applyStatusEffect(StatusEffectType.BLIGHTED, 6f, 2f);
        mob.damage(3f, LivingEntity.DamageSource.ARCANE); // the next spell lands just before the tick
        mob.updateStatusEffects(1.1f);

        assertEquals(startHealth - 5f, mob.getHealth(), 1e-3f,
                "a rot tick has its own invulnerability window: the spell's must not eat it");
    }

    @Test
    void aRotRunsItsFullTimeThenIsCleansed() {
        StubMob mob = new StubMob(EntityType.COW);
        mob.applyStatusEffect(StatusEffectType.BLIGHTED, 6f, 0f);

        mob.updateStatusEffects(5.9f);
        assertTrue(mob.hasStatusEffect(StatusEffectType.BLIGHTED), "still rotting before its time is up");
        mob.updateStatusEffects(0.2f);
        assertFalse(mob.hasStatusEffect(StatusEffectType.BLIGHTED), "cleansed once its time is up");
    }

    @Test
    void burningClearsRotAndKeepsItOffWhileItLasts() {
        StubMob mob = new StubMob(EntityType.COW);
        mob.applyStatusEffect(StatusEffectType.BLIGHTED, 6f, 0f);
        mob.applyStatusEffect(StatusEffectType.BURNING, 2f, 0f);
        assertTrue(mob.hasStatusEffect(StatusEffectType.BURNING));
        assertFalse(mob.hasStatusEffect(StatusEffectType.BLIGHTED), "fire burns the rot away, whoever lit it");

        mob.applyStatusEffect(StatusEffectType.BLIGHTED, 6f, 0f);
        assertEquals(!PlayerConstants.RUNE_BURNING_BLOCKS_ROT, mob.hasStatusEffect(StatusEffectType.BLIGHTED));

        mob.updateStatusEffects(2.1f);
        mob.applyStatusEffect(StatusEffectType.BLIGHTED, 6f, 0f);
        assertTrue(mob.hasStatusEffect(StatusEffectType.BLIGHTED), "the fire is out: it can rot again");
    }

    @Test
    void aRevealedCreatureLosesItsVeilAndCannotTakeItUpAgain() {
        StubMob mob = new StubMob(EntityType.COW);
        mob.applyStatusEffect(StatusEffectType.VEILED, 10f, 0f);
        mob.applyStatusEffect(StatusEffectType.EYES_DARK, 10f, 0f);
        mob.applyStatusEffect(StatusEffectType.REVEALED, 3f, 0f);
        assertFalse(mob.hasStatusEffect(StatusEffectType.VEILED));
        assertFalse(mob.hasStatusEffect(StatusEffectType.EYES_DARK));

        mob.applyStatusEffect(StatusEffectType.VEILED, 10f, 0f);
        assertFalse(mob.hasStatusEffect(StatusEffectType.VEILED));
        mob.updateStatusEffects(3.1f);
        mob.applyStatusEffect(StatusEffectType.VEILED, 10f, 0f);
        assertTrue(mob.hasStatusEffect(StatusEffectType.VEILED), "the mark has worn off");
    }

    @Test
    void aPotencyDebuffIsNeverWeakenedByReapplication() {
        StubMob mob = new StubMob(EntityType.COW);
        mob.applyStatusEffect(StatusEffectType.CRIPPLE, 3f, 0.6f);
        mob.applyStatusEffect(StatusEffectType.CRIPPLE, 2f, 0.4f); // weaker source refreshes

        assertEquals(0.6f, mob.getStatusEffectMagnitude(StatusEffectType.CRIPPLE), 1e-6f,
                "a weaker re-application must not downgrade an active potency debuff");
    }

    @Test
    void aFreshEffectInheritsItsCreationMagnitude() {
        StubMob mob = new StubMob(EntityType.COW);
        mob.applyStatusEffect(StatusEffectType.SHAKEN, 2f, 0.3f);

        assertEquals(0.3f, mob.getStatusEffectMagnitude(StatusEffectType.SHAKEN));
        assertEquals(0f, mob.getStatusEffectMagnitude(StatusEffectType.BURNING),
                "an absent effect reads as zero magnitude");
    }

    /** How often an effect of 2 a second did harm while {@code seconds} passed in steps. */
    private static int ticks(float step, int steps) {
        StubMob mob = new StubMob(EntityType.DIRE_VULTURE);
        mob.applyStatusEffect(StatusEffectType.BURNING, 10f, 2f);
        int ticks = 0;
        for (int i = 0; i < steps; i++) {
            float before = mob.getHealth();
            mob.update(step); // also what it is safe from runs out
            if (mob.getHealth() < before) ticks++;
        }
        return ticks;
    }

    @Test
    void harmComesOncePerSecondAtAnyFrameRate() {
        assertEquals(3, ticks(1.0f, 3));
        assertEquals(3, ticks(0.05f, 60), "and exactly the same three at 20 Hz");
        assertEquals(0, ticks(0.5f, 1), "half a second in, none yet");
    }

    @Test
    void anEffectEndsWhenItsTimeIsOver() {
        StubMob mob = new StubMob(EntityType.COW);
        mob.applyStatusEffect(StatusEffectType.SHAKEN, 2f, 0.15f);
        mob.updateStatusEffects(1.5f);
        assertTrue(mob.hasStatusEffect(StatusEffectType.SHAKEN));
        mob.updateStatusEffects(0.5f); // exact in binary: nothing is left over
        assertFalse(mob.hasStatusEffect(StatusEffectType.SHAKEN));
    }

    @Test
    void reapplyingExtendsButNeverShortens() {
        StubMob mob = new StubMob(EntityType.COW);
        mob.applyStatusEffect(StatusEffectType.SHAKEN, 5f, 0.15f);
        mob.applyStatusEffect(StatusEffectType.SHAKEN, 2f, 0.15f);
        mob.updateStatusEffects(3f);
        assertTrue(mob.hasStatusEffect(StatusEffectType.SHAKEN), "a shorter one must not cut what is left");
        mob.applyStatusEffect(StatusEffectType.SHAKEN, 10f, 0.15f);
        mob.updateStatusEffects(9f);
        assertTrue(mob.hasStatusEffect(StatusEffectType.SHAKEN), "a longer one extends it");
        mob.updateStatusEffects(1.1f);
        assertFalse(mob.hasStatusEffect(StatusEffectType.SHAKEN));
    }
}
