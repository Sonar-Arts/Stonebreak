package com.stonebreak.mobs.entities;

import com.stonebreak.items.weapon.FixedRolls;
import com.stonebreak.mobs.entities.runes.RuneHold;
import com.stonebreak.mobs.entities.status.StatusEffectType;
import com.stonebreak.player.combat.magic.SpellCast;
import com.stonebreak.player.combat.magic.runes.RuneCast;
import com.stonebreak.player.combat.magic.runes.RuneCone;
import com.stonebreak.player.combat.magic.runes.RuneType;
import com.stonebreak.player.combat.magic.runes.SpellPattern;
import com.stonebreak.world.TestWorld;
import com.stonebreak.world.operations.WorldConfiguration;
import org.joml.Vector3d;
import org.joml.Vector3f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static com.stonebreak.player.PlayerConstants.*;
import static com.stonebreak.player.combat.magic.runes.RuneType.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** A spell plays out step by step: the next one goes off where the last one ended. */
class RuneSpellRunnerTest {

    private static final int CASTER = 3;

    private final TestWorld world = new TestWorld(new WorldConfiguration(8, 4), 1L, true);
    private final EntityManager em = mock(EntityManager.class);
    private final List<Entity> spawned = new ArrayList<>();
    private final List<LivingEntity> mobs = new ArrayList<>();
    private final RuneHold hold = new RuneHold();
    /** High over the test world: nothing solid in the way. */
    private final Vector3d at = new Vector3d(0.5, 200, 0.5);

    /** INT 10: nothing added to a roll, and a save needs 10. */
    private static final int INT = 10;
    /** What every die shows, the d20 of a save too: a cow (-3) never makes it. */
    private static final int FACE = 4;

    @AfterEach
    void restoreDice() {
        FixedRolls.restore();
    }

    /** A hit of a spell whose dice average {@code damage}. */
    private static float rolled(double damage) {
        return FixedRolls.rolled((float) damage, FACE);
    }

    @BeforeEach
    void bind() {
        FixedRolls.install(FACE, false);
        world.setEntityManager(em);
        doAnswer(i -> spawned.add(i.getArgument(0))).when(em).addEntity(any());
        when(em.getLivingEntities()).thenReturn(mobs);
        when(em.getEntitiesInRange(any(), anyDouble())).thenAnswer(i -> mobs.stream()
                .filter(m -> m.getPosition().distance((org.joml.Vector3dc) i.getArgument(0)) < 1).toList());
    }

    private RuneCast cast(RuneType... runes) {
        return castWith(INT, runes);
    }

    private RuneCast castWith(int intelligence, RuneType... runes) {
        RuneCast cast = RuneCast.of(1, SpellPattern.of(runes), SpellCast.BASE, intelligence);
        if (cast.plan().held()) hold.begin(cast, System.nanoTime());
        RuneSpellRunner.cast(world, em, cast, new RuneSpellRunner.Caster(CASTER, (eye, look) -> {
            eye.set(at);
            look.set(1, 0, 0);
            return true;
        }, hold), at, new Vector3f(1, 0, 0));
        return cast;
    }

    /** Ticks everything spawned for {@code seconds}. */
    private void run(float seconds) {
        for (float t = 0; t < seconds; t += 0.05f) {
            for (Entity e : List.copyOf(spawned)) if (e.isAlive()) e.update(0.05f);
        }
    }

    private RuneZone zone() {
        return (RuneZone) spawned.stream().filter(e -> e instanceof RuneZone).findFirst().orElse(null);
    }

    @Test
    void theHeldSphereStartsWhereTheBoltRunsOutAndLastsUntilLetGo() {
        RuneCast cast = cast(FIRE, PROJECTILE, ELECTRICITY, DURATION, RADIUS);
        assertEquals(1, spawned.size());
        assertNull(zone(), "the bolt flies first");
        run(cast.plan().first().range() / RUNE_PROJECTILE_SPEED + 0.2f);
        RuneZone sphere = zone();
        assertNotNull(sphere);
        assertEquals(at.x + cast.plan().first().range(), sphere.getPosition().x, 1.5);
        assertEquals(List.of(ELECTRICITY), sphere.getElements());
        assertEquals(CASTER, sphere.getOwnerPlayerId());
        assertEquals(cast.id(), sphere.getCastId());

        run(RUNE_HELD_MIN_SECONDS + 1f);
        assertTrue(sphere.isAlive(), "the key is down");
        hold.report(cast.id(), false, System.nanoTime());
        run(0.1f);
        assertFalse(sphere.isAlive(), "let go");
    }

