package com.stonebreak.ui.inventoryScreen.crafting;

import com.stonebreak.crafting.Recipe;

/**
 * The line that says how the last craft went.
 *
 * @param good false when nothing was made
 */
public record CraftReport(String text, boolean good) {

    /** {@code made} crafts worked and {@code failed} ones lost their materials; both 0 = refused. */
    public static CraftReport of(Recipe recipe, int made, int failed) {
        if (made == 0) {
            return new CraftReport(failed == 0 ? "Nothing was made" : "Failed, materials lost", false);
        }
        String items = "Made " + made * recipe.getOutput().getCount();
        return new CraftReport(failed == 0 ? items
            : items + ", failed " + (failed == 1 ? "once" : failed + " times"), true);
    }
}
