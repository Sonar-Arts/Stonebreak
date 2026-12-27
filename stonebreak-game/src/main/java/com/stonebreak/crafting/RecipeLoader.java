package com.stonebreak.crafting;

import com.stonebreak.gameplay.SboGameplay;
import com.stonebreak.format.sbo.SBOParseResult;
import com.stonebreak.blocks.registry.BlockRegistry;
import com.stonebreak.items.Item;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.registry.ItemRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/**
 * Loads crafting recipes from SBO files at startup.
 *
 * <p>Recipes are declared on the SBO whose item is the recipe's <em>output</em>.
 * Every block and item registered through {@link BlockRegistry} / {@link ItemRegistry}
 * is inspected; any {@link SboGameplay.RecipeData} block found is converted into
 * one or more {@link Recipe} entries and registered with the supplied
 * {@link CraftingManager}.
 *
 * <p>Replaces the old hardcoded {@code RecipeRegistry}. Keeping this class small
 * and single-purpose mirrors the rest of the SBO-loading pipeline.
 */
public final class RecipeLoader {

    private static final Logger logger = LoggerFactory.getLogger(RecipeLoader.class);

    private RecipeLoader() {}

    /**
     * Iterate the block and item registries, harvest recipes, and register them.
     *
     * <p>Both registries are expected to be populated before this is called
     * (they are: {@code BlockType} and {@code ItemType} static initializers
     * trigger their own {@code scanAndLoad}).
     *
     * @return number of recipes registered
     */
    public static int loadFromSBOs(CraftingManager craftingManager) {
        if (craftingManager == null) {
            throw new IllegalArgumentException("craftingManager cannot be null");
        }

        int registered = 0;
        ItemDictionary dictionary = ItemDictionary.fromRegistries();

        for (BlockRegistry.BlockEntry entry : BlockRegistry.getInstance().all()) {
            registered += harvest(entry.objectId(), entry.sboData(), dictionary, craftingManager);
        }
        // A snapshot: resolving an output may first initialise ItemType, which rescans the registry.
        for (ItemRegistry.ItemEntry entry : java.util.List.copyOf(ItemRegistry.getInstance().all())) {
            registered += harvest(entry.objectId(), entry.sboData(), dictionary, craftingManager);
        }

        logger.info("RecipeLoader: registered {} recipe(s) from SBO files", registered);
        return registered;
    }

    private static int harvest(String outputObjectId,
                                SBOParseResult sbo,
                                ItemDictionary dictionary,
                                CraftingManager craftingManager) {
        if (sbo == null || !SboGameplay.of(sbo.manifest()).hasRecipes()) {
            return 0;
        }

        Item outputItem = ItemResolver.resolve(outputObjectId);
        if (outputItem == null) {
            logger.warn("Cannot register recipes for unknown output objectId: {}", outputObjectId);
            return 0;
        }

        int count = 0;
        List<SboGameplay.AssemblyRecipe> declared = SboGameplay.of(sbo.manifest()).recipes().assembly();
        for (int i = 0; i < declared.size(); i++) {
            Recipe recipe = buildRecipe(outputObjectId, outputItem, declared.get(i), i, dictionary);
            if (recipe == null) {
                continue;
            }
            craftingManager.registerRecipe(recipe);
            count++;
        }
        return count;
    }

    private static Recipe buildRecipe(String outputObjectId, Item outputItem,
                                      SboGameplay.AssemblyRecipe declared, int recipeIndex,
                                      ItemDictionary dictionary) {
        List<Recipe.Part> parts = new ArrayList<>(declared.ingredients().size());
        for (SboGameplay.RecipeIngredient line : declared.ingredients()) {
            Ingredient ingredient = Ingredient.parse(line.item(), dictionary);
            if (ingredient == null) {
                logger.warn("Recipe for {} #{} references unknown {} '{}' — skipping recipe",
                        outputObjectId, recipeIndex,
                        Ingredient.isDictionaryRef(line.item()) ? "(or empty) dictionary" : "ingredient",
                        line.item());
                return null;
            }
            parts.add(new Recipe.Part(ingredient, line.count()));
        }
        String recipeId = outputObjectId.replace(':', '_') + "_recipe_" + recipeIndex;
        return new Recipe(recipeId, parts, new ItemStack(outputItem, declared.outputCount()),
                declared.alwaysSucceeds());
    }
}
