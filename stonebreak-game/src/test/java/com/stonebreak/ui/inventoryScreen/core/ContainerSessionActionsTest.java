package com.stonebreak.ui.inventoryScreen.core;

import com.stonebreak.items.Inventory.EquipmentSlot;
import com.stonebreak.items.ItemType;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.items.ItemStack;
import com.stonebreak.network.packet.player.ContainerActionC2S;
import com.stonebreak.ui.runtime.contracts.ContainerSlots;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #334 (PR #410 review): on the inventory screen every local slot
 * mutation sends one action whose SERVER outcome equals the prediction — swaps carry their drag
 * origin, partial merges ship as MERGE with the remainder kept on the cursor, a stack taken from
 * a worn slot and put back is sent, middle-click sort is sent, and an origin-less cursor stack is
 * never silently deleted.
 */
@Tag("regression")
class ContainerSessionActionsTest {

    private static final int W = 1920;
    private static final int H = 1080;
    private static final String TRINKET_1 = "equip:" + EquipmentSlot.TRINKET_1.ordinal();

    // ── inventory screen ────────────────────────────────────────────────────

    private final List<ContainerActionC2S> sent = new ArrayList<>();

    private InventoryInputManager inventoryScreen(InventoryFixtures.Player3 p) {
        InventoryInputManager in = InventoryFixtures.input(p);
        in.getSlotManager().actions.setCapture(sent::add);
        return in;
    }

    @Test
    void aSwapCarriesItsDragOrigin() {
        InventoryFixtures.Player3 p = InventoryFixtures.player("empty");
        p.inventory().setMainInventorySlot(0, new ItemStack(BlockType.DIRT, 5));
        p.inventory().setHotbarSlot(1, new ItemStack(BlockType.STONE, 3));
        InventoryInputManager in = inventoryScreen(p);

        click(in, "main:0");
        click(in, "hotbar:1");

        assertEquals(BlockType.DIRT.getId(), p.inventory().getHotbarSlot(1).getBlockTypeId());
        assertEquals(BlockType.STONE.getId(), p.inventory().getMainInventorySlot(0).getBlockTypeId());
        assertFalse(in.getDragState().isDragging());
        ContainerActionC2S swap = sent.get(sent.size() - 1);
        assertEquals(ContainerActionC2S.Action.SWAP, swap.action());
        assertEquals(ContainerActionC2S.Region.PLAYER_HOTBAR, swap.region());
        assertEquals(ContainerActionC2S.Region.PLAYER_MAIN, swap.originRegion(),
            "captured before the swap cleared the drag state");
        assertEquals(0, swap.originSlot());
    }

    @Test
    void aPartialMergeShipsAsMergeAndKeepsTheRemainderOnTheCursor() {
        InventoryFixtures.Player3 p = InventoryFixtures.player("empty");
        p.inventory().setMainInventorySlot(0, new ItemStack(BlockType.DIRT, 10));
        p.inventory().setMainInventorySlot(1, new ItemStack(BlockType.DIRT, 60));
        InventoryInputManager in = inventoryScreen(p);

        click(in, "main:0");
        click(in, "main:1");

        assertEquals(64, p.inventory().getMainInventorySlot(1).getCount());
        assertEquals(6, in.getDragState().draggedItemStack.getCount(), "the remainder stays carried");
        assertTrue(p.inventory().getMainInventorySlot(0).isEmpty());
        assertEquals(List.of(ContainerActionC2S.Action.TAKE_ALL, ContainerActionC2S.Action.MERGE),
            actions(), "one MERGE, no PUT_ALL of the remainder");
    }

    @Test
    void aFullSameKindSlotIsNotSwapped() {
        InventoryFixtures.Player3 p = InventoryFixtures.player("empty");
        p.inventory().setMainInventorySlot(0, new ItemStack(BlockType.STONE, 10));
        p.inventory().setMainInventorySlot(1, new ItemStack(BlockType.STONE, 64));
        InventoryInputManager in = inventoryScreen(p);

        click(in, "main:0");
        click(in, "main:1");

        assertTrue(actions().stream().noneMatch(a -> a == ContainerActionC2S.Action.SWAP),
            "the server refuses a SWAP onto a full same-kind stack: " + sent);
        assertEquals(64, p.inventory().getMainInventorySlot(1).getCount());
    }

