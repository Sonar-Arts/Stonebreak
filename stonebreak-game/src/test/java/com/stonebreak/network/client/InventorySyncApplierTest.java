package com.stonebreak.network.client;

import com.stonebreak.items.Inventory;
import com.stonebreak.items.StartingItems;
import com.stonebreak.network.server.ServerInventory;
import com.stonebreak.player.Camera;
import com.stonebreak.player.CharacterStats;
import com.stonebreak.player.combat.AttackController;
import com.stonebreak.player.combat.HealthController;
import com.stonebreak.player.interaction.BlockBreaker;
import com.stonebreak.player.lifecycle.PlayerSpawnService;
import com.stonebreak.player.locomotion.FlightController;
import com.stonebreak.player.locomotion.JumpHandler;
import com.stonebreak.player.locomotion.SwimmingController;
import com.stonebreak.player.state.PhysicsState;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.locks.LockSupport;
import com.stonebreak.core.Game;
import com.stonebreak.items.ItemStackStateCodec;
import com.stonebreak.items.Inventory.EquipmentSlot;
import com.stonebreak.player.Player;
import com.stonebreak.world.World;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/**
 * InventorySyncS2C application (issue #334): the server's payload is {@link #FULL} tokens
 * (36 slots + carried + 10 worn + selected hotbar slot + held id), so the
 * selected-slot token must apply at that length — an off-by-one guard silently dropped
 * the server's authoritative selection.
 */
class InventorySyncApplierTest {

    /** 36 slots, the cursor, 10 equipment slots, then the selected slot. */
    private static final int SELECTED = 47, FULL = 48;

    /** Encodes an {@code n}-token payload; {@code selectedToken} sits at {@link #SELECTED}. */
    private static String payload(int n, String selectedToken) {
        String[] parts = new String[n];
        Arrays.fill(parts, ItemStackStateCodec.encode(ItemStackStateCodec.empty()));
        if (n == FULL) {
            parts[SELECTED] = selectedToken;
        }
        return String.join("|", parts);
    }

    @Test
    void selectedSlotAppliesFromAFullPayload() {
        World world = mock(World.class);
        try (MockedStatic<Game> globals = mockStatic(Game.class)) {
            globals.when(Game::getInstance).thenReturn(mock(Game.class));

            Player player = new Player(world);
            InventorySyncApplier.apply(player, payload(FULL, "5"));
            assertEquals(5, player.getInventory().getSelectedHotbarSlotIndex());
        }
    }

    @Test
    void selectedSlotNeedsTheFullPayload() {
        // One token short = no selected-slot token; the mirror keeps its own selection.
        World world = mock(World.class);
        try (MockedStatic<Game> globals = mockStatic(Game.class)) {
            globals.when(Game::getInstance).thenReturn(mock(Game.class));

            Player player = new Player(world);
            InventorySyncApplier.apply(player, payload(FULL - 1, "5"));
            assertEquals(0, player.getInventory().getSelectedHotbarSlotIndex());
        }
    }

    @Test
    void outOfRangeSelectedTokenIgnored() {
        World world = mock(World.class);
        try (MockedStatic<Game> globals = mockStatic(Game.class)) {
            globals.when(Game::getInstance).thenReturn(mock(Game.class));

            Player player = new Player(world);
            InventorySyncApplier.apply(player, payload(FULL, "9"));
            assertEquals(0, player.getInventory().getSelectedHotbarSlotIndex());
        }
    }

    @Test
    void whatIsWornComesFromTheServer() {
        try (MockedStatic<Game> globals = mockStatic(Game.class)) {
            globals.when(Game::getInstance).thenReturn(mock(Game.class));
            Player player = new Player(mock(World.class));
            var worn = new com.stonebreak.items.ItemStack(com.stonebreak.items.ItemType.TINKERING_TOOLS, 1);
            String[] parts = payload(FULL, "0").split("\\|", -1);
            parts[37 + EquipmentSlot.TRINKET_2.ordinal()] = ItemStackStateCodec.encode(worn);

            InventorySyncApplier.apply(player, String.join("|", parts));
            assertEquals(worn.getItem(), player.getInventory().getEquipment(EquipmentSlot.TRINKET_2).getItem());
            assertTrue(player.getInventory().getEquipment(EquipmentSlot.TRINKET_1).isEmpty());

            InventorySyncApplier.apply(player, payload(FULL, "0"));
            assertTrue(player.getInventory().getEquipment(EquipmentSlot.TRINKET_2).isEmpty(), "taken off");
        }
    }

