package com.stonebreak.mobs.goblin.pack;

import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.mobs.entities.Entity;
import com.stonebreak.mobs.entities.EntityType;
import com.stonebreak.mobs.entities.StubMob;
import com.stonebreak.mobs.entities.combat.MobWeapon;
import com.stonebreak.mobs.goblin.Goblin;
import com.stonebreak.mobs.goblin.GoblinLoadout;
import com.stonebreak.mobs.goblin.GoblinLoadout.Headwear;
import com.stonebreak.mobs.goblin.food.FoodLedger;
import org.joml.Vector3d;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * How goblins band up and hunt: a spawn band is one pack, a loner finds one, a hungry pack picks
 * the nearest animal, and a pack with a meal for everyone stops hunting and rests.
 */
class GoblinPackTest {

    private static final float DT = 0.05f;

    /** Everything in the "world", found by distance like the real entity manager. */
    private final List<Entity> world = new ArrayList<>();
    private final NearbyEntities nearby = (center, radius) -> world.stream()
            .filter(e -> e.isAlive() && e.getPosition().distance(center) <= radius).toList();

    private Goblin goblin(float x, float z) {
        Goblin g = new Goblin(null, new Vector3d(x, 64, z),
                new GoblinLoadout(MobWeapon.DAGGER, Headwear.NONE, null, false));
        world.add(g);
        return g;
    }

    private StubMob animal(EntityType type, float x, float z) {
        StubMob mob = new StubMob(type, new Vector3d(x, 64, z));
        world.add(mob);
        return mob;
    }

    private static GoblinPack band(Goblin... goblins) {
        GoblinPack.formBand(List.of(goblins));
        return goblins[0].pack();
    }

    private static void run(GoblinPack pack, NearbyEntities nearby, float seconds) {
        for (float t = 0; t < seconds; t += DT) {
            pack.tick(DT, nearby);
        }
    }

    @Test
    void aSpawnBandIsOnePackLedByItsFirstGoblin() {
        Goblin a = goblin(0, 0), b = goblin(1, 0), c = goblin(2, 0);
        GoblinPack pack = band(a, b, c);
        assertEquals(3, pack.size());
        assertSame(pack, b.pack());
        assertSame(pack, c.pack());
        assertTrue(pack.isLeader(a));
    }

    @Test
    void whenTheLeaderFallsTheNextGoblinLeads() {
        Goblin a = goblin(0, 0), b = goblin(1, 0);
        GoblinPack pack = band(a, b);
        a.setAlive(false);
        run(pack, nearby, DT);
        assertEquals(1, pack.size());
        assertTrue(pack.isLeader(b));
    }

    @Test
    void aLoneGoblinJoinsTheNearestPackWithinReach() {
        Goblin a = goblin(0, 0), b = goblin(1, 0);
        GoblinPack pack = band(a, b);
        Goblin loner = goblin(GoblinPack.JOIN_RADIUS - 2, 0);
        Goblin farAway = goblin(GoblinPack.JOIN_RADIUS * 4, 0);

        run(loner.pack(), nearby, DT);
        run(farAway.pack(), nearby, DT);

        assertSame(pack, loner.pack());
        assertEquals(3, pack.size());
        assertEquals(1, farAway.pack().size(), "nobody near enough to join");
    }

    @Test
    void twoBandsDoNotMerge() {
        GoblinPack first = band(goblin(0, 0), goblin(1, 0));
        GoblinPack second = band(goblin(3, 0), goblin(4, 0));
        run(first, nearby, 3);
        run(second, nearby, 3);
        assertEquals(2, first.size());
        assertEquals(2, second.size());
        assertNotSame(first, second);
    }

    @Test
    void aHungryPackHuntsTheNearestAnimal() {
        GoblinPack pack = band(goblin(0, 0), goblin(1, 0));
        animal(EntityType.COW, 20, 0);
        StubMob sheep = animal(EntityType.SHEEP, 8, 0);
        goblin(5, 5); // another goblin is not prey
        animal(EntityType.SHEEP, GoblinPack.PREY_RADIUS + 5, 0); // too far to notice

        run(pack, nearby, DT);

        assertEquals(GoblinPack.Task.HUNT, pack.task());
        assertSame(sheep, pack.quarry());
    }

