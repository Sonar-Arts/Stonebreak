package com.stonebreak.crafting;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.items.Inventory;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Which stacks a craft uses up. Slots: 0-8 hotbar, 9-35 main. */
class IngredientPlanTest {

    private static final BlockType OAK = BlockType.WOOD_PLANKS, PINE = BlockType.PINE_WOOD_PLANKS;
    private static final Ingredient ANY_PLANKS = Ingredient.parse("#stonebreak:wooden_planks",
            ItemDictionary.fromRegistries());

    private final Inventory inventory = new Inventory();

    private static Recipe recipe(Recipe.Part... parts) {
        return new Recipe("r", List.of(parts), new ItemStack(ItemType.STICK, 1));
    }

    private static Recipe.Part oak(int count) {
        return new Recipe.Part(new Ingredient.Single(OAK), count);
    }

    private static Recipe.Part any(int count) {
        return new Recipe.Part(ANY_PLANKS, count);
    }

    private void put(int slot, BlockType block, int count) {
        if (slot < Inventory.HOTBAR_SIZE) inventory.setHotbarSlot(slot, new ItemStack(block, count));
        else inventory.setMainInventorySlot(slot - Inventory.HOTBAR_SIZE, new ItemStack(block, count));
    }

    private int[] plan(Recipe recipe, int times) {
        return IngredientPlan.of(recipe, IngredientPlan.slotsOf(inventory), times);
    }

    private static int[] taken(Map<Integer, Integer> bySlot) {
        int[] take = new int[Inventory.TOTAL_SLOTS];
        bySlot.forEach((slot, n) -> take[slot] = n);
        return take;
    }

    @Test
    void theBackpackIsUsedUpBeforeTheHotbar() {
        put(0, OAK, 10);
        put(20, OAK, 2);
        assertArrayEquals(taken(Map.of(20, 2, 0, 1)), plan(recipe(oak(3)), 1));
    }

    @Test
    void anyPlanksMixesWoods() {
        put(9, OAK, 1);
        put(10, PINE, 2);
        assertArrayEquals(taken(Map.of(9, 1, 10, 2)), plan(recipe(any(3)), 1));
    }

    /** "Any planks" is listed first and would reach the oak first, but the exact part must get it. */
    @Test
    void anExactPartIsServedBeforeADictionaryOne() {
        put(9, OAK, 2);
        put(10, PINE, 2);
        assertArrayEquals(taken(Map.of(9, 2, 10, 2)), plan(recipe(any(2), oak(2)), 1));
    }

    @Test
    void oneItemNeverCountsForTwoParts() {
        put(9, OAK, 3);
        assertNull(plan(recipe(any(2), oak(2)), 1));
    }

    @Test
    void craftableCountsWholeCraftsUpToTheLimit() {
        put(9, OAK, 7);
        put(3, PINE, 4);
        Recipe r = recipe(any(2));
        assertEquals(5, IngredientPlan.craftable(r, IngredientPlan.slotsOf(inventory), 64));
        assertEquals(3, IngredientPlan.craftable(r, IngredientPlan.slotsOf(inventory), 3));
        assertEquals(0, IngredientPlan.craftable(recipe(oak(8)), IngredientPlan.slotsOf(inventory), 64));
        assertEquals(11, IngredientPlan.held(ANY_PLANKS, IngredientPlan.slotsOf(inventory)));
    }
}
