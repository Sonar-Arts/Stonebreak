package com.stonebreak.frozen;


import java.util.Objects;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit.
 *
 * Represents one single-slot smelting recipe (input → output).
 *
 * <p>Smelting differs from crafting: it takes a single ingredient, requires fuel
 * (burn time), and runs over time in the furnace. This record only describes the
 * ingredient-to-output mapping; fuel consumption and progress are managed by
 * {@link FrozenSmeltingManager}.
 */
public class FrozenSmeltingRecipe {

    private final String id;
    private final FrozenIngredient ingredient;
    private final FrozenItemStack input;
    private final FrozenItemStack output;

    /**
     * @param id     unique recipe id (e.g. "stonebreak:cobblestone_to_stone")
     * @param input  the ingredient (count should be 1)
     * @param output the smelted result
     */
    public FrozenSmeltingRecipe(String id, FrozenItemStack input, FrozenItemStack output) {
        this(id, new FrozenIngredient.Single(Objects.requireNonNull(input, "Input cannot be null").getItem()),
                input, output);
    }

    /** A recipe whose input may be any member of a dictionary (or one specific item). */
    public static FrozenSmeltingRecipe ofIngredient(String id, FrozenIngredient ingredient, FrozenItemStack output) {
        Objects.requireNonNull(ingredient, "Input cannot be null");
        return new FrozenSmeltingRecipe(id, ingredient, new FrozenItemStack(ingredient.representative(), 1), output);
    }

    private FrozenSmeltingRecipe(String id, FrozenIngredient ingredient, FrozenItemStack input, FrozenItemStack output) {
        Objects.requireNonNull(id, "Recipe ID cannot be null");
        Objects.requireNonNull(output, "Output cannot be null");
        this.id = id;
        this.ingredient = ingredient;
        this.input = input;
        this.output = output;
    }

    /** A representative input stack (a dictionary input shows its first member). */
    public FrozenItemStack getInput() {
        return input;
    }

    public FrozenItemStack getOutput() {
        return output;
    }

    /**
     * Checks whether the supplied FrozenItemStack matches this recipe's input.
     * Uses singleton identity on the Item (reference equality), which is the
     * canonical "same kind" test in this codebase.
     */
    public boolean matches(FrozenItemStack candidate) {
        if (candidate == null || candidate.isEmpty()) return false;
        return ingredient.test(candidate.getItem());
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        FrozenSmeltingRecipe that = (FrozenSmeltingRecipe) o;
        return id.equals(that.id);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id);
    }

    @Override
    public String toString() {
        return "SmeltingRecipe{id='" + id + "', input=" + input.getItem().getName()
               + ", output=" + output.getItem().getName() + '}';
    }
}
