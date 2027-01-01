package com.stonebreak.frozen;

import com.stonebreak.items.Item;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit.
 *
 * Registry for smelting recipes plus fuel-burn-time lookup.
 *
 * <p>Responsibilities:
 * <ul>
 *   <li>Register {@link FrozenSmeltingRecipe} instances</li>
 *   <li>Look up the smelting result for a given ingredient</li>
 *   <li>Provide burn-time (in ticks) for each fuel item</li>
 * </ul>
 *
 * <p>A single constant {@link #TICKS_PER_SMELT} defines how many game-ticks
 * one unit of ingredient takes to fully smelt (when fuel is present).
 */
public class FrozenSmeltingManager {

    private static final Logger logger = LoggerFactory.getLogger(FrozenSmeltingManager.class);

    /** Game-ticks required to smelt one unit of ingredient (200 ticks = 10 seconds). */
    public static final int TICKS_PER_SMELT = 200;

    private final List<FrozenSmeltingRecipe> recipes = new ArrayList<>();

    /** Item → burn-time in ticks. */
    private final Map<Item, Integer> fuelTimes = new HashMap<>();

    /**
     * Registers a smelting recipe.
     */
    public void registerRecipe(FrozenSmeltingRecipe recipe) {
        if (recipe != null && !recipes.contains(recipe)) {
            recipes.add(recipe);
            logger.debug("Registered smelting recipe: {}", recipe);
        }
    }

    /**
     * Returns the smelting recipe that matches the given ingredient, or null.
     */
    public FrozenSmeltingRecipe getRecipe(FrozenItemStack input) {
        if (input == null || input.isEmpty()) return null;
        for (FrozenSmeltingRecipe r : recipes) {
            if (r.matches(input)) return r;
        }
        return null;
    }

    /**
     * Registers a fuel item and its burn-time (in game-ticks).
     */
    public void registerFuel(Item item, int burnTicks) {
        if (burnTicks < 1) {
            logger.warn("Ignoring zero/negative burn time for {}", item.getName());
            return;
        }
        fuelTimes.put(item, burnTicks);
    }

    /**
     * Registers a burn time only when {@code item} has none yet, so an item's own fuel declaration
     * wins over a fuel-table entry (which may cover a whole dictionary).
     *
     * @return true when registered
     */
    public boolean registerFuelIfAbsent(Item item, int burnTicks) {
        if (fuelTimes.containsKey(item)) {
            return false;
        }
        registerFuel(item, burnTicks);
        return fuelTimes.containsKey(item);
    }

    /**
     * Returns burn-time in ticks for the given item, or 0 if not a fuel.
     */
    public int getBurnTime(FrozenItemStack fuel) {
        if (fuel == null || fuel.isEmpty()) return 0;
        Integer ticks = fuelTimes.get(fuel.getItem());
        return ticks == null ? 0 : ticks * fuel.getCount();
    }

    /**
     * Returns the burn-time for a single unit of the given item.
     */
    public int getBurnTimePerUnit(Item item) {
        return fuelTimes.getOrDefault(item, 0);
    }

    public List<FrozenSmeltingRecipe> getAllRecipes() {
        return new ArrayList<>(recipes);
    }

    public int getRecipeCount() {
        return recipes.size();
    }
}
