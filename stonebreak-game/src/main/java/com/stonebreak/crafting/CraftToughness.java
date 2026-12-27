package com.stonebreak.crafting;

import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.registry.BlockRegistry;
import com.stonebreak.gameplay.SboGameplay;
import com.stonebreak.items.Item;
import com.stonebreak.items.ItemType;
import com.stonebreak.items.registry.ItemRegistry;

import java.util.List;

/**
 * How hard a material is to work without a workbench, easiest first. It comes from the ingredient's
 * SBO {@code gameProperties.material}, the same field mining uses.
 */
public enum CraftToughness {
    /** Leaves, wool, leather, feathers, snow. */
    SOFT("Soft", 3),
    WOOD("Wood", 5),
    /** Clay, sand, gravel, coal. */
    EARTH("Earth", 7),
    STONE("Stone", 13),
    /** Metal, ore, crystal: only a workbench will do. */
    METAL("Metal", 0);

    /** For an ingredient whose SBO names no material. */
    private static final CraftToughness DEFAULT = WOOD;

    private final String displayName;
    private final int difficulty;

    CraftToughness(String displayName, int difficulty) {
        this.displayName = displayName;
        this.difficulty = difficulty;
    }

    public String displayName() {
        return displayName;
    }

    /** What 1d20 plus the crafter's bonuses must reach. Meaningless when {@link #needsWorkbench()}. */
    public int difficulty() {
        return difficulty;
    }

    public boolean needsWorkbench() {
        return this == METAL;
    }

    /** The toughest of a recipe's parts. */
    static CraftToughness of(List<Recipe.Part> parts) {
        CraftToughness toughest = SOFT;
        for (Recipe.Part part : parts) {
            for (Item item : part.ingredient().displayItems()) {
                CraftToughness t = of(item);
                if (t.compareTo(toughest) > 0) toughest = t;
            }
        }
        return toughest;
    }

    /** The toughness of one ingredient item. */
    public static CraftToughness of(Item item) {
        CraftToughness t = ofMaterial(materialOf(item));
        return t == null ? DEFAULT : t;
    }

    /** The toughness of an SBO material name, or null for none or an unknown one. */
    public static CraftToughness ofMaterial(String material) {
        if (material == null) return null;
        return switch (material) {
            case "leaves", "plant", "wool", "leather", "feather", "snow", "sponge", "torch" -> SOFT;
            case "wood" -> WOOD;
            case "clay", "sand", "gravel", "dirt", "coal", "ice" -> EARTH;
            case "stone", "brick", "glass" -> STONE;
            case "metal", "ore", "crystal", "bedrock" -> METAL;
            default -> null;
        };
    }

    /** The SBO material of an item, or null. */
    static String materialOf(Item item) {
        SboGameplay.GameProperties gp = switch (item) {
            case BlockType block -> BlockRegistry.getInstance().getById(block.getId())
                    .map(BlockRegistry.BlockEntry::properties).orElse(null);
            case ItemType type -> ItemRegistry.getInstance().get(ItemType.objectIdFor(type))
                    .map(ItemRegistry.ItemEntry::properties).orElse(null);
            default -> null;
        };
        return gp == null ? null : gp.material();
    }
}