    @Test
    void killedQuarryIsReplacedByTheNextNearest() {
        GoblinPack pack = band(goblin(0, 0), goblin(1, 0));
        StubMob sheep = animal(EntityType.SHEEP, 5, 0);
        run(pack, nearby, DT); // the only animal about: both go for it
        StubMob cow = animal(EntityType.COW, 10, 0);
        sheep.setAlive(false);
        assertNull(pack.quarry(), "a dead quarry is not hunted");
        run(pack, nearby, GoblinPack.PREY_SCAN_SECONDS + DT);
        assertSame(cow, pack.quarry());
    }

    @Test
    void aPackWithAMealForEveryGoblinAndALittleOverStopsHuntingAndRests() {
        Goblin a = goblin(0, 0), b = goblin(1, 0), c = goblin(2, 0);
        GoblinPack pack = band(a, b, c);
        animal(EntityType.COW, 6, 0);
        animal(EntityType.CHICKEN, 8, 0);
        run(pack, nearby, DT);
        assertEquals(GoblinPack.Task.HUNT, pack.task());

        // The cow is down and its beef is in b's pockets: three meals for three goblins, none spare.
        b.inventory().add(new ItemStack(ItemType.RAW_BEEF, 1));
        run(pack, nearby, DT);
        assertEquals(GoblinPack.Task.HUNT, pack.task(), "it hunts on for a meal to spare");

        // The chicken too: four meals, one over.
        c.inventory().add(new ItemStack(ItemType.RAW_CHICKEN, 1));
        run(pack, nearby, DT);

        assertEquals(GoblinPack.Task.ROAM, pack.task());
        assertNull(pack.quarry());
        assertEquals(FoodLedger.MIN_COOLDOWN_SECONDS, pack.ledger().cooldown(), 1.0f);
    }

    @Test
    void aHuntThatFindsNothingIsCalledOff() {
        GoblinPack pack = band(goblin(0, 0), goblin(1, 0));
        run(pack, nearby, DT);
        assertEquals(GoblinPack.Task.HUNT, pack.task());
        run(pack, nearby, GoblinPack.FRUITLESS_HUNT_SECONDS + 1);
        assertEquals(GoblinPack.Task.ROAM, pack.task());
    }

    @Test
    void quarryThatOutrunsTheLeashIsGivenUp() {
        GoblinPack pack = band(goblin(0, 0), goblin(1, 0));
        StubMob sheep = animal(EntityType.SHEEP, 10, 0);
        run(pack, nearby, DT);
        assertSame(sheep, pack.quarry());
        sheep.setPosition(new Vector3d(GoblinPack.PREY_LEASH + 5, 64, 0));
        run(pack, nearby, DT);
        assertNull(pack.quarry());
    }

    @Test
    void quarryThePackCannotGetCloserToIsLetGoForAnother() {
        GoblinPack pack = band(goblin(0, 0), goblin(1, 0));
        StubMob stuck = animal(EntityType.SHEEP, 6, 0);   // on a ledge the goblins never reach
        run(pack, nearby, DT); // the only animal about: both go for it
        StubMob other = animal(EntityType.COW, 20, 0);
        assertSame(stuck, pack.quarry());
        run(pack, nearby, GoblinPack.QUARRY_STALL_SECONDS + GoblinPack.PREY_SCAN_SECONDS + 0.5f);
        assertSame(other, pack.quarry(), "it gave up on the sheep and went for the cow");
    }

    @Test
    void aHuntThatCatchesNothingEndsEvenWhileChasing() {
        GoblinPack pack = band(goblin(0, 0), goblin(1, 0));
        StubMob sheep = animal(EntityType.SHEEP, 6, 0);
        run(pack, nearby, DT);
        // The goblins keep closing in, but never land a blow.
        for (float t = 0; t < GoblinPack.HUNT_DEADLINE_SECONDS + 1 && pack.task() == GoblinPack.Task.HUNT; t += 1f) {
            sheep.setPosition(new Vector3d(6 - (t % 5), 64, 0));
            run(pack, nearby, 1f);
        }
        assertEquals(GoblinPack.Task.ROAM, pack.task());
    }

    @Test
    void huntersSpreadOverAnotherAnimalForAMealToSpare() {
        Goblin a = goblin(0, 0), b = goblin(1, 0);
        GoblinPack pack = band(a, b);
        StubMob sheep = animal(EntityType.SHEEP, 5, 0); // two meals for two goblins: nothing over
        StubMob chicken = animal(EntityType.CHICKEN, 9, 0);
        run(pack, nearby, DT);
        assertSame(sheep, pack.quarryOf(a));
        assertSame(chicken, pack.quarryOf(b), "the other goes for the bird: three meals, one to spare");
    }

