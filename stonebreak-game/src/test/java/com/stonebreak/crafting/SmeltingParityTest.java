package com.stonebreak.crafting;

import com.openmason.engine.cenda.NativeApi;
import com.stonebreak.abi.ContainersAbi;
import com.stonebreak.abi.ContainersAbi.sbg_smelt;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.assets.GameContent;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.frozen.FrozenIngredient;
import com.stonebreak.frozen.FrozenItemDictionary;
import com.stonebreak.frozen.FrozenItemStack;
import com.stonebreak.frozen.FrozenSmeltingManager;
import com.stonebreak.frozen.FrozenSmeltingRecipe;
import com.stonebreak.frozen.FrozenSmeltingRecipeLoader;
import com.stonebreak.items.Item;
import com.stonebreak.items.ItemType;
import org.junit.jupiter.api.Test;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** What smelts, what burns and the dictionaries of the shipped files, in libstonebreak against the Java before it (#480). */
class SmeltingParityTest {

    private static List<Item> everything() {
        List<Item> all = new ArrayList<>(List.of(BlockType.values()));
        all.addAll(List.of(ItemType.values()));
        return all;
    }

    @Test
    void theRecipesAndFuelsOfTheFiles() {
        FrozenSmeltingManager was = new FrozenSmeltingManager();
        FrozenSmeltingRecipeLoader.LoadStats stats = FrozenSmeltingRecipeLoader.loadFromSBOs(was);
        MemorySegment is = ContainersAbi.sbg_smelter_create(GameContent.handle());
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment counts = arena.allocate(8, 4);
            GameLibrary.check(ContainersAbi.sbg_smelter_load(is, counts));
            assertEquals(stats.recipes(), counts.get(ValueLayout.JAVA_INT, 0));
            assertEquals(stats.fuels(), counts.get(ValueLayout.JAVA_INT, 4));

            List<FrozenSmeltingRecipe> recipes = was.getAllRecipes();
            assertEquals(recipes.size(), ContainersAbi.sbg_smelter_count(is));
            assertFalse(recipes.isEmpty());
            for (int i = 0; i < recipes.size(); i++) {
                FrozenSmeltingRecipe old = recipes.get(i);
                MemorySegment r = ContainersAbi.sbg_smelter_recipe(is, i).reinterpret(sbg_smelt.BYTES);
                MemorySegment inputs = sbg_smelt.get_inputs(r).reinterpret(4L * sbg_smelt.get_input_count(r));
                String told = "SmeltingRecipe{id='" + NativeApi.text(sbg_smelt.get_id(r)) + "', input=" + item(inputs.get(ValueLayout.JAVA_INT, 0)).getName() + ", output="
                    + item(sbg_smelt.get_output(r)).getName() + '}';
                assertEquals(old.toString(), told);
                assertEquals(old.getOutput().getCount(), sbg_smelt.get_output_count(r));
                for (Item item : everything()) {
                    boolean found = false;
                    for (int k = 0; k < sbg_smelt.get_input_count(r); k++) found |= inputs.getAtIndex(ValueLayout.JAVA_INT, k) == item.getId();
                    assertEquals(old.matches(new FrozenItemStack(item, 1)), found, item.getName());
                }
            }
            int fuels = 0;
            for (Item item : everything()) {
                FrozenSmeltingRecipe old = was.getRecipe(new FrozenItemStack(item, 1));
                int found = ContainersAbi.sbg_smelter_find(is, item.getId());
                assertEquals(old == null ? com.stonebreak.abi.GameAbi.SBG_NONE : recipes.indexOf(old), found, item.getName());
                assertEquals(was.getBurnTimePerUnit(item), ContainersAbi.sbg_smelter_burn_ticks(is, item.getId()), item.getName());
                if (was.getBurnTimePerUnit(item) > 0) fuels++;
            }
            assertTrue(fuels > 5);
        } finally {
            ContainersAbi.sbg_smelter_destroy(is);
        }
    }

    private static Item item(int id) {
        BlockType block = BlockType.getById(id);
        return block != null ? block : ItemType.getById(id);
    }

    @Test
    void theDictionariesOfTheFiles() {
        Map<String, List<Item>> is = new LinkedHashMap<>();
        try (Arena arena = Arena.ofConfined()) {
            GameLibrary.check(ContainersAbi.sbg_dictionaries(GameContent.handle(), ContainersAbi.sbg_member_fn.pointer(
                (user, name, id) -> is.computeIfAbsent(NativeApi.text(name), k -> new ArrayList<>()).add(item(id)), arena), MemorySegment.NULL));
        }
        FrozenItemDictionary was = FrozenItemDictionary.fromRegistries();
        assertTrue(is.size() > 3);
        is.forEach((name, members) -> assertEquals(was.members(name), members, name));
        // None that only the old one has: every name the recipes use is known to both.
        for (String ref : List.of("#stonebreak:wooden_planks", "#stonebreak:logs", "#stonebreak:sand", "#stonebreak:leaves", "#stonebreak:cobblestone")) {
            assertEquals(FrozenIngredient.parse(ref, was).displayItems(), is.get(ref.substring(1)));
        }
    }
}