    @Test
    void theBoltThatHitsSomethingEarlySetsTheNextStepOffThere() {
        StubMob cow = new StubMob(EntityType.COW, new Vector3d(5.5, 200, 0.5), world);
        mobs.add(cow);
        float health = cow.getHealth();
        cast(FIRE, PROJECTILE, ELECTRICITY, RADIUS);
        run(0.6f);
        assertNotNull(zone());
        assertEquals(5.5, zone().getPosition().x, 1.5);
        assertTrue(cow.getHealth() < health);
    }

    @Test
    void aSphereLetGoBeforeItLandedLastsOnlyAMoment() {
        RuneCast cast = cast(FIRE, PROJECTILE, ELECTRICITY, DURATION, RADIUS);
        hold.report(cast.id(), false, System.nanoTime());
        run(cast.plan().first().range() / RUNE_PROJECTILE_SPEED + 0.2f);
        assertTrue(zone().isAlive());
        run(RUNE_HELD_MIN_SECONDS + 0.1f);
        assertFalse(zone().isAlive());
    }

    @Test
    void onlyTheLeadBoltCarriesTheRestOfTheSpell() {
        cast(FIRE, RADIUS, PROJECTILE, WATER, RADIUS);
        assertEquals(RUNE_RING_BOLTS, spawned.size());
        assertEquals(1, spawned.stream().filter(e -> ((RuneBolt) e).leadsVolley()).count());
        run(RUNE_RING_RANGE / RUNE_PROJECTILE_SPEED + 0.3f);
        assertEquals(1, spawned.stream().filter(e -> e instanceof RuneZone).count());
    }

    @Test
    void theHoldTimesOutInSilenceAndANewAreaReplacesTheOld() {
        RuneCast cast = RuneCast.of(5, SpellPattern.of(WATER, DURATION, RADIUS), SpellCast.BASE, 0);
        hold.begin(cast, 0L);
        int first = hold.claimArea();
        assertTrue(hold.holdsArea(first, 5, (long) 0.9e9));
        int second = hold.claimArea();
        assertFalse(hold.holdsArea(first, 5, 0L));
        assertTrue(hold.holdsArea(second, 5, 0L));
        assertFalse(hold.holding(5, (long) (RUNE_HOLD_TIMEOUT * 1e9) + 1));
        assertFalse(hold.holding(4, 0L), "another cast");
    }

    /** A creature that lives through anything, {@code x} blocks along the aim and {@code z} off it. */
    private StubMob sturdy(double x, double z) {
        return sturdy(new StubMob(EntityType.COW, new Vector3d(at.x + x, at.y, at.z + z), world));
    }

    private StubMob sturdy(StubMob mob) {
        mob.setMaxHealth(1000f);
        mob.setHealth(1000f);
        mobs.add(mob);
        return mob;
    }

    /** An ally: there, but no spell may strike it. */
    private StubMob ally(double x) {
        return sturdy(new StubMob(EntityType.COW, new Vector3d(at.x + x, at.y, at.z), world) {
            @Override
            public boolean isPlayerAttackable() {
                return false;
            }
        });
    }

    private static float lost(LivingEntity mob) {
        return 1000f - mob.getHealth();
    }

    private static void soak(LivingEntity... targets) {
        for (LivingEntity target : targets) target.applyStatusEffect(StatusEffectType.SOAKED, 6f, 0f);
    }

    @Test
    void aPiercingBoltHurtsEachCreatureOnceAndFliesOn() {
        StubMob near = sturdy(4, 0);
        StubMob far = sturdy(9, 0);
        cast(FIRE, PROJECTILE, POWER);
        run(0.6f);
        assertEquals(rolled(RUNE_BASE_DAMAGE), lost(near), 1e-3);
        assertEquals(lost(near), lost(far), 1e-3);
    }

