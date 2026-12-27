package com.stonebreak.ui.inventoryScreen.core;

import com.stonebreak.items.Inventory;
import com.stonebreak.items.ItemStack;
import com.stonebreak.items.ItemType;
import com.stonebreak.network.packet.player.ContainerActionC2S;
import com.stonebreak.ui.inventoryScreen.handlers.InventoryDragDropHandler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/** Closing the inventory screen hands the cursor stack back THROUGH the server (issue #334). */
@Tag("regression")
class InventoryScreenCloseSyncTest {

    private Inventory inventory;
    private InventoryInputManager input;
    private InventoryController controller;
    private final List<ContainerActionC2S> sent = new ArrayList<>();

    @BeforeEach
    void setUp() {
        inventory = new Inventory();
        InventorySlotManager slots = new InventorySlotManager(inventory);
        input = new InventoryInputManager(null, inventory, slots);
        controller = new InventoryController(inventory, input);
        slots.actions.setCapture(sent::add);
    }

    @Test
    void closeReturnsTheCarriedStackThenDepositsTheServerCursor() {
        input.getDragState().draggedItemStack = new ItemStack(ItemType.STICK, 4);
        input.getDragState().dragSource = InventoryDragDropHandler.DragSource.MAIN_INVENTORY;
        input.getDragState().draggedItemOriginalSlotIndex = 3;

        controller.returnHeldItemsToPlayer();

        assertFalse(input.getDragState().isDragging());
        assertEquals(4, inventory.getMainInventorySlot(3).getCount());
        assertEquals(List.of(ContainerActionC2S.Action.PUT_ALL, ContainerActionC2S.Action.DEPOSIT_CARRIED),
            sent.stream().map(ContainerActionC2S::action).toList());
    }

    @Test
    void closeWithAnEmptyHandStillDepositsTheServerCursor() {
        controller.returnHeldItemsToPlayer();

        assertEquals(1, sent.size(), "only the DEPOSIT_CARRIED safety net is sent");
        assertEquals(ContainerActionC2S.Action.DEPOSIT_CARRIED, sent.get(0).action());
    }
}
