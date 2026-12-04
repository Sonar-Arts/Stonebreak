package com.stonebreak.mobs.goblin.food;

import com.stonebreak.world.TimeOfDay;

/**
 * The goblins' stomach and their reason to hunt — pure bookkeeping, no world.
 *
 * <p><b>Hunger.</b> It builds at {@link #MEALS_PER_GOBLIN_PER_DAY} per goblin per in-game day
 * ({@link #tick}) and is only ever paid by a goblin EATING: one goblin, one meal ({@link #eat}),
 * taken from a {@link FoodStore} by a goblin that went to it (EatBehavior). Nothing is eaten
 * behind the goblins' backs; only a camp frozen with its chunk, whose goblins are not in the world,
 * settles its meals in one go when it lives through its time away ({@link #settle}). A meat item
 * worth more than one meal leaves the rest as leftovers ({@link #leftovers}): one cow's beef feeds
 * three goblins one meal each, not one goblin three times.
 *
 * <p><b>Food and raw meat.</b> Food is cooked meat: {@link #foodInHand} is the cooked meals in the
 * store plus the leftovers. Raw meat is not food, but it is kept track of: it will be food once
 * the cook has had it on the fire, so it counts toward whether the camp needs meat
 * ({@link #stocked}, which also takes off the meals already owed). A hunt starts when the stocked meals fall below {@link #HUNT_BELOW} per goblin —
 * never sooner than {@link #MIN_COOLDOWN_SECONDS} after the last one ended — and it is done once
 * there is a meal for every goblin and a little over ({@link #huntTarget}: a quarter more, at least
 * one meal), raw or cooked, so a camp keeps a slight cushion rather than running down to its last
 * meal. Overshoot past that is fine: a cow brought down for a pack of two is still a whole cow.
 */
public final class FoodLedger {

    /** Meals each goblin eats per in-game day. */
    public static final float MEALS_PER_GOBLIN_PER_DAY = 1.0f;
    /** Stocked meals per goblin below which the pack goes hunting. */
    public static final float HUNT_BELOW = 0.5f;
    /** Meals per goblin a hunt brings in on top of one each: a slight excess put by. */
    public static final float SURPLUS_PER_GOBLIN = 0.25f;
    /** The least excess a hunt brings in, however small the band. */
    public static final int MIN_SURPLUS = 1;
    /** Rest after a hunt before the next may start, however hungry. */
    public static final float MIN_COOLDOWN_SECONDS = 180.0f;
    /** Owed meals at which someone goes to eat: a whole meal. */
    public static final float MEAL = 1.0f;

    private float owed;
    private float credit;
    private float cooldown;
    /**
     * Meals goblins are on their way to eat, each with the seconds left before it lapses — so a
     * goblin that died or left the world on the way cannot hold a meal for ever. Not saved.
     */
    private final java.util.ArrayList<float[]> claims = new java.util.ArrayList<>();
    /** A claim not eaten or given back in this long lapses. */
    public static final float CLAIM_SECONDS = 90.0f;

    /** Advances {@code deltaSeconds}: hunger builds for {@code population} goblins. Nothing is eaten here. */
    public void tick(float deltaSeconds, int population) {
        cooldown = Math.max(0.0f, cooldown - deltaSeconds);
        owed += population * MEALS_PER_GOBLIN_PER_DAY * deltaSeconds / TimeOfDay.DAY_LENGTH_SECONDS;
        // Unpaid hunger does not pile up past a day's worth: a starving pack is just hungry.
        owed = Math.min(owed, Math.max(MEAL, population * MEALS_PER_GOBLIN_PER_DAY));
        for (float[] left : claims) {
            left[0] -= deltaSeconds;
        }
        claims.removeIf(left -> left[0] <= 0.0f);
    }

    /** Meals owed: the hunger nobody has eaten for yet. */
    public float owed() {
        return owed;
    }

    /** Whether a whole meal is owed: time for someone to go and eat. */
    public boolean mealDue() {
        return owed >= MEAL - 1.0e-4f;
    }

    /**
     * Claims one owed meal for a goblin on its way to eat, so the camp does not send everyone for
     * the one meal it owes.
     *
     * @return whether a meal was free to claim (owed beyond the meals already claimed)
     */
    public boolean claimMeal() {
        if (!mealFree()) {
            return false;
        }
        claims.add(new float[] {CLAIM_SECONDS});
        return true;
    }