    @Test
    void aCamplessBandLooksForACampAsSoonAsItsHuntEnds() {
        GoblinPack pack = band(goblin(0, 0), goblin(1, 0));
        pack.abandonPlan(); // its last search found nowhere: it roams a while before looking again
        assertEquals(GoblinPack.SEARCH_RETRY_SECONDS, pack.searchCooldown(), 0.01f);
        run(pack, nearby, DT);
        assertEquals(GoblinPack.Task.HUNT, pack.task(), "hungry and nowhere to camp: it hunts meanwhile");
        run(pack, nearby, GoblinPack.FRUITLESS_HUNT_SECONDS + 1);
        assertEquals(GoblinPack.Task.ROAM, pack.task());
        assertEquals(0.0f, pack.searchCooldown(), "the hunt is over: making camp comes first again, at once");
    }

    @Test
    void aCamplessBandCarryingMeatLooksAgainSooner() {
        Goblin a = goblin(0, 0);
        GoblinPack pack = band(a, goblin(1, 0));
        a.inventory().add(new ItemStack(ItemType.RAW_MUTTON, 1));
        pack.abandonPlan();
        assertEquals(GoblinPack.MEAT_SEARCH_RETRY_SECONDS, pack.searchCooldown(), 0.01f,
                "meat it cannot cook without a fire");
    }

    @Test
    void aHungryBandHuntsInsteadOfScoutingOn() {
        GoblinPack pack = band(goblin(0, 0), goblin(1, 0));
        animal(EntityType.SHEEP, 6, 0);
        pack.scoutTo(new Vector3d(60, 64, 0)); // nowhere to camp round here
        assertTrue(pack.scouting());
        run(pack, nearby, DT);
        assertEquals(GoblinPack.Task.HUNT, pack.task(), "hungry: the hunt takes the place of the walk");
        assertNull(pack.trek(), "the search follows from wherever the hunt goes");
    }

    @Test
    void aFedBandKeepsScoutingForACamp() {
        Goblin a = goblin(0, 0);
        GoblinPack pack = band(a, goblin(1, 0));
        a.inventory().add(new ItemStack(ItemType.RAW_BEEF, 2)); // meat enough: no hunt yet
        animal(EntityType.SHEEP, 6, 0);
        pack.scoutTo(new Vector3d(60, 64, 0));
        run(pack, nearby, 1);
        assertEquals(GoblinPack.Task.ROAM, pack.task());
        assertTrue(pack.scouting(), "on to fresh ground to look for a camp");
        pack.trekDone();
        assertTrue(!pack.scouting() && pack.trek() == null && pack.searchCooldown() == 0.0f,
                "there: it looks round at once");
    }

    @Test
    void aMigrationIsNoScoutingWalk() {
        GoblinPack pack = band(goblin(0, 0), goblin(1, 0));
        pack.scoutTo(new Vector3d(60, 64, 0));
        pack.migrate(new com.openmason.engine.util.BlockPos(0, 64, 0), new Vector3d(-60, 64, 0));
        assertTrue(pack.trek() != null && !pack.scouting(), "a band leaving its camp does not stop to hunt");
    }

    // ----- Roles ---------------------------------------------------------------------------

    @Test
    void aBandHasALeaderAndACookWhoIsSomeoneElse() {
        Goblin a = goblin(0, 0), b = goblin(1, 0), c = goblin(2, 0);
        GoblinPack pack = band(a, b, c);
        assertSame(a, pack.leader());
        assertTrue(pack.cook() != null && pack.cook() != a, "the leader hands the cooking to another");
        assertTrue(pack.rolesOf(pack.cook()).contains(GoblinPack.Role.COOK));
        assertTrue(pack.rolesOf(a).contains(GoblinPack.Role.LEADER));
    }

    @Test
    void aGoblinOnItsOwnIsBothLeaderAndCook() {
        Goblin a = goblin(0, 0);
        GoblinPack pack = a.pack();
        assertEquals(java.util.EnumSet.allOf(GoblinPack.Role.class), pack.rolesOf(a));
    }

