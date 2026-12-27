package com.stonebreak.crafting;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.items.Item;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The recipes the game ships, read from the real SBOs. */
public class ShippedRecipesTest {

    private static CraftingManager manager;

    @BeforeAll
    static void load() {
        BlockType.values(); // both registries first, as the game does
        ItemType.values();
        manager = new CraftingManager();
        RecipeLoader.loadFromSBOs(manager);
    }

    /** The recipe that makes this item, which must be the only one. */
    public static Recipe making(CraftingManager manager, Item item) {
        assertNotNull(item, "no such item");
        List<Recipe> found = manager.getAllRecipes().stream().filter(r -> r.getOutput().getItem() == item).toList();
        assertEquals(1, found.size(), "recipes making " + item.getName() + ": " + found);
        return found.get(0);
    }

    /** Whether {@code recipe} can be made from exactly these stacks. */
    public static boolean madeFrom(Recipe recipe, ItemStack... stacks) {
        return IngredientPlan.of(recipe, i -> i < stacks.length ? stacks[i] : new ItemStack(BlockType.AIR, 0), 1) != null;
    }

    private static ItemStack s(Item item, int count) {
        assertNotNull(item);
        return new ItemStack(item, count);
    }

    private static Item item(String id) {
        Item block = BlockType.getByObjectId("stonebreak:" + id);
        return block != null ? block : ItemType.getByObjectId("stonebreak:" + id);
    }

    @Test
    void everyRecipeIsLoadedOnceAndLoadingTwiceChangesNothing() {
        int n = manager.getRecipeCount();
        assertTrue(n >= 74, "recipes loaded: " + n);
        RecipeLoader.loadFromSBOs(manager);
        assertEquals(n, manager.getRecipeCount());
        for (Recipe r : manager.getAllRecipes()) {
            assertFalse(r.getOutput().isEmpty(), r.getId());
            assertEquals(r, manager.getRecipe(r.getId()));
        }
    }

    /** An ingredient without a known SBO material would quietly count as wood. */
    @Test
    void everyIngredientHasAKnownToughness() {
        Set<String> unknown = new TreeSet<>();
        for (Recipe r : manager.getAllRecipes()) {
            for (Recipe.Part part : r.getParts()) {
                for (Item i : part.ingredient().displayItems()) {
                    if (CraftToughness.ofMaterial(CraftToughness.materialOf(i)) == null) unknown.add(i.getName());
                }
            }
        }
        assertEquals(Set.of(), unknown);
    }

    /** Anyone can get as far as a workbench. */
    @Test
    void onlyTheWorkbenchPlanksAndSticksNeverFail() {
        Set<Item> expected = new java.util.HashSet<>(ItemDictionary.fromRegistries().members("stonebreak:wooden_planks"));
        expected.add(BlockType.WORKBENCH);
        expected.add(ItemType.STICK);
        assertEquals(expected, manager.getAllRecipes().stream().filter(Recipe::alwaysSucceeds)
                .map(r -> r.getOutput().getItem()).collect(Collectors.toSet()));
    }

    @Test
    void metalToolsNeedAWorkbench() {
        for (String id : List.of("shears", "dinghy", "tinkering_tools")) {
            assertTrue(making(manager, item(id)).getToughness().needsWorkbench(), id);
        }
        assertEquals(CraftToughness.STONE, making(manager, item("stone_pickaxe")).getToughness());
        assertEquals(CraftToughness.WOOD, making(manager, item("wooden_pickaxe")).getToughness());
    }

    @Test
    void tinkeringTools() {
        Recipe r = making(manager, ItemType.TINKERING_TOOLS);
        assertTrue(madeFrom(r, s(item("iron_chunk"), 2), s(ItemType.STICK, 2), s(item("leather"), 1)));
        assertFalse(madeFrom(r, s(item("iron_chunk"), 1), s(ItemType.STICK, 2), s(item("leather"), 1)));
        assertEquals(1, r.getOutput().getMaxStackSize());
    }

    @Test
    void everyLogMakesFourOfItsOwnPlanks() {
        for (Map.Entry<Item, Item> e : Map.of(item("cypress_log"), item("cypress_planks"),
                (Item) BlockType.DRY_OAK_LOG, (Item) BlockType.DRY_OAK_PLANKS,
                (Item) BlockType.WOOD, (Item) BlockType.WOOD_PLANKS).entrySet()) {
            Recipe r = making(manager, e.getValue());
            assertTrue(madeFrom(r, s(e.getKey(), 1)), e.getKey().getName());
            assertEquals(4, r.getOutput().getCount());
        }
    }

    /**
     * A recipe that takes oak planks takes every other plank too (through {@code #stonebreak:wooden_planks}), so a
     * new wood only has to declare the dictionary. What is named after its wood is exempt.
     */
    @Test
    void genericWoodRecipesTakeEveryPlank() {
        Set<Item> oakOnly = Set.of(item("oak_stairs"), item("oak_slab"), item("oak_wall"), item("oak_corner_wall"));
        List<Item> planks = ItemDictionary.fromRegistries().members("stonebreak:wooden_planks");
        int checked = 0;
        for (Recipe r : manager.getAllRecipes()) {
            for (Recipe.Part part : r.getParts()) {
                if (!part.ingredient().test(BlockType.WOOD_PLANKS) || oakOnly.contains(r.getOutput().getItem())) continue;
                checked++;
                for (Item p : planks) {
                    assertTrue(part.ingredient().test(p), r.getOutput().getName() + " <- " + p.getName());
                }
            }
        }
        assertTrue(checked > 5, "wood recipes: " + checked);
        assertFalse(madeFrom(making(manager, item("pine_stairs")), s(BlockType.WOOD_PLANKS, 64)));
    }

    @Test
    void woodsMayBeMixed() {
        Recipe dinghy = making(manager, ItemType.DINGHY);
        ItemStack[] parts = {s(BlockType.WOOD_PLANKS, 3), s(BlockType.PINE_WOOD_PLANKS, 2),
                s(ItemType.WOODEN_SHOVEL, 1), s(ItemType.WOODEN_SHOVEL, 1), s(item("iron_chunk"), 1)};
        assertTrue(madeFrom(dinghy, parts));
        parts[4] = s(BlockType.DIRT, 1);
        assertFalse(madeFrom(dinghy, parts), "the iron chunk is required");
    }

    @Test
    void onlyCobblestoneMakesAStonePickaxe() {
        Recipe r = making(manager, item("stone_pickaxe"));
        assertTrue(madeFrom(r, s(BlockType.COBBLESTONE, 3), s(ItemType.STICK, 2)));
        assertFalse(madeFrom(r, s(BlockType.COBBLED_SANDSTONE, 3), s(ItemType.STICK, 2)));
        assertFalse(madeFrom(r, s(BlockType.COBBLED_RED_SANDSTONE, 3), s(ItemType.STICK, 2)));
    }
}