    @Test
    void whatIsWornIsTakenPutBackAndWornByShift() {
        InventoryFixtures.Player3 p = InventoryFixtures.player("empty");
        p.inventory().setEquipment(EquipmentSlot.TRINKET_1, new ItemStack(ItemType.TINKERING_TOOLS, 1));
        InventoryInputManager in = inventoryScreen(p);

        click(in, TRINKET_1);
        assertTrue(p.inventory().getEquipment(EquipmentSlot.TRINKET_1).isEmpty());
        click(in, "panel");
        assertEquals(1, p.inventory().getEquipment(EquipmentSlot.TRINKET_1).getCount(), "back where it was worn");
        assertNull(ContainerSlots.click(in, TRINKET_1, ContainerSlots.LEFT, true, W, H));
        assertTrue(p.inventory().getEquipment(EquipmentSlot.TRINKET_1).isEmpty(), "shift takes it off");

        assertEquals(List.of(ContainerActionC2S.Action.TAKE_ALL, ContainerActionC2S.Action.PUT_ALL,
            ContainerActionC2S.Action.QUICK_MOVE), actions());
        assertTrue(sent.stream().allMatch(a -> a.region() == ContainerActionC2S.Region.EQUIPMENT
            && a.slot() == EquipmentSlot.TRINKET_1.ordinal()), "" + sent);
    }

    @Test
    void aTrinketSlotRefusesAnythingElseAndTellsTheServerNothing() {
        InventoryFixtures.Player3 p = InventoryFixtures.player("empty");
        p.inventory().setMainInventorySlot(0, new ItemStack(BlockType.DIRT, 3));
        InventoryInputManager in = inventoryScreen(p);

        click(in, "main:0");
        click(in, TRINKET_1);

        assertTrue(p.inventory().getEquipment(EquipmentSlot.TRINKET_1).isEmpty());
        assertEquals(3, p.inventory().getMainInventorySlot(0).getCount(), "back where it came from");
        assertTrue(sent.stream().noneMatch(a -> a.region() == ContainerActionC2S.Region.EQUIPMENT), "" + sent);
    }

    @Test
    void middleClickSortIsSent() {
        InventoryFixtures.Player3 p = InventoryFixtures.player("stocked");
        InventoryInputManager in = inventoryScreen(p);

        assertNull(ContainerSlots.click(in, "main:20", ContainerSlots.MIDDLE, false, W, H));

        assertEquals(List.of(ContainerActionC2S.Action.SORT), actions());
    }

    @Test
    void aCursorStackWithoutAnOriginIsKeptNotDeleted() {
        InventoryFixtures.Player3 p = InventoryFixtures.player("empty");
        InventoryInputManager in = inventoryScreen(p);
        // as InventorySyncApplier.adoptCarried leaves it: a stack with no origin slot
        in.getDragState().draggedItemStack = new ItemStack(BlockType.DIRT, 3);

        click(in, "panel");

        assertTrue(in.getDragState().isDragging(), "kept on the cursor (the server still carries it)");
        assertEquals(3, in.getDragState().draggedItemStack.getCount());
        assertTrue(sent.isEmpty(), "nothing moved, nothing sent");

        in.handleCloseWithDraggedItems();
        assertEquals(List.of(ContainerActionC2S.Action.DEPOSIT_CARRIED), actions(), "close hands it back");
    }

    private static void click(com.stonebreak.ui.inventoryScreen.handlers.ContainerSlotInput in, String slot) {
        assertNull(ContainerSlots.click(in, slot, ContainerSlots.LEFT, false, W, H), slot);
    }

    private List<Byte> actions() {
        return sent.stream().map(ContainerActionC2S::action).toList();
    }
}
