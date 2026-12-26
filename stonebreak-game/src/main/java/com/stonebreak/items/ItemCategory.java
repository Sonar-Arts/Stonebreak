package com.stonebreak.items;

/**
 * Categories for organizing items in the game.
 * Used for UI filtering, inventory organization, and logical grouping.
 */
public enum ItemCategory {
    /**
     * Blocks that can be placed in the world.
     * Examples: Stone, Wood, Dirt, Grass
     */
    BLOCKS,
    
    /**
     * Tools and equipment used by the player.
     * Examples: Pickaxes, Swords, Axes
     */
    TOOLS,
    
    /**
     * Raw materials and crafting components.
     * Examples: Sticks, Ingots, Coal
     */
    MATERIALS,
    
    /**
     * Consumable items that provide benefits.
     * Examples: Food, Potions, Medicine
     */
    FOOD,
    
    /**
     * Items used for decoration and aesthetics.
     * Examples: Flowers, Paintings, Furniture
     */
    DECORATIVE
}
