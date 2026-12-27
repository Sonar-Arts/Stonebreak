package com.stonebreak.gameplay;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Recipes in an SBO: the {@code assembly} form, and the grid patterns older files still carry. */
@Tag("regression")
class SboGameplayRecipeCodecTest {

    private static SboGameplay.RecipeData read(String json) throws Exception {
        return SboGameplayCodec.readRecipes(new ObjectMapper().readTree(json.replace('\'', '"')));
    }

    private static SboGameplay.RecipeIngredient part(String item, int count) {
        return new SboGameplay.RecipeIngredient(item, count);
    }

    @Test
    void assemblyRecipes() throws Exception {
        assertEquals(new SboGameplay.RecipeData(List.of(
                        new SboGameplay.AssemblyRecipe(List.of(part("a", 3), part("#b", 1)), 2, true),
                        new SboGameplay.AssemblyRecipe(List.of(part("c", 1)), 1, false))),
                read("""
                        {'recipes': {'assembly': [
                          {'ingredients': [{'item': 'a', 'count': 3}, {'item': '#b'}], 'outputCount': 2, 'alwaysSucceeds': true},
                          {'ingredients': [{'item': 'c', 'count': 1}]}]}}"""));
    }

    @Test
    void anOldGridPatternBecomesItsIngredientCounts() throws Exception {
        assertEquals(new SboGameplay.RecipeData(List.of(
                        new SboGameplay.AssemblyRecipe(List.of(part("head", 3), part("stick", 2)), 1, false))),
                read("""
                        {'recipes': {'shaped': [{'width': 3, 'height': 3, 'outputCount': 1,
                          'pattern': ['head', 'head', 'head', '', 'stick', '', '', 'stick', null]}]}}"""));
    }

    @Test
    void mirroredPatternsAreOneRecipe() throws Exception {
        SboGameplay.RecipeData data = read("""
                {'recipes': {'shaped': [
                  {'width': 2, 'height': 1, 'outputCount': 4, 'pattern': ['a', 'b']},
                  {'width': 2, 'height': 1, 'outputCount': 4, 'pattern': ['b', 'a']}]}}""");
        assertEquals(1, data.assembly().size());
    }

    @Test
    void brokenRecipesAreSkipped() throws Exception {
        assertNull(read("{'recipes': {'assembly': [{'ingredients': []}, {'ingredients': [{'item': ''}]}]}}"));
        assertNull(read("{'recipes': {'shaped': [{'width': 1, 'height': 1, 'pattern': ['']}]}}"));
    }
}
