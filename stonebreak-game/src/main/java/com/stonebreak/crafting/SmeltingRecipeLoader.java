package com.stonebreak.crafting;

/**
 * The smelting recipes and fuels of the SBOs. A recipe is declared by the object it makes, a fuel by the object that burns, and a {@code fuelTable} (the
 * furnace has one) gives burn times to other objects and whole dictionaries that do not say it themselves. libstonebreak reads them.
 */
public final class SmeltingRecipeLoader {

    private SmeltingRecipeLoader() {}

    /** How many the files name. */
    public record LoadStats(int recipes, int fuels) {}

    public static LoadStats loadFromSBOs(SmeltingManager smeltingManager) {
        if (smeltingManager == null) {
            throw new IllegalArgumentException("smeltingManager cannot be null");
        }
        return smeltingManager.load();
    }
}