    @Test
    void electricityJumpsFromSoakedToSoakedWeakeningAndHitsNobodyTwice() {
        StubMob first = sturdy(5, 0);
        StubMob second = sturdy(5, 4);
        StubMob third = sturdy(5, 8);
        StubMob dry = sturdy(5, 2);
        StubMob outOfReach = sturdy(5, 8 + RUNE_ELECTRIC_CHAIN_RANGE + 1);
        soak(first, second, third, outOfReach);
        List<Vector3d> arcs = new ArrayList<>();
        world.serverSinks().setRuneArcSink((from, to) -> arcs.add(new Vector3d(to)));

        float damage = cast(ELECTRICITY, PROJECTILE).plan().first().damage();
        run(0.6f);

        assertEquals(rolled(damage), lost(first), 1e-3, "the chain never comes back");
        assertEquals(rolled(damage * RUNE_ELECTRIC_CHAIN_FALLOFF), lost(second), 1e-3);
        assertEquals(rolled(damage * RUNE_ELECTRIC_CHAIN_FALLOFF * RUNE_ELECTRIC_CHAIN_FALLOFF), lost(third), 1e-3);
        assertEquals(0f, lost(dry), "nearer, but not soaked");
        assertEquals(0f, lost(outOfReach));
        assertEquals(2, arcs.size(), "one arc a jump");
        assertEquals(second.getPosition().z, arcs.get(0).z, 0.5);
        assertEquals(third.getPosition().z, arcs.get(1).z, 0.5);
    }

    @Test
    void theChainStopsAtItsMostJumps() {
        List<StubMob> line = new ArrayList<>();
        for (int i = 0; i < RUNE_ELECTRIC_CHAIN_MAX_JUMPS + 2; i++) line.add(sturdy(5, i * 3));
        soak(line.toArray(LivingEntity[]::new));
        cast(ELECTRICITY, PROJECTILE);
        run(0.6f);
        assertEquals(1 + RUNE_ELECTRIC_CHAIN_MAX_JUMPS, line.stream().filter(m -> lost(m) > 0f).count());
    }

    @Test
    void withADryFirstTargetThereIsNoChain() {
        StubMob dry = sturdy(5, 0);
        StubMob soaked = sturdy(5, 3);
        soak(soaked);
        cast(ELECTRICITY, PROJECTILE);
        run(0.6f);
        assertTrue(lost(dry) > 0f);
        assertEquals(0f, lost(soaked));
    }

    @Test
    void aJumpCarriesElectricitysShareOnlyAndPassesAlliesBy() {
        StubMob first = sturdy(5, 0);
        StubMob second = sturdy(5, 5);
        StubMob friend = ally(5);
        friend.setPosition(at.x + 5, at.y, at.z + 3);
        soak(first, second, friend);
        float damage = cast(FIRE, ELECTRICITY, PROJECTILE).plan().first().damage();
        run(0.6f);
        assertEquals(rolled(damage / 2 * RUNE_ELECTRIC_CHAIN_FALLOFF), lost(second), 1e-3);
        assertFalse(second.hasStatusEffect(StatusEffectType.BURNING), "the fire stays behind");
        assertEquals(0f, lost(friend));
    }

    @Test
    void aJumpDoesNotSwallowTheSpellsOwnHit() {
        StubMob a = sturdy(1, 0);
        StubMob b = sturdy(0, 1);
        soak(a, b);
        float hit = rolled(cast(ELECTRICITY, RADIUS).plan().first().damage());
        run(0.1f);
        assertTrue(lost(a) >= hit && lost(b) >= hit, lost(a) + ", " + lost(b));
    }

    @Test
    void blightThenFireLandsItsHitButLeavesNoRot() {
        StubMob cow = sturdy(5, 0);
        cast(BLIGHT, FIRE, PROJECTILE);
        run(0.4f);
        assertTrue(lost(cow) >= rolled(RUNE_BASE_DAMAGE));
        assertTrue(cow.hasStatusEffect(StatusEffectType.BURNING));
        assertFalse(cow.hasStatusEffect(StatusEffectType.BLIGHTED));
    }

