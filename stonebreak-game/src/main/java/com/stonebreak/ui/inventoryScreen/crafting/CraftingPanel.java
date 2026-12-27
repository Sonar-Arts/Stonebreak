package com.stonebreak.ui.inventoryScreen.crafting;

import com.stonebreak.crafting.CraftingManager;
import com.stonebreak.crafting.CraftingRules;
import com.stonebreak.crafting.IngredientPlan;
import com.stonebreak.crafting.Recipe;
import com.stonebreak.network.packet.player.CraftResultS2C;

import java.util.Comparator;
import java.util.List;

/**
 * The crafting box above the backpack: every recipe with its odds for this player, here and now, and how the
 * last craft went. It only shows odds and asks; the server decides every craft, and its inventory sync and
 * {@link CraftResultS2C} are what change the screen. The inventory document draws it
 * ({@code stonebreak:crafting}) and keeps which recipe is picked.
 */
public final class CraftingPanel {

    /**
     * A craft the server answered.
     *
     * @param number counts the answers, so the document plays each one once
     */
    public record Result(int number, Recipe recipe, CraftResultS2C answer) {
    }

    private final CraftingManager crafting;
    private final CraftingAccess access;
    private Result last;

    public CraftingPanel(CraftingManager crafting, CraftingAccess access) {
        this.crafting = crafting;
        this.access = access;
    }

    /** Every recipe, in item order. */
    public List<Recipe> recipes() {
        return crafting.getAllRecipes().stream()
            .sorted(Comparator.comparingInt((Recipe r) -> r.getOutput().getBlockTypeId()).thenComparing(Recipe::getId))
            .toList();
    }

    public CraftingAccess access() {
        return access;
    }

    /** How many times the player could make {@code recipe} now: 0 without the parts or where it cannot be made. */
    public int craftable(Recipe recipe, CraftingRules.Odds odds) {
        return odds.possible() ? IngredientPlan.craftable(recipe, access.slots(), CraftingRules.MAX_BATCH) : 0;
    }

    /**
     * Asks the server for {@code times} crafts (0: as many as the parts allow).
     *
     * @return why not, or null when it was asked
     */
    public String craft(String recipeId, int times) {
        Recipe recipe = crafting.getRecipe(recipeId);
        if (recipe == null) {
            return "no recipe '" + recipeId + "'";
        }
        int most = craftable(recipe, CraftingRules.odds(recipe, access.crafter()));
        if (most == 0) {
            return "it cannot be made now";
        }
        access.request(recipeId, times <= 0 ? most : Math.min(times, most));
        return null;
    }

    /** The server's answer to {@link #craft}. */
    public void onCraftResult(CraftResultS2C answer) {
        Recipe recipe = crafting.getRecipe(answer.recipeId());
        if (recipe != null) {
            last = new Result(last == null ? 1 : last.number() + 1, recipe, answer);
        }
    }

    /** The last answered craft, or null. */
    public Result last() {
        return last;
    }
}
