package com.stonebreak.openmason.assets;

import com.stonebreak.gameplay.SboGameplay;

import java.util.List;

/**
 * App-lifetime clipboard for the SBO recipe editors. Holds two independent
 * slots:
 *
 * <ul>
 *   <li><b>ingredient</b> — one objectId, copied from an ingredient tile (Ctrl+C /
 *       context menu) and pasted onto tiles (Ctrl+V).</li>
 *   <li><b>recipe</b> — a whole recipe. Because the clipboard is static, a recipe
 *       copied in one SBO can be pasted into another SBO's editor.</li>
 * </ul>
 *
 * <p>Session-scoped; not the OS clipboard.</p>
 */
public final class RecipeClipboard {

    /** A copied recipe; its ingredient list may still be empty. */
    public record RecipeClip(List<SboGameplay.RecipeIngredient> ingredients, int outputCount,
                             boolean alwaysSucceeds) {
        public RecipeClip {
            ingredients = List.copyOf(ingredients);
            outputCount = Math.max(1, outputCount);
        }
    }

    private static String ingredient;
    private static RecipeClip recipe;

    private RecipeClipboard() {}

    public static void copyIngredient(String objectId) {
        ingredient = (objectId == null || objectId.isEmpty()) ? null : objectId;
    }

    /** The copied ingredient objectId, or null when empty. */
    public static String ingredient() {
        return ingredient;
    }

    public static boolean hasIngredient() {
        return ingredient != null;
    }

    public static void copyRecipe(RecipeClip clip) {
        recipe = clip;
    }

    /** The copied recipe, or null when empty. */
    public static RecipeClip recipe() {
        return recipe;
    }

    public static boolean hasRecipe() {
        return recipe != null;
    }

    /** Test hook — reset both slots. */
    public static void clear() {
        ingredient = null;
        recipe = null;
    }
}