    @Test
    void fireThenBlightLeavesItBurningWithNoRot() {
        StubMob cow = sturdy(5, 0);
        cast(FIRE, BLIGHT, PROJECTILE);
        run(0.4f);
        assertTrue(cow.hasStatusEffect(StatusEffectType.BURNING));
        assertEquals(!RUNE_BURNING_BLOCKS_ROT, cow.hasStatusEffect(StatusEffectType.BLIGHTED));
    }

    private void assertOnlyCleansed(StubMob ally) {
        assertFalse(ally.hasStatusEffect(StatusEffectType.BLIGHTED), "the rot is burnt off");
        assertFalse(ally.hasStatusEffect(StatusEffectType.BURNING), "and nothing else");
        assertEquals(0f, lost(ally));
    }

    @Test
    void aFireBoltCleansesTheAllyItPassesAndFliesOn() {
        StubMob friend = ally(4);
        StubMob foe = sturdy(9, 0);
        friend.applyStatusEffect(StatusEffectType.BLIGHTED, 30f, 1f);
        cast(FIRE, PROJECTILE);
        run(0.6f);
        assertOnlyCleansed(friend);
        assertEquals(rolled(RUNE_BASE_DAMAGE), lost(foe), 1e-3);
    }

    @Test
    void aFireBurstAndAFireStreamCleanseAlliesInReachAndWaterDoesNot() {
        StubMob friend = ally(1);
        friend.applyStatusEffect(StatusEffectType.BLIGHTED, 30f, 1f);
        cast(WATER, RADIUS);
        run(0.1f);
        assertTrue(friend.hasStatusEffect(StatusEffectType.BLIGHTED), "only Fire");
        cast(FIRE, RADIUS);
        run(0.1f);
        assertOnlyCleansed(friend);

        friend.applyStatusEffect(StatusEffectType.BLIGHTED, 30f, 1f);
        Vector3f aim = new Vector3f(1, 0, 0);
        Vector3d palm = new Vector3d(at).add(-2, 0.5, 0);
        assertEquals(0, RuneConeSweep.sweep(world, em, CASTER, RuneCone.FLAME, List.of(FIRE), palm, aim, 5f, 0));
        assertOnlyCleansed(friend);
    }

    @Test
    void aLuminosityBoltReveals() {
        StubMob cow = sturdy(5, 0);
        cast(LUMINOSITY, PROJECTILE);
        run(0.4f);
        assertTrue(cow.hasStatusEffect(StatusEffectType.REVEALED));
        assertEquals(rolled(RUNE_BASE_DAMAGE), lost(cow), 1e-3, "no bonus damage");
    }

    @Test
    void aKineticBoltHitsHarderTheFurtherItFlew() {
        StubMob near = sturdy(3, 0);
        StubMob far = sturdy(15, 0);
        var bolt = cast(KINETIC, PROJECTILE, POWER).plan().first();
        run(1f);
        double reach = 1; // it strikes a little short of their middles, and whole points are dealt
        assertEquals(rolled(bolt.damage()) * kinetic(3 / bolt.range()), lost(near), reach);
        assertEquals(rolled(bolt.damage()) * kinetic(15 / bolt.range()), lost(far), reach);
        assertTrue(lost(near) < lost(far));
    }

    @Test
    void aKineticBurstHitsHarderAtItsEdge() {
        StubMob near = sturdy(0.2, 0);
        StubMob edge = sturdy(0, 2);
        var burst = cast(KINETIC, RADIUS).plan().first();
        run(0.1f);
        // Measured to the nearest part of each one's model: the burst goes off inside the near one.
        assertEquals(Math.round(rolled(burst.damage()) * kinetic(0)), lost(near));
        assertEquals(Math.round(rolled(burst.damage()) * kinetic(edge.getHitBox().distanceTo(at) / burst.radius())),
                lost(edge));
    }

    /** A goblin {@code x} blocks ahead, standing so that the line bolts fly on is {@code above} its model's top. */
    private StubMob goblinUnderTheLine(double x, double above) {
        StubMob goblin = new StubMob(EntityType.GOBLIN, new Vector3d(at.x + x, at.y, at.z), world);
        double top = goblin.getHitBox().maxY;
        goblin.setPosition(new Vector3d(at.x + x, at.y - (top - at.y) - above, at.z));
        return sturdy(goblin);
    }

