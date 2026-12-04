package com.stonebreak.mobs.goblin.food;

import com.stonebreak.items.ItemStack;

import java.util.List;

/**
 * Somewhere goblins keep meat: a goblin's pockets, a pack's pockets together, a camp's chest.
 * Counted in goblin-meals ({@link com.stonebreak.items.FoodRules#goblinFood}). Only cooked meat is
 * FOOD ({@link #food}) — the only thing a goblin eats ({@link #eatOne}). Raw meat is kept track of
 * on its own ({@link #raw}, {@link #rawCount}): it is what the cook still has to put on the fire,
 * and it counts toward whether the camp needs to hunt (FoodLedger#stocked), never toward its food.
 */
public interface FoodStore {

    /** Food held: goblin-meals of cooked meat. */
    int food();

    /** Goblin-meals of raw meat held — food once cooked, nothing anyone eats before. */
    int raw();

    /** Raw meat items held (cuts still to cook). */
    int rawCount();

    /** Takes one cooked meat item out to eat; its food value, or zero when there is none. Raw meat is never eaten. */
    int eatOne();

    /** Puts {@code stack} in as far as there is room; what did not fit, or {@code null} when all of it did. */
    ItemStack add(ItemStack stack);

    /** Several stores seen as one: counts sum, eating and adding go to the first that can. */
    static FoodStore union(List<? extends FoodStore> stores) {
        return new FoodStore() {
            @Override
            public int food() {
                int total = 0;
                for (FoodStore s : stores) {
                    total += s.food();
                }
                return total;
            }

            @Override
            public int raw() {
                int total = 0;
                for (FoodStore s : stores) {
                    total += s.raw();
                }
                return total;
            }

            @Override
            public int rawCount() {
                int total = 0;
                for (FoodStore s : stores) {
                    total += s.rawCount();
                }
                return total;
            }

            @Override
            public int eatOne() {
                for (FoodStore s : stores) {
                    int value = s.eatOne();
                    if (value > 0) {
                        return value;
                    }
                }
                return 0;
            }

            @Override
            public ItemStack add(ItemStack stack) {
                ItemStack left = stack;
                for (FoodStore s : stores) {
                    if (left == null) {
                        break;
                    }
                    left = s.add(left);
                }
                return left;
            }
        };
    }
}