    @Test
    void whenTheLeaderIsKilledTheHardiestGoblinLeftTakesOver() {
        Goblin a = goblin(0, 0), b = goblin(1, 0), c = goblin(2, 0);
        GoblinPack pack = band(a, b, c);
        b.setHealth(b.getMaxHealth() * 0.3f);
        a.setAlive(false);
        run(pack, nearby, DT);
        assertSame(c, pack.leader(), "the unhurt goblin leads, not the wounded one");
        assertNotSame(c, pack.cook(), "and someone else cooks");
        assertSame(b, pack.cook());
    }

    @Test
    void whenTheCookIsKilledAnotherGoblinCooks() {
        Goblin a = goblin(0, 0), b = goblin(1, 0), c = goblin(2, 0);
        GoblinPack pack = band(a, b, c);
        Goblin cook = pack.cook();
        cook.setAlive(false);
        run(pack, nearby, DT);
        assertTrue(pack.cook() != null && pack.cook() != cook && pack.cook() != a);
        assertSame(a, pack.leader(), "the leader is untouched");
    }

    @Test
    void theLastGoblinStandingLeadsAndCooks() {
        Goblin a = goblin(0, 0), b = goblin(1, 0);
        GoblinPack pack = band(a, b);
        assertSame(b, pack.cook());
        a.setAlive(false);
        run(pack, nearby, DT);
        assertSame(b, pack.leader());
        assertSame(b, pack.cook(), "one goblin can be both");
    }

    // ----- Splitting the hunt --------------------------------------------------------------

    @Test
    void huntersFanOutOverAsManyAnimalsAsTheyNeed() {
        Goblin a = goblin(0, 0), b = goblin(0, 1), c = goblin(0, 2);
        GoblinPack pack = band(a, b, c);
        animal(EntityType.CHICKEN, 5, 0);
        animal(EntityType.CHICKEN, 6, 2);
        animal(EntityType.CHICKEN, 5, 4);
        run(pack, nearby, DT);
        java.util.Set<Object> quarries = new java.util.HashSet<>();
        for (Goblin g : pack.members()) {
            assertTrue(pack.quarryOf(g) != null, "every goblin has an animal of its own");
            quarries.add(pack.quarryOf(g));
        }
        assertEquals(3, quarries.size(), "three meals wanted: one chicken each, not all on one");
    }

    @Test
    void aCowTakesTwoHuntersAndNoMoreAnimalsThanNeeded() {
        Goblin a = goblin(0, 0), b = goblin(1, 0);
        GoblinPack pack = band(a, b);
        StubMob cow = animal(EntityType.COW, 6, 0);
        animal(EntityType.CHICKEN, 6, 6);
        run(pack, nearby, DT);
        assertSame(cow, pack.quarryOf(a));
        assertSame(cow, pack.quarryOf(b), "one cow feeds both: no need to chase the chicken");
    }

    @Test
    void anAnimalOutOfReachOfOneHunterIsLetGoByAll() {
        Goblin a = goblin(0, 0), b = goblin(1, 0);
        GoblinPack pack = band(a, b);
        StubMob sheep = animal(EntityType.SHEEP, 6, 0);
        run(pack, nearby, DT); // the only animal about: both go for it
        StubMob cow = animal(EntityType.COW, 12, 0);
        assertSame(sheep, pack.quarryOf(a));
        assertSame(sheep, pack.quarryOf(b));
        pack.reportUnreachable(a, sheep);
        assertNull(pack.quarryOf(b), "nobody chases what the routes say cannot be reached");
        run(pack, nearby, GoblinPack.PREY_SCAN_SECONDS + DT);
        assertSame(cow, pack.quarryOf(a));
        assertSame(cow, pack.quarryOf(b));
    }

    @Test
    void aBandTrekkingToANewHomeDoesNotStopToHunt() {
        GoblinPack pack = band(goblin(0, 0), goblin(1, 0));
        animal(EntityType.SHEEP, 6, 0);
        pack.migrate(new com.openmason.engine.util.BlockPos(0, 64, 0), new Vector3d(60, 64, 0));
        run(pack, nearby, 1);
        assertEquals(GoblinPack.Task.ROAM, pack.task(), "camp first: it hunts once it has looked for a site");
        pack.trekDone();
        run(pack, nearby, DT);
        assertEquals(GoblinPack.Task.HUNT, pack.task(), "nowhere to search here (no world): it hunts meanwhile");
    }
}