    @Test
    void aBoltHitsWhereverItTouchesTheModelNotOnlyAtItsFeet() {
        StubMob probe = new StubMob(EntityType.GOBLIN, new Vector3d(at), world);
        Entity.BoundingBox box = probe.getHitBox();
        double height = box.maxY - box.minY;
        StubMob head = goblinUnderTheLine(4, -0.1 * height); // the bolt flies through its head
        StubMob grazed = goblinUnderTheLine(4, 0.08);          // the bolt's edge brushes its top
        StubMob under = goblinUnderTheLine(4, 0.3);            // clear below the bolt
        var bolt = cast(FIRE, PROJECTILE, POWER, POWER).plan().first(); // pierces: one bolt meets all three
        run(0.6f);
        assertTrue(bolt.pierce() >= 2, "the test needs a bolt that flies on");
        assertEquals(rolled(bolt.damage()), lost(head), 1e-3, "through the head");
        assertTrue(lost(grazed) > 0f, "brushed");
        assertEquals(0f, lost(under), "passed over");
    }

    @Test
    void aBlastReachesAModelItTouchesWhereverItsFeetAre() {
        StubMob probe = new StubMob(EntityType.GOBLIN, new Vector3d(at), world);
        double height = probe.getHitBox().maxY - probe.getHitBox().minY;
        var burst = cast(FIRE, RADIUS).plan().first();
        mobs.clear();
        StubMob below = goblinUnderTheLine(0, burst.radius() - 0.5); // its feet are further than the radius
        StubMob beyond = goblinUnderTheLine(0.5, burst.radius() + 0.5);
        assertTrue(burst.radius() - 0.5 + height > burst.radius(), "the test needs its feet out of reach");
        spawned.clear();
        cast(FIRE, RADIUS);
        run(0.1f);
        assertTrue(lost(below) > 0f, "its head was in the blast");
        assertEquals(0f, lost(beyond));
    }

    private static double kinetic(double way) {
        return RUNE_KINETIC_NEAR_MULT + (RUNE_KINETIC_FAR_MULT - RUNE_KINETIC_NEAR_MULT) * way;
    }

    @Test
    void aPiercingKineticBoltPushesAlongItsPath() {
        StubMob offLine = sturdy(5, 0.3);
        cast(KINETIC, PROJECTILE, POWER);
        run(0.4f);
        assertTrue(offLine.getVelocity().x > 1f, "the way the bolt flies: " + offLine.getVelocity());
        assertEquals(0f, offLine.getVelocity().z, 1e-3f, "not off to the side it was struck on");
    }

    @Test
    void kineticForcePullsToWhereItLandsWhileOthersThrowBack() {
        for (RuneType element : List.of(KINETIC, FIRE)) {
            mobs.clear();
            StubMob beside = sturdy(0, 1.5);
            cast(element, RADIUS, POWER);
            run(0.1f);
            float z = beside.getVelocity().z;
            assertTrue(element == KINETIC ? z < 0f : z > 0f, element + ": " + z);
        }
    }

    /** Makes its save when the d20 shows 12 (DEX 12: +1), which a cow (DEX 4: -3) fails. */
    private StubMob nimble(double x, double z) {
        return sturdy(new StubMob(EntityType.GOBLIN, new Vector3d(at.x + x, at.y, at.z + z), world));
    }

    @Test
    void everyoneInABlastTakesTheSameRollAndASaveHalvesIt() {
        com.stonebreak.items.weapon.CombatRolls.useRandom(new java.util.Random(11));
        boolean someSaved = false, someDidNot = false;
        for (int i = 0; i < 40; i++) {
            mobs.clear();
            for (double z = -1.5; z <= 1.5; z += 0.5) nimble(0, z);
            cast(LUMINOSITY, RADIUS);
            run(0.1f);
            float full = mobs.stream().map(RuneSpellRunnerTest::lost).max(Float::compare).orElseThrow();
            for (LivingEntity mob : mobs) {
                boolean saved = !mob.hasStatusEffect(StatusEffectType.REVEALED);
                someSaved |= saved;
                someDidNot |= !saved;
                if (!saved) assertEquals(full, lost(mob), "one roll for the blast");
                else assertTrue(lost(mob) == full || lost(mob) == Math.max(1, (int) (full / 2)), lost(mob) + " of " + full);
            }
        }
        assertTrue(someSaved && someDidNot, "each rolls a save of its own");
    }

