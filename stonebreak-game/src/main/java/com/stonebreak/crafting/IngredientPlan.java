package com.stonebreak.crafting;

import com.stonebreak.items.Inventory;
import com.stonebreak.items.ItemStack;

import java.util.function.IntFunction;

/**
 * Which stacks a craft takes its parts from. Parts that demand one exact item choose first, so
 * "any planks" never eats the planks another part needs; the backpack is used up before the hotbar.
 *
 * <p>Slots are the 36 inventory slots in save order: 0-8 hotbar, 9-35 main.
 */
public final class IngredientPlan {

    private static final int SLOTS = Inventory.TOTAL_SLOTS;

    private IngredientPlan() {
    }

    /**
     * How many units each slot gives up for {@code times} crafts, or null when there are not
     * enough parts. Changes nothing.
     */
    public static int[] of(Recipe recipe, IntFunction<ItemStack> slots, int times) {
        int[] take = new int[SLOTS];
        return assign(recipe, slots, times, take, true) && assign(recipe, slots, times, take, false)
                ? take : null;
    }

    private static boolean assign(Recipe recipe, IntFunction<ItemStack> slots, int times, int[] take,
                                  boolean exact) {
        for (Recipe.Part part : recipe.getParts()) {
            if (part.ingredient() instanceof Ingredient.Single != exact) continue;
            int missing = part.count() * times;
            for (int k = 0; k < SLOTS && missing > 0; k++) {
                int i = (k + Inventory.HOTBAR_SIZE) % SLOTS; // main, then hotbar
                ItemStack s = slots.apply(i);
                if (s.isEmpty() || !part.ingredient().test(s.getItem())) continue;
                int used = Math.min(missing, s.getCount() - take[i]);
                take[i] += used;
                missing -= used;
            }
            if (missing > 0) return false;
        }
        return true;
    }

    /** How many times {@code recipe} could be made from {@code slots}, up to {@code limit}. */
    public static int craftable(Recipe recipe, IntFunction<ItemStack> slots, int limit) {
        int times = 0;
        while (times < limit && of(recipe, slots, times + 1) != null) times++;
        return times;
    }

    /** How many items in {@code slots} would do for {@code ingredient}. */
    public static int held(Ingredient ingredient, IntFunction<ItemStack> slots) {
        int total = 0;
        for (int i = 0; i < SLOTS; i++) {
            ItemStack s = slots.apply(i);
            if (!s.isEmpty() && ingredient.test(s.getItem())) total += s.getCount();
        }
        return total;
    }

    /** The slots of a client inventory in the order this class expects. */
    public static IntFunction<ItemStack> slotsOf(Inventory inventory) {
        return i -> i < Inventory.HOTBAR_SIZE ? inventory.getHotbarSlot(i)
                : inventory.getMainInventorySlot(i - Inventory.HOTBAR_SIZE);
    }
}
