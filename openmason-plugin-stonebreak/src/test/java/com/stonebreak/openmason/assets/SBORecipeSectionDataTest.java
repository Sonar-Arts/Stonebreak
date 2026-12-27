package com.stonebreak.openmason.assets;

import com.stonebreak.gameplay.SboGameplay;
import com.stonebreak.format.sbo.SBOFormat;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Data-contract tests for {@link SBORecipeSection}: the load/save conversions
 * between {@link SboGameplay.RecipeData} and the section's working copy
 * must be lossless without any rendering. (The section's constructor and data
 * methods are headless by design — no ImGui/GL calls.)
 */
@Tag("regression")
class SBORecipeSectionDataTest {

    @Test
    void emptySectionReturnsNullSoManifestFieldStaysAbsent() {
        SBORecipeSection section = new SBORecipeSection(() -> {});
        assertNull(section.toRecipeData());

        section.setFromRecipeData(null);
        assertNull(section.toRecipeData());
    }

    @Test
    void recipesRoundTripInOrder() {
        SboGameplay.AssemblyRecipe first = recipe(2, true, "a", 3, "#b", 1);
        SboGameplay.AssemblyRecipe second = recipe(1, false, "c", 12);
        SboGameplay.RecipeData data = new SboGameplay.RecipeData(List.of(first, second));
        SBORecipeSection section = new SBORecipeSection(() -> {});
        section.setFromRecipeData(data);

        assertEquals(data, section.toRecipeData());
    }

    @Test
    void clearHookEmptiesTheSection() {
        SBORecipeSection section = new SBORecipeSection(() -> {});
        section.setFromRecipeData(new SboGameplay.RecipeData(List.of(
                recipe(1, false, "x", 1))));
        section.clear(null);
        assertNull(section.toRecipeData());
    }

    /** {@code parts}: item, count, item, count, ... */
    private static SboGameplay.AssemblyRecipe recipe(int output, boolean alwaysSucceeds, Object... parts) {
        List<SboGameplay.RecipeIngredient> ingredients = new java.util.ArrayList<>();
        for (int i = 0; i < parts.length; i += 2) {
            ingredients.add(new SboGameplay.RecipeIngredient((String) parts[i], (Integer) parts[i + 1]));
        }
        return new SboGameplay.AssemblyRecipe(ingredients, output, alwaysSucceeds);
    }
}
