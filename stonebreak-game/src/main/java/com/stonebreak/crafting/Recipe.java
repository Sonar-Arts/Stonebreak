package com.stonebreak.crafting;

import com.stonebreak.items.ItemStack;

import java.util.List;
import java.util.Objects;

/**
 * A crafting recipe: the parts it uses up and what they make. Where the parts lie does not matter;
 * having them is enough.
 */
public final class Recipe {

    /** {@code count} units of one ingredient (for a dictionary, any mix of its members). */
    public record Part(Ingredient ingredient, int count) {
        public Part {
            Objects.requireNonNull(ingredient, "ingredient");
            if (count < 1) {
                throw new IllegalArgumentException("part count must be >= 1, got " + count);
            }
        }
    }

    private final String id;
    private final List<Part> parts;
    private final ItemStack output;
    private final boolean alwaysSucceeds;
    private final CraftToughness toughness;

    /** A recipe that may fail when made by hand. */
    public Recipe(String id, List<Part> parts, ItemStack output) {
        this(id, parts, output, false);
    }

    /**
     * @param id             unique; also how a client names the recipe to the server
     * @param parts          what one craft consumes; never empty
     * @param output         what one craft makes
     * @param alwaysSucceeds true when nobody ever fails it, workbench or not
     */
    public Recipe(String id, List<Part> parts, ItemStack output, boolean alwaysSucceeds) {
        this.id = Objects.requireNonNull(id, "Recipe ID cannot be null");
        this.parts = List.copyOf(parts);
        this.output = Objects.requireNonNull(output, "Output ItemStack cannot be null");
        this.alwaysSucceeds = alwaysSucceeds;
        if (this.parts.isEmpty()) {
            throw new IllegalArgumentException("recipe " + id + " has no parts");
        }
        this.toughness = CraftToughness.of(this.parts);
    }

    public String getId() {
        return id;
    }

    public List<Part> getParts() {
        return parts;
    }

    public ItemStack getOutput() {
        return output;
    }

    public boolean alwaysSucceeds() {
        return alwaysSucceeds;
    }

    /** How hard the toughest part is to work by hand. */
    public CraftToughness getToughness() {
        return toughness;
    }

    @Override
    public boolean equals(Object o) {
        return this == o || o instanceof Recipe other && id.equals(other.id);
    }

    @Override
    public int hashCode() {
        return id.hashCode();
    }

    @Override
    public String toString() {
        return "Recipe{id='" + id + "', parts=" + parts + ", output=" + output + '}';
    }
}
