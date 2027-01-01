package com.stonebreak.crafting;

import com.openmason.engine.cenda.NativeApi;
import com.stonebreak.abi.ContainersAbi;
import com.stonebreak.abi.ContainersAbi.sbg_smelt;
import com.stonebreak.abi.GameLibrary;
import com.stonebreak.abi.ItemsAbi.sbg_stack;
import com.stonebreak.abi.Scratch;
import com.stonebreak.assets.GameContent;
import com.stonebreak.items.Item;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.NativeStacks;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.List;

/**
 * What smelts into what, and what burns for how long: libstonebreak's {@code sbg_smelter} ({@code stonebreak/containers.h}), which its furnaces and fires
 * go by, and its recipes as objects. Fill it ({@link SmeltingRecipeLoader}) before others use it.
 */
public class SmeltingManager {

    /** Ticks that one item takes in a furnace: 10 seconds. */
    public static final int TICKS_PER_SMELT = ContainersAbi.SBG_SMELT_TICKS;

    private final MemorySegment smelter;
    private final List<SmeltingRecipe> recipes = new ArrayList<>();

    public SmeltingManager() {
        MemorySegment made = ContainersAbi.sbg_smelter_create(GameContent.handle());
        if (made.address() == 0) throw new IllegalStateException(GameLibrary.error());
        smelter = made.reinterpret(Arena.ofAuto(), ContainersAbi::sbg_smelter_destroy);
    }

    /** {@code sbg_smelter*}; it goes with this object. */
    public MemorySegment handle() {
        return smelter;
    }

    /** Adds the recipes and fuels of the SBOs. */
    SmeltingRecipeLoader.LoadStats load() {
        try (Scratch s = Scratch.open()) {
            MemorySegment counts = s.bytes(8);
            GameLibrary.check(ContainersAbi.sbg_smelter_load(smelter, counts));
            for (int i = recipes.size(); i < ContainersAbi.sbg_smelter_count(smelter); i++) recipes.add(read(s, ContainersAbi.sbg_smelter_recipe(smelter, i)));
            return new SmeltingRecipeLoader.LoadStats(counts.get(ValueLayout.JAVA_INT, 0), counts.get(ValueLayout.JAVA_INT, 4));
        }
    }

    private static SmeltingRecipe read(Scratch s, MemorySegment at) {
        MemorySegment r = at.reinterpret(sbg_smelt.BYTES);
        MemorySegment inputs = sbg_smelt.get_inputs(r).reinterpret(4L * sbg_smelt.get_input_count(r));
        List<Item> items = new ArrayList<>();
        for (int i = 0; i < sbg_smelt.get_input_count(r); i++) items.add(stack(s, inputs.getAtIndex(ValueLayout.JAVA_INT, i), 1).getItem());
        String dictionary = NativeApi.text(sbg_smelt.get_dictionary(r));
        return SmeltingRecipe.ofIngredient(NativeApi.text(sbg_smelt.get_id(r)),
            dictionary == null ? new Ingredient.Single(items.getFirst()) : new Ingredient.Dictionary(dictionary, items),
            stack(s, sbg_smelt.get_output(r), sbg_smelt.get_output_count(r)));
    }

    private static ItemStack stack(Scratch s, int item, int count) {
        MemorySegment stack = s.bytes(sbg_stack.BYTES);
        sbg_stack.set_item(stack, item);
        sbg_stack.set_count(stack, count);
        sbg_stack.set_state(stack, MemorySegment.NULL);
        return NativeStacks.read(stack, 0);
    }

    /** Adds a recipe, unless there is one of its id. */
    public void registerRecipe(SmeltingRecipe recipe) {
        if (recipe == null) return;
        try (Scratch s = Scratch.open()) {
            int[] inputs = recipe.ingredient().displayItems().stream().mapToInt(Item::getId).toArray();
            MemorySegment r = s.bytes(sbg_smelt.BYTES);
            sbg_smelt.set_id(r, s.of(recipe.id()));
            sbg_smelt.set_dictionary(r, recipe.ingredient() instanceof Ingredient.Dictionary d ? s.of(d.id()) : MemorySegment.NULL);
            sbg_smelt.set_inputs(r, s.ints(inputs));
            sbg_smelt.set_input_count(r, inputs.length);
            sbg_smelt.set_output(r, recipe.getOutput().getItem().getId());
            sbg_smelt.set_output_count(r, recipe.getOutput().getCount());
            sbg_smelt.set_reserved(r, 0);
            if (GameLibrary.check(ContainersAbi.sbg_smelter_add(smelter, r)) != 0) recipes.add(recipe);
        }
    }

    /** The first recipe for what is in a stack, or null. */
    public SmeltingRecipe getRecipe(ItemStack input) {
        if (input == null || input.isEmpty()) return null;
        int recipe = ContainersAbi.sbg_smelter_find(smelter, input.getItem().getId());
        return recipe < 0 ? null : recipes.get(recipe);
    }

    /** One of {@code item} burns for so many ticks; less than one is refused. */
    public void registerFuel(Item item, int burnTicks) {
        GameLibrary.check(ContainersAbi.sbg_smelter_burns(smelter, item.getId(), burnTicks));
    }

    /** Ticks that one of {@code item} burns; 0: it is no fuel. */
    public int getBurnTimePerUnit(Item item) {
        return ContainersAbi.sbg_smelter_burn_ticks(smelter, item.getId());
    }

    public List<SmeltingRecipe> getAllRecipes() {
        return new ArrayList<>(recipes);
    }

    public int getRecipeCount() {
        return recipes.size();
    }
}
