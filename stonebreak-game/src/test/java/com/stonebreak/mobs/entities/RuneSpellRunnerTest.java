package com.stonebreak.mobs.entities;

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

    @BeforeEach
    void bind() {
        world.setEntityManager(em);
        doAnswer(i -> spawned.add(i.getArgument(0))).when(em).addEntity(any());
        when(em.getLivingEntities()).thenReturn(mobs);
        when(em.getEntitiesInRange(any(), anyDouble())).thenAnswer(i -> mobs.stream()
                .filter(m -> m.getPosition().distance((org.joml.Vector3dc) i.getArgument(0)) < 1).toList());
    }

    private RuneCast cast(RuneType... runes) {
        RuneCast cast = RuneCast.of(1, SpellPattern.of(runes), SpellCast.BASE, 0);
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
        assertEquals(RUNE_BASE_DAMAGE, lost(near), 1e-3);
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

        assertEquals(damage, lost(first), 1e-3, "the chain never comes back");
        assertEquals(damage * RUNE_ELECTRIC_CHAIN_FALLOFF, lost(second), 1e-3);
        assertEquals(damage * RUNE_ELECTRIC_CHAIN_FALLOFF * RUNE_ELECTRIC_CHAIN_FALLOFF, lost(third), 1e-3);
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
        assertEquals(damage / 2 * RUNE_ELECTRIC_CHAIN_FALLOFF, lost(second), 1e-3);
        assertFalse(second.hasStatusEffect(StatusEffectType.BURNING), "the fire stays behind");
        assertEquals(0f, lost(friend));
    }

    @Test
    void aJumpDoesNotSwallowTheSpellsOwnHit() {
        StubMob a = sturdy(1, 0);
        StubMob b = sturdy(0, 1);
        soak(a, b);
        float damage = cast(ELECTRICITY, RADIUS).plan().first().damage();
        run(0.1f);
        assertTrue(lost(a) >= damage - 1e-3 && lost(b) >= damage - 1e-3, lost(a) + ", " + lost(b));
    }

    @Test
    void blightThenFireLandsItsHitButLeavesNoRot() {
        StubMob cow = sturdy(5, 0);
        cast(BLIGHT, FIRE, PROJECTILE);
        run(0.4f);
        assertTrue(lost(cow) >= RUNE_BASE_DAMAGE);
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
        assertEquals(RUNE_BASE_DAMAGE, lost(foe), 1e-3);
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
        assertEquals(0, RuneConeSweep.sweep(world, em, CASTER, RuneCone.FLAME, List.of(FIRE), palm, aim, 5f));
        assertOnlyCleansed(friend);
    }

    @Test
    void aLuminosityBoltReveals() {
        StubMob cow = sturdy(5, 0);
        cast(LUMINOSITY, PROJECTILE);
        run(0.4f);
        assertTrue(cow.hasStatusEffect(StatusEffectType.REVEALED));
        assertEquals(RUNE_BASE_DAMAGE, lost(cow), 1e-3, "no bonus damage");
    }

    @Test
    void aKineticBoltHitsHarderTheFurtherItFlew() {
        StubMob near = sturdy(3, 0);
        StubMob far = sturdy(15, 0);
        var bolt = cast(KINETIC, PROJECTILE, POWER).plan().first();
        run(1f);
        assertEquals(bolt.damage() * kinetic(3 / bolt.range()), lost(near), 1.5);
        assertEquals(bolt.damage() * kinetic(15 / bolt.range()), lost(far), 1.5);
        assertTrue(lost(near) < lost(far));
    }

    @Test
    void aKineticBurstHitsHarderAtItsEdge() {
        StubMob near = sturdy(0.2, 0);
        StubMob edge = sturdy(0, 2);
        var burst = cast(KINETIC, RADIUS).plan().first();
        run(0.1f);
        assertEquals(burst.damage() * kinetic(0.2 / burst.radius()), lost(near), 0.1);
        assertEquals(burst.damage() * kinetic(2 / burst.radius()), lost(edge), 0.1);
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
}