    /** A goblin that claimed a meal ate it or gave up. */
    public void releaseMeal() {
        if (!claims.isEmpty()) {
            claims.remove(claims.size() - 1);
        }
    }

    /** Goblins on their way to eat a meal. */
    public int mealsClaimed() {
        return claims.size();
    }

    /** Whether a meal is owed that nobody is on the way to eat yet. */
    public boolean mealFree() {
        return owed - claims.size() >= MEAL - 1.0e-4f;
    }

    /** Whether there is a meal to eat: leftovers, or cooked meat in {@code store}. */
    public boolean canEat(FoodStore store) {
        return credit >= MEAL - 1.0e-4f || store.food() > 0;
    }

    /**
     * One goblin eats one meal: out of the leftovers when there are enough, else it starts on a
     * cooked item from {@code store} (what that item is worth past one meal stays as leftovers).
     *
     * @return whether it ate (false: no meal owed, or nothing cooked to eat)
     */
    public boolean eat(FoodStore store) {
        if (!mealDue()) {
            return false;
        }
        if (credit < MEAL - 1.0e-4f) {
            int meal = store.eatOne();
            if (meal <= 0) {
                return false;
            }
            credit += meal;
        }
        credit = Math.max(0.0f, credit - MEAL);
        owed = Math.max(0.0f, owed - MEAL);
        return true;
    }

    /**
     * Pays everything owed out of {@code store} as far as it goes — only for a camp living through
     * its time frozen, when none of its goblins was in the world to eat.
     */
    public void settle(FoodStore store) {
        while (owed > credit) {
            int meal = store.eatOne();
            if (meal <= 0) {
                break;
            }
            credit += meal;
        }
        float paid = Math.min(owed, credit);
        owed -= paid;
        credit -= paid;
    }

    /** Meals left of an item already started on. */
    public float leftovers() {
        return credit;
    }

    /** Food in hand: cooked meals in {@code store} plus the leftovers. Raw meat is not food. */
    public float foodInHand(FoodStore store) {
        return store.food() + credit;
    }

    /**
     * Meals put by for the days ahead: the food in hand plus the raw meat still to cook, less the
     * meals already owed (eaten as soon as someone gets to the food) — what decides hunting.
     */
    public float stocked(FoodStore store) {
        return foodInHand(store) + store.raw() - owed;
    }

    public boolean shouldHunt(FoodStore store, int population) {
        return cooldown <= 0.0f && stocked(store) < HUNT_BELOW * population;
    }

    /**
     * The meals a hunt fills the stores to for {@code population} goblins: one each and a slight
     * excess — a quarter more, at least {@link #MIN_SURPLUS} (3 goblins: 4, 4: 5, 8: 10, 12: 15).
     */
    public static int huntTarget(int population) {
        if (population <= 0) {
            return 0;
        }
        return population + Math.max(MIN_SURPLUS, Math.round(population * SURPLUS_PER_GOBLIN));
    }

    /** Meals still to bring in before the hunt is done (0 once {@link #satisfied}). */
    public float shortfall(FoodStore store, int population) {
        return Math.max(0.0f, huntTarget(population) - stocked(store));
    }

    /**
     * Whether the stores reach the {@link #huntTarget}, raw or cooked — the hunt can end. Within
     * half a meal: the item being eaten is already a sliver short by the time the hunters are counted.
     */
    public boolean satisfied(FoodStore store, int population) {
        return stocked(store) > huntTarget(population) - 0.5f;
    }

    /**
     * Takes over {@code other}'s stomach — a band settling into a camp brings its hunger, the meal
     * it is part-way through, and its rest after the last hunt.
     */
    public void absorb(FoodLedger other) {
        owed += other.owed;
        credit += other.credit;
        cooldown = Math.max(cooldown, other.cooldown);
        other.owed = 0.0f;
        other.credit = 0.0f;
    }

    /** Meals left over from something eaten outside the ledger (a goblin paid for out of the stash). */
    public void addCredit(float meals) {
        credit += Math.max(0.0f, meals);
    }

    /** A hunt ended: rest before the next. */
    public void huntEnded() {
        cooldown = MIN_COOLDOWN_SECONDS;
    }

    /** Seconds until the pack may hunt again. */
    public float cooldown() {
        return cooldown;
    }
}
