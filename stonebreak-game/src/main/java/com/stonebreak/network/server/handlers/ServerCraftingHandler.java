package com.stonebreak.network.server.handlers;

import com.stonebreak.world.WorldRandom;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.blocks.workbench.LegacyWorkbenchGrid;
import com.stonebreak.crafting.Crafter;
import com.stonebreak.crafting.CraftingManager;
import com.stonebreak.crafting.CraftingRules;
import com.stonebreak.crafting.IngredientPlan;
import com.stonebreak.crafting.Recipe;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemStackStateCodec;
import com.stonebreak.network.packet.player.CraftC2S;
import com.stonebreak.network.packet.player.CraftResultS2C;
import com.stonebreak.network.packet.player.StatCreditS2C;
import com.stonebreak.network.server.ServerInventory;
import com.stonebreak.network.server.ServerPlayer;
import com.stonebreak.network.server.ServerWorldContext;
import com.stonebreak.world.World;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Decides {@link CraftC2S} requests from the server's own inventory, world, stats and dice. */
public final class ServerCraftingHandler {

    private final CraftingManager recipes;

    public ServerCraftingHandler(CraftingManager recipes) {
        this.recipes = recipes;
    }

    /**
     * Makes the recipe up to the asked number of times, stopping when the parts run out. Each craft
     * takes its parts first and then rolls, so a failure costs them. What does not fit the
     * inventory drops at the player's feet. Always answered, even when refused.
     */
    public void handleCraft(ServerPlayer sp, CraftC2S request, ServerWorldContext ctx) {
        List<Integer> landings = new ArrayList<>();
        Recipe recipe = recipes.getRecipe(request.recipeId());
        if (recipe != null && canGive(sp, ctx) && !sp.isDead()) {
            ServerInventory inv = sp.inventory();
            CraftingRules.Odds odds = CraftingRules.odds(recipe, Crafter.of(sp.serverStats(),
                    inv::equipment, ctx.world(), new Vector3d(sp.x(), sp.y(), sp.z())));
            int wanted = odds.possible() ? Math.clamp(request.count(), 0, CraftingRules.MAX_BATCH) : 0;
            while (landings.size() < wanted && takeParts(recipe, inv)) {
                landings.add(CraftingRules.roll(WorldRandom.of(ctx.world()).stream("crafting"), odds) ? give(sp, recipe.getOutput().copy(), ctx)
                        : CraftResultS2C.FAILED);
            }
        }
        CraftResultS2C result = new CraftResultS2C(request.recipeId(), landings);
        if (result.made() > 0) {
            sp.send(new StatCreditS2C(StatCreditS2C.STAT_ITEMS_CRAFTED, result.made() * recipe.getOutput().getCount()), false);
        }
        sp.send(sp.inventorySync(), false);
        sp.send(result, false);
    }

    /** Takes one craft's parts out of the inventory; false, changing nothing, when some are missing. */
    private static boolean takeParts(Recipe recipe, ServerInventory inv) {
        int[] take = IngredientPlan.of(recipe, inv::slot, 1);
        if (take == null) return false;
        for (int i = 0; i < take.length; i++) {
            if (take[i] == 0) continue;
            ItemStack s = inv.slot(i);
            s.decrementCount(take[i]);
            if (s.isEmpty()) inv.setSlot(i, ItemStackStateCodec.empty());
        }
        return true;
    }

    /**
     * Gives the player whatever an older version's crafting grid still holds in the workbench at
     * this cell, and clears it. The caller has checked reach.
     */
    public static void returnLegacyGrid(ServerPlayer sp, int x, int y, int z, ServerWorldContext ctx) {
        World world = ctx.world();
        if (!canGive(sp, ctx) || World.blockThere(world, x, y, z) != BlockType.WORKBENCH) return;
        String state = world.getBlockStateAt(x, y, z);
        var items = LegacyWorkbenchGrid.itemsIn(state);
        if (items.isEmpty()) return;
        world.setBlockStateAt(x, y, z, null);
        for (ItemStack s : items) {
            give(sp, s, ctx);
        }
        sp.queueInventorySync();
    }

    /** @return the first slot it went to, or {@link CraftResultS2C#DROPPED} when none had room */
    private static int give(ServerPlayer sp, ItemStack stack, ServerWorldContext ctx) {
        ServerInventory inv = sp.inventory();
        int[] before = new int[ServerInventory.TOTAL_SLOTS];
        Arrays.setAll(before, i -> inv.slot(i).getCount());
        int overflow = stack.getCount() - inv.addStack(stack);
        if (overflow > 0) {
            ServerPlayerHandler.spawnTossDrop(sp, ctx, stack.getBlockTypeId(), overflow, stack.getState());
        }
        for (int i = 0; i < before.length; i++) {
            if (inv.slot(i).getCount() > before[i]) return i;
        }
        return CraftResultS2C.DROPPED;
    }

    /** Without a spawnable world an overflow could not be dropped, so nothing is given or taken. */
    private static boolean canGive(ServerPlayer sp, ServerWorldContext ctx) {
        return ctx.world() != null && ctx.entityManager() != null && sp.lastStateNs() != 0L;
    }
}
