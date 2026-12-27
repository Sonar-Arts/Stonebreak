package com.stonebreak.network.server.handlers;

import com.openmason.engine.net.protocol.Packet;
import com.openmason.engine.net.server.ServerConnection;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.crafting.CraftingManager;
import com.stonebreak.crafting.CraftingRules;
import com.stonebreak.crafting.Ingredient;
import com.stonebreak.crafting.Recipe;
import com.stonebreak.items.Inventory.EquipmentSlot;
import com.stonebreak.items.Item;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.items.weapon.FixedRolls;
import com.stonebreak.mobs.entities.EntityManager;
import com.stonebreak.network.packet.player.CraftC2S;
import com.stonebreak.network.packet.player.CraftResultS2C;
import com.stonebreak.network.packet.player.InventorySyncS2C;
import com.stonebreak.network.packet.player.StatCreditS2C;
import com.stonebreak.network.server.ServerInventory;
import com.stonebreak.network.server.ServerPlayer;
import com.stonebreak.network.server.ServerWorldContext;
import com.stonebreak.rpg.backgrounds.BackgroundRegistry;
import com.stonebreak.world.World;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The server decides every craft from its own records: the parts, the workbench, the crafter, the dice. */
class ServerCraftingHandlerTest {

    private static final int X = 10, Y = 65, Z = 10;

    private final World world = mock(World.class);
    private final ServerWorldContext ctx = mock(ServerWorldContext.class);
    private EntityManager entities;
    private ServerPlayer player;
    private ServerCraftingHandler handler;

    @BeforeEach
    void setUp() {
        entities = Mockito.spy(new EntityManager(world));
        when(ctx.world()).thenReturn(world);
        when(ctx.entityManager()).thenReturn(entities);
        player = new ServerPlayer(mock(ServerConnection.class), 7);
        player.markHandshakeDone();
        player.updateState(X + 0.5f, Y, Z + 0.5f, 0f, 0f);
        CraftingManager recipes = new CraftingManager();
        recipes.registerRecipe(recipe("stone", BlockType.COBBLESTONE, 2, new ItemStack(BlockType.STONE, 3)));
        recipes.registerRecipe(recipe("wood", BlockType.WOOD_PLANKS, 1, new ItemStack(ItemType.STICK, 1)));
        recipes.registerRecipe(recipe("iron", ItemType.getByObjectId("stonebreak:iron_chunk"), 1,
                new ItemStack(BlockType.STONE, 1)));
        handler = new ServerCraftingHandler(recipes);
    }

    @AfterEach
    void restoreDice() {
        FixedRolls.restore();
    }

    private static Recipe recipe(String id, Item in, int count, ItemStack out) {
        return new Recipe(id, List.of(new Recipe.Part(new Ingredient.Single(in), count)), out);
    }

    private void workbenchAt(int x) {
        when(world.getBlockAt((long) x, (long) Y, (long) Z)).thenReturn(BlockType.WORKBENCH);
        when(world.getBlockAt(x, Y, Z)).thenReturn(BlockType.WORKBENCH);
    }

    /** Asks for the craft and returns the server's answer, which must come after the inventory. */
    private CraftResultS2C craft(String id, int count) {
        Mockito.clearInvocations(player.connection());
        handler.handleCraft(player, new CraftC2S(id, count), ctx);
        List<Packet> sent = sent();
        assertTrue(sent.stream().anyMatch(InventorySyncS2C.class::isInstance), "the inventory is synced");
        return (CraftResultS2C) sent.get(sent.size() - 1);
    }

    private static CraftResultS2C result(String id, Integer... landings) {
        return new CraftResultS2C(id, List.of(landings));
    }

    private List<Packet> sent() {
        ArgumentCaptor<Packet> packets = ArgumentCaptor.forClass(Packet.class);
        verify(player.connection(), atLeastOnce()).send(packets.capture(), anyBoolean());
        return packets.getAllValues();
    }

    private int held(Item item) {
        return player.inventory().countOf(item.getId());
    }

    @Test
    void aFailureCostsExactlyOneAttemptsParts() {
        player.inventory().setSlot(4, new ItemStack(BlockType.COBBLESTONE, 5));
        FixedRolls.install(1, false);
        assertEquals(result("stone", CraftResultS2C.FAILED), craft("stone", 1));
        assertEquals(3, held(BlockType.COBBLESTONE));
        assertEquals(0, held(BlockType.STONE));
        assertTrue(sent().stream().noneMatch(StatCreditS2C.class::isInstance), "nothing was crafted");
    }