    @Test
    void aSaveHalvesTheHitAndSparesItsSideEffects() {
        FixedRolls.install(12, false);
        StubMob cow = sturdy(0, 1.5);
        StubMob goblin = nimble(0, -1.5);
        cast(FIRE, RADIUS, POWER);
        run(0.1f);
        assertEquals(24f, lost(cow));
        assertTrue(cow.hasStatusEffect(StatusEffectType.BURNING));
        assertTrue(cow.getVelocity().z > 0f);
        assertEquals(12f, lost(goblin));
        assertFalse(goblin.hasStatusEffect(StatusEffectType.BURNING));
        assertEquals(0f, goblin.getVelocity().z, 1e-6f, "not thrown either");
    }

    @Test
    void thereIsNoSaveAgainstABoltUnlessItExplodes() {
        FixedRolls.install(12, false);
        StubMob goblin = nimble(5, 0);
        cast(FIRE, PROJECTILE);
        run(0.4f);
        assertEquals(24f, lost(goblin));
        assertTrue(goblin.hasStatusEffect(StatusEffectType.BURNING));
        mobs.clear();
        StubMob other = nimble(5, 0);
        cast(FIRE, PROJECTILE, RADIUS);
        run(0.4f);
        assertEquals(12f, lost(other));
    }

    @Test
    void intAddsToTheRollOnceAndToWhatASaveNeeds() {
        FixedRolls.install(12, false);
        StubMob goblin = nimble(5, 0);
        castWith(20, FIRE, PROJECTILE);
        run(0.4f);
        assertEquals(24f + 5f, lost(goblin));
        mobs.clear();
        StubMob other = nimble(5, 0);
        castWith(20, FIRE, PROJECTILE, RADIUS);
        run(0.4f);
        assertEquals(24f + 5f, lost(other), "13 saves against INT 10's DC of 10, not INT 20's of 15");
    }

    @Test
    void aWeakCastersHitStillDealsSomething() {
        FixedRolls.install(1, false);
        StubMob cow = sturdy(5, 0);
        castWith(1, FIRE, PROJECTILE);
        run(0.4f);
        assertEquals(1f, lost(cow), "2d12 showing 1s, less 5");
    }

    private void sweep(RuneType element) {
        RuneConeSweep.sweep(world, em, CASTER, RuneCone.of(element), new Vector3d(at).add(0, 0.5, 0),
                new Vector3f(1, 0, 0), RUNE_CANTRIP_SWEEP_DAMAGE, 2);
    }

    @Test
    void aSweepAddsIntButDoesNothingToACreatureStillInvulnerable() {
        StubMob cow = sturdy(2, 0);
        sweep(WATER);
        assertEquals(FACE + 2f, lost(cow));
        assertTrue(cow.hasStatusEffect(StatusEffectType.SOAKED));
        cow.removeStatusEffect(StatusEffectType.SOAKED);
        sweep(WATER);
        assertEquals(FACE + 2f, lost(cow), "swallowed");
        assertFalse(cow.hasStatusEffect(StatusEffectType.SOAKED), "with all it carried");
    }

    @Test
    void aLingeringPulseRollsItsDiceAloneAndAllowsASave() {
        FixedRolls.install(12, false);
        StubMob blasted = nimble(0, 0.5);
        castWith(12, LUMINOSITY, RADIUS, DURATION); // DC 11
        run(0.1f);
        assertEquals(12f, lost(blasted), "24 + 1, halved down");
        mobs.clear();
        StubMob goblin = nimble(0, 0.5); // a stub's invulnerability never runs out
        StubMob cow = sturdy(0, -0.5);
        run(1.05f);
        assertEquals(8f / 2, lost(goblin), "a pulse: 1d8 with no bonus, halved");
        assertEquals(8f, lost(cow));
    }
}
