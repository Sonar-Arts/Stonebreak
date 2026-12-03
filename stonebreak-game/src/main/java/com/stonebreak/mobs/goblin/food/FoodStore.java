package com.stonebreak.mobs.goblin.food;

import com.stonebreak.items.ItemStack;

import java.util.List;

/**
 * Somewhere goblins keep meat: a goblin's pockets, a pack's pockets together, later a camp's chest.
 * Food is counted in goblin-meals ({@link com.stonebreak.items.FoodRules#goblinFood}). Raw meat counts
 * toward {@link #food} — it is a meal once cooked — but only cooked meat is ever eaten
 * ({@link #edible}, {@link #eatOne}).
 */
public interface FoodStore {

    /** Goblin-meals held, raw and cooked. */
    int food();

    /** Goblin-meals held that may be eaten now: cooked meat only. */
    int edible();

    /** Takes one cooked meat item out to eat; its food value, or zero when there is none. Raw meat is never eaten. */
    int eatOne();

    /** Puts {@code stack} in as far as there is room; what did not fit, or {@code null} when all of it did. */
    ItemStack add(ItemStack stack);

    /** Several stores seen as one: food sums, eating and adding go to the first that can. */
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
            public int edible() {
                int total = 0;
                for (FoodStore s : stores) {
                    total += s.edible();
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
