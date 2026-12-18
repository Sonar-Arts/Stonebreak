package com.stonebreak.mobs.entities;

import com.stonebreak.mobs.entities.runes.RuneHold;
import com.stonebreak.player.combat.magic.SpellCast;
import com.stonebreak.player.combat.magic.runes.RuneCast;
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

    @Test
    void aPiercingBoltHurtsEachCreatureOnceAndFliesOn() {
        StubMob near = new StubMob(EntityType.COW, new Vector3d(4.5, 200, 0.5), world);
        StubMob far = new StubMob(EntityType.COW, new Vector3d(9.5, 200, 0.5), world);
        mobs.add(near);
        mobs.add(far);
        cast(KINETIC, PROJECTILE, POWER);
        run(0.6f);
        assertEquals(near.getHealth(), far.getHealth(), 1e-4);
        assertTrue(far.getHealth() < far.getMaxHealth());
    }
}