    @Test
    void aBatchStopsWhenThePartsRunOut() {
        player.inventory().setSlot(4, new ItemStack(BlockType.COBBLESTONE, 5));
        FixedRolls.install(20, false);
        assertEquals(result("stone", 0, 0), craft("stone", 64));
        assertEquals(1, held(BlockType.COBBLESTONE));
        assertEquals(6, held(BlockType.STONE));
        assertTrue(sent().contains(new StatCreditS2C(StatCreditS2C.STAT_ITEMS_CRAFTED, 6)));
    }

    @Test
    void aWorkbenchInRangeNeverFails() {
        FixedRolls.install(1, false);
        workbenchAt(X + CraftingRules.WORKBENCH_RADIUS);
        player.inventory().setSlot(0, new ItemStack(BlockType.COBBLESTONE, 2));
        assertEquals(result("stone", 0), craft("stone", 1));

        player.inventory().setSlot(0, new ItemStack(BlockType.COBBLESTONE, 2));
        player.updateState(X - 0.5f, Y, Z + 0.5f, 0f, 0f); // one block further away
        assertEquals(result("stone", CraftResultS2C.FAILED), craft("stone", 1));
    }

    @Test
    void metalIsRefusedAwayFromAWorkbenchAndCostsNothing() {
        Item iron = ItemType.getByObjectId("stonebreak:iron_chunk");
        FixedRolls.install(20, false);
        player.inventory().setSlot(0, new ItemStack(iron, 1));
        assertEquals(result("iron"), craft("iron", 1));
        assertEquals(1, held(iron));
        workbenchAt(X + 1);
        assertEquals(result("iron", 0), craft("iron", 1));
        assertEquals(0, held(iron));
    }

    @Test
    void wornToolsCountOnlyOnATrainedPlayer() {
        FixedRolls.install(1, false);
        player.inventory().setSlot(0, new ItemStack(BlockType.WOOD_PLANKS, 2));
        player.inventory().setEquipment(EquipmentSlot.TRINKET_2, new ItemStack(ItemType.TINKERING_TOOLS, 1));
        assertEquals(result("wood", CraftResultS2C.FAILED), craft("wood", 1));
        player.serverStats().applyBackground(BackgroundRegistry.findById("tinkerer").orElseThrow());
        assertEquals(result("wood", 0), craft("wood", 1));
    }

    @Test
    void whatCannotBeMadeChangesNothing() {
        player.inventory().setSlot(0, new ItemStack(BlockType.COBBLESTONE, 1));
        FixedRolls.install(20, false);
        assertEquals(result("stone"), craft("stone", 1), "one cobblestone short");
        assertEquals(result("nope"), craft("nope", 1), "no such recipe");
        player.inventory().setSlot(1, new ItemStack(BlockType.WOOD_PLANKS, 3));
        assertEquals(result("wood"), craft("wood", -4));
        assertEquals(1, held(BlockType.COBBLESTONE));
        assertEquals(3, held(BlockType.WOOD_PLANKS));
    }

    @Test
    void whatDoesNotFitDropsAtThePlayersFeet() {
        for (int i = 0; i < ServerInventory.TOTAL_SLOTS; i++) {
            player.inventory().setSlot(i, new ItemStack(BlockType.DIRT, 64));
        }
        player.inventory().setSlot(9, new ItemStack(BlockType.COBBLESTONE, 3));
        FixedRolls.install(20, false);
        assertEquals(result("stone", CraftResultS2C.DROPPED), craft("stone", 1));
        assertEquals(0, held(BlockType.STONE));
        verify(entities).addEntity(any());
    }

    @Test
    void anOldWorkbenchGridIsHandedBackOnce() {
        String grid = "workbench:grid=B:" + BlockType.DIRT.getId() + ":5||||||||";
        workbenchAt(X + 1);
        when(world.getBlockStateAt((long) X + 1, (long) Y, (long) Z)).thenReturn(grid);
        when(world.getBlockStateAt(X + 1, Y, Z)).thenReturn(grid);
        ServerCraftingHandler.returnLegacyGrid(player, X + 1, Y, Z, ctx);
        assertEquals(5, held(BlockType.DIRT));
        verify(world).setBlockStateAt(X + 1, Y, Z, null);
        verify(entities, never()).addEntity(any());
    }

    @Test
    void aStateThatIsNoOldGridIsLeftAlone() {
        workbenchAt(X + 1);
        ServerCraftingHandler.returnLegacyGrid(player, X + 1, Y, Z, ctx);
        assertEquals(0, held(BlockType.DIRT));
    }
}
