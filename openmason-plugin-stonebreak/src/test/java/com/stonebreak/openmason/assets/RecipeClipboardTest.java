package com.stonebreak.openmason.assets;

import com.stonebreak.gameplay.SboGameplay;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecipeClipboardTest {

    @BeforeEach
    @AfterEach
    void resetClipboard() {
        RecipeClipboard.clear();
    }

    @Test
    void ingredientCopyAndClear() {
        assertFalse(RecipeClipboard.hasIngredient());
        RecipeClipboard.copyIngredient("stonebreak:stick");
        assertTrue(RecipeClipboard.hasIngredient());
        assertEquals("stonebreak:stick", RecipeClipboard.ingredient());

        RecipeClipboard.copyIngredient("");
        assertFalse(RecipeClipboard.hasIngredient());
        assertNull(RecipeClipboard.ingredient());
    }

    @Test
    void recipeRoundTripAndFloorsTheOutput() {
        List<SboGameplay.RecipeIngredient> ingredients = List.of(
                new SboGameplay.RecipeIngredient("a", 3), new SboGameplay.RecipeIngredient("#b", 1));
        RecipeClipboard.copyRecipe(new RecipeClipboard.RecipeClip(ingredients, -3, true));

        assertTrue(RecipeClipboard.hasRecipe());
        assertEquals(new RecipeClipboard.RecipeClip(ingredients, 1, true), RecipeClipboard.recipe());
        RecipeClipboard.clear();
        assertFalse(RecipeClipboard.hasRecipe());
    }
}
