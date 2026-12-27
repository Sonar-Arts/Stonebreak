package com.stonebreak.crafting;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Every known crafting recipe, by id. */
public class CraftingManager {

    /** In registration order, which is the order the crafting screen lists them in. */
    private final Map<String, Recipe> recipesById = new LinkedHashMap<>();

    /**
     * Registers a recipe. Null recipes and recipes whose id is already registered are ignored,
     * which keeps repeated loads idempotent.
     */
    public void registerRecipe(Recipe recipe) {
        if (recipe != null) {
            recipesById.putIfAbsent(recipe.getId(), recipe);
        }
    }

    /** The recipe with this id, or null. */
    public Recipe getRecipe(String id) {
        return recipesById.get(id);
    }

    /** A copy of all recipes, in registration order. */
    public List<Recipe> getAllRecipes() {
        return List.copyOf(recipesById.values());
    }

    /** Forgets every recipe (before reloading, and in tests). */
    public void clearRecipes() {
        recipesById.clear();
    }

    public int getRecipeCount() {
        return recipesById.size();
    }
}
