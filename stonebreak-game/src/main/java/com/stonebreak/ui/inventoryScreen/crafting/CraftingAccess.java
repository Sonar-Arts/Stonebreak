package com.stonebreak.ui.inventoryScreen.crafting;

import com.stonebreak.core.Game;
import com.stonebreak.crafting.Crafter;
import com.stonebreak.crafting.IngredientPlan;
import com.stonebreak.items.Inventory;
import com.stonebreak.items.ItemStack;
import com.stonebreak.network.MultiplayerSession;
import com.stonebreak.player.Player;

import java.util.function.IntFunction;

/** What the crafting box reads of the player, and how it asks the server to craft. */
public interface CraftingAccess {

    /** The 36 inventory slots, as {@link IngredientPlan} orders them. */
    IntFunction<ItemStack> slots();

    /** Who is crafting and where. */
    Crafter crafter();

    /** Asks for {@code times} crafts; the answer comes to {@code CraftingPanel#onCraftResult}. */
    void request(String recipeId, int times);

    /** The local player. */
    final class LocalPlayer implements CraftingAccess {

        /** The bench scan reads thousands of blocks, so it runs a few times a second rather than every frame. */
        private static final long CRAFTER_TTL_NS = 250_000_000L;

        private Crafter crafter;
        private long readAtNs;

        @Override
        public IntFunction<ItemStack> slots() {
            Player player = Game.getPlayer();
            Inventory inventory = player == null ? new Inventory() : player.getInventory();
            return IngredientPlan.slotsOf(inventory);
        }

        @Override
        public Crafter crafter() {
            Player player = Game.getPlayer();
            if (player == null) {
                return new Crafter(0, 0, false, false);
            }
            long now = System.nanoTime();
            if (crafter == null || now - readAtNs > CRAFTER_TTL_NS) {
                crafter = Crafter.of(player.getCharacterStats(), player.getInventory()::getEquipment,
                        Game.getWorld(), player.getPosition());
                readAtNs = now;
            }
            return crafter;
        }

        @Override
        public void request(String recipeId, int times) {
            MultiplayerSession.sendCraft(recipeId, times);
        }
    }
}