    /* ── Issue #353 on the player inventory: a sync older than our last action ── */

    private static String payloadWithSlot0(int count, String selectedToken) {
        String[] parts = new String[FULL];
        Arrays.fill(parts, ItemStackStateCodec.encode(ItemStackStateCodec.empty()));
        parts[0] = ItemStackStateCodec.encode(
                new com.stonebreak.items.ItemStack(com.stonebreak.blocks.BlockType.DIRT, count));
        parts[SELECTED] = selectedToken;
        return String.join("|", parts);
    }

    @Test
    void aSyncOlderThanOurLastActionKeepsThePrediction() {
        World world = mock(World.class);
        try (MockedStatic<Game> globals = mockStatic(Game.class)) {
            globals.when(Game::getInstance).thenReturn(mock(Game.class));
            com.stonebreak.network.SlotIntentSeq.markSessionStart();
            InventorySyncApplier.resetSession();
            Player player = new Player(world);

            InventorySyncApplier.applyServerSync(player, payloadWithSlot0(5, "0"), 0);
            assertEquals(5, player.getInventory().getHotbarSlot(0).getCount());

            int seq = com.stonebreak.network.SlotIntentSeq.next(); // we predicted + sent an action
            InventorySyncApplier.applyServerSync(player, payloadWithSlot0(9, "0"), seq - 1);
            assertEquals(5, player.getInventory().getHotbarSlot(0).getCount(), "stale sync ignored");

            InventorySyncApplier.applyServerSync(player, payloadWithSlot0(9, "0"), seq);
            assertEquals(9, player.getInventory().getHotbarSlot(0).getCount(), "the answer applies");
        }
    }

    @Test
    void theSelectionIsSeededOnceThenStaysTheClients() {
        World world = mock(World.class);
        try (MockedStatic<Game> globals = mockStatic(Game.class)) {
            globals.when(Game::getInstance).thenReturn(mock(Game.class));
            com.stonebreak.network.SlotIntentSeq.markSessionStart();
            InventorySyncApplier.resetSession();
            Player player = new Player(world);

            InventorySyncApplier.applyServerSync(player, payloadWithSlot0(1, "4"), 0);
            assertEquals(4, player.getInventory().getSelectedHotbarSlotIndex(), "seeded from the server");

            player.getInventory().setSelectedHotbarSlotIndex(6); // scrolled; HotbarSelectC2S in flight
            InventorySyncApplier.applyServerSync(player, payloadWithSlot0(1, "4"), 0);
            assertEquals(6, player.getInventory().getSelectedHotbarSlotIndex(), "a pickup sync never reverts it");
        }
    }

    /** A new character's own starting items come from the thread that builds the world, the server's from the main thread. */
    @Test
    void startingItemsAndTheServersAreNeverAddedUp() throws Exception {
        CountDownLatch cleared = new CountDownLatch(1);
        Inventory inventory = new Inventory() {
            @Override
            public void initializeStartingItems() { // the slots are empty now
                cleared.countDown();
                LockSupport.parkNanos(100_000_000L); // time enough for a sync to come in between
                super.initializeStartingItems();
            }
        };
        PlayerSpawnService spawn = new PlayerSpawnService(new PhysicsState(), mock(Camera.class), inventory, mock(HealthController.class),
                mock(AttackController.class), mock(BlockBreaker.class), mock(FlightController.class), mock(JumpHandler.class),
                mock(SwimmingController.class), mock(CharacterStats.class));
        ServerInventory server = new ServerInventory();
        for (StartingItems.Entry e : StartingItems.ENTRIES) server.add(e.itemId(), e.count());
        Player player = mock(Player.class);
        when(player.getInventory()).thenReturn(inventory);
        try (MockedStatic<Game> globals = mockStatic(Game.class)) {
            globals.when(Game::getInstance).thenReturn(null);
            Thread builder = Thread.ofPlatform().start(spawn::giveStartingItems);
            cleared.await();
            InventorySyncApplier.apply(player, server.encode());
            builder.join();
        }
        for (StartingItems.Entry e : StartingItems.ENTRIES) assertEquals(e.count(), inventory.getItemCount(e.itemId()));
    }
}
