package com.stonebreak.mobs.goblin.food;

import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.world.TimeOfDay;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** When a pack is hungry enough to hunt, when it has caught enough, and how it eats. */
class FoodLedgerTest {

    private static final float DAY = TimeOfDay.DAY_LENGTH_SECONDS;

    private static StackFoodStore storeWith(ItemType item, int count) {
        StackFoodStore store = new StackFoodStore(4);
        if (count > 0) {
            assertNull(store.add(new ItemStack(item, count)));
        }
        return store;
    }

    /** Ticks a day in 100 steps, a goblin eating whenever a meal is due — as the camp's goblins do. */
    private static int liveADay(FoodLedger ledger, int population, FoodStore store) {
        int meals = 0;
        for (int i = 0; i < 100; i++) {
            ledger.tick(DAY / 100, population);
            while (ledger.eat(store)) {
                meals++;
            }
        }
        return meals;
    }

    @Test
    void anEmptyHandedPackHuntsAtOnce() {
        FoodLedger ledger = new FoodLedger();
        assertTrue(ledger.shouldHunt(storeWith(ItemType.RAW_BEEF, 0), 3));
    }

    @Test
    void aHuntIsDoneOnceThereIsAMealForEveryGoblinAndALittleOver() {
        FoodLedger ledger = new FoodLedger();
        assertEquals(4, FoodLedger.huntTarget(3), "three goblins: three meals and one spare");
        assertFalse(ledger.satisfied(storeWith(ItemType.RAW_MUTTON, 1), 3), "one sheep feeds two");
        assertFalse(ledger.satisfied(storeWith(ItemType.RAW_BEEF, 1), 3), "one cow feeds three, with nothing spare");
        assertTrue(ledger.satisfied(storeWith(ItemType.RAW_MUTTON, 2), 3), "two sheep: a meal each and one over");
        StackFoodStore cowAndBird = storeWith(ItemType.RAW_BEEF, 1);
        cowAndBird.add(new ItemStack(ItemType.RAW_CHICKEN, 1));
        assertTrue(ledger.satisfied(cowAndBird, 3));
    }

    @Test
    void theExcessIsSlightAQuarterMoreAtLeastOneMeal() {
        assertEquals(2, FoodLedger.huntTarget(1));
        assertEquals(5, FoodLedger.huntTarget(4));
        assertEquals(10, FoodLedger.huntTarget(8));
        assertEquals(15, FoodLedger.huntTarget(12));
        assertEquals(0, FoodLedger.huntTarget(0));
    }

    @Test
    void aFedPackRestsAfterItsHuntEvenIfHungryAgain() {
        FoodLedger ledger = new FoodLedger();
        StackFoodStore empty = storeWith(ItemType.RAW_BEEF, 0);
        ledger.huntEnded();
        assertFalse(ledger.shouldHunt(empty, 2), "cooling down");
        ledger.tick(FoodLedger.MIN_COOLDOWN_SECONDS + 1, 2);
        assertTrue(ledger.shouldHunt(empty, 2));
    }

    @Test
    void nothingIsEatenWithoutAGoblinEatingIt() {
        FoodLedger ledger = new FoodLedger();
        StackFoodStore store = storeWith(ItemType.COOKED_BEEF, 2);
        for (int i = 0; i < 100; i++) {
            ledger.tick(DAY / 100, 3); // hunger builds; nobody goes to eat
        }
        assertEquals(6, store.food(), "no food vanished on its own");
        assertEquals(3.0f, ledger.owed(), 0.01f, "the meals are owed instead");
        assertTrue(ledger.mealDue());
    }

    @Test
    void aCowFeedsThreeGoblinsAMealEachNotOneGoblinThreeTimes() {
        FoodLedger ledger = new FoodLedger();
        StackFoodStore store = storeWith(ItemType.COOKED_BEEF, 1);
        assertEquals(3, liveADay(ledger, 3, store), "three meals eaten");
        assertEquals(0, store.food(), "the beef was eaten");
        assertEquals(0.0f, ledger.foodInHand(store), 0.05f, "and fed the three of them");
    }

    @Test
    void aGoblinEatsOnlyWhenAWholeMealIsOwed() {
        FoodLedger ledger = new FoodLedger();
        StackFoodStore store = storeWith(ItemType.COOKED_CHICKEN, 2);
        ledger.tick(DAY / 2, 1);
        assertFalse(ledger.eat(store), "half a meal owed: not yet");
        ledger.tick(DAY / 2, 1);
        assertTrue(ledger.eat(store));
        assertEquals(1, store.food());
        assertFalse(ledger.eat(store), "fed");
    }

    @Test
    void claimsStopEveryoneGoingForTheOneMealOwed() {
        FoodLedger ledger = new FoodLedger();
        ledger.tick(DAY / 4, 4); // one meal owed among four
        assertTrue(ledger.mealFree());
        assertTrue(ledger.claimMeal());
        assertFalse(ledger.claimMeal(), "the one meal is taken");
        assertFalse(ledger.mealFree());
        ledger.releaseMeal(); // gave up on the way
        assertTrue(ledger.claimMeal());
    }

    @Test
    void aClaimLapsesIfTheGoblinNeverComesBack() {
        FoodLedger ledger = new FoodLedger();
        ledger.tick(DAY / 4, 4);
        assertTrue(ledger.claimMeal());
        ledger.tick(FoodLedger.CLAIM_SECONDS + 1, 0);
        assertTrue(ledger.mealFree(), "the claim lapsed: the meal is still owed and free");
    }

    @Test
    void foodRunsDownUntilThePackHuntsAgain() {
        FoodLedger ledger = new FoodLedger();
        StackFoodStore store = storeWith(ItemType.COOKED_MUTTON, 2); // 4 meals for 4 goblins
        assertFalse(ledger.shouldHunt(store, 4));
        float hours = 0;
        while (!ledger.shouldHunt(store, 4) && hours < 48) {
            ledger.tick(DAY / 24, 4);
            while (ledger.eat(store)) {
                // the goblins go and eat what is owed
            }
            hours++;
        }
        // Below half a meal each = under 2 of 4 meals left, i.e. a little over half a day.
        assertTrue(hours > 12 && hours <= 14, "hunted again after " + hours + "h");
    }

    @Test
    void rawMeatCountsTowardTheHuntButIsNeverFoodNorEaten() {
        FoodLedger ledger = new FoodLedger();
        StackFoodStore store = storeWith(ItemType.RAW_BEEF, 1);
        assertFalse(ledger.shouldHunt(store, 3), "a cow's raw beef is three meals once cooked: no need to hunt");
        assertEquals(1.0f, ledger.shortfall(store, 3), 0.01f, "though a hunt under way would bring in one more");
        assertEquals(0.0f, ledger.foodInHand(store), "but it is not food");
        assertEquals(3.0f, ledger.stocked(store));
        assertEquals(0, liveADay(ledger, 3, store), "nobody ate it raw");
        assertEquals(3, store.raw());
        assertEquals(0, store.food());
    }

    @Test
    void settlingPaysWhatIsOwedForACampNobodyWasHomeIn() {
        FoodLedger ledger = new FoodLedger();
        StackFoodStore store = storeWith(ItemType.COOKED_BEEF, 1);
        ledger.tick(DAY / 2, 4); // two meals owed
        ledger.settle(store);
        assertEquals(0.0f, ledger.owed(), 0.01f);
        assertEquals(1.0f, ledger.leftovers(), 0.01f, "a third of the beef is left over");
    }
}
