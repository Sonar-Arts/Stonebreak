package com.stonebreak.ui.inventoryScreen.core;

import com.stonebreak.items.Inventory;
import com.stonebreak.items.Item;
import com.stonebreak.items.ItemStack;
import com.stonebreak.blocks.BlockType;
import com.stonebreak.ui.inventoryScreen.handlers.InventoryDragDropHandler;

import static com.stonebreak.network.packet.player.ContainerActionC2S.Action;
import static com.stonebreak.network.packet.player.ContainerActionC2S.Region;

/**
 * Manages slot operations for the inventory screen.
 * Abstracts slot interaction logic following Single Responsibility Principle.
 */
public class InventorySlotManager {

    private final Inventory inventory;

    /** Where slot actions go (issue #334) — one atomic action per mutation. */
    final com.stonebreak.ui.inventoryScreen.handlers.SlotActionSink actions =
            new com.stonebreak.ui.inventoryScreen.handlers.SlotActionSink();

    public InventorySlotManager(Inventory inventory) {
        this.inventory = inventory;
    }

    public boolean tryPickUpFromMainInventory(float mouseX, float mouseY,
                                             InventoryLayoutCalculator.InventoryLayout layout,
                                             InventoryDragDropHandler.DragState dragState) {
        int inventoryStartX = InventoryLayoutCalculator.gridStartX(layout);

        for (int i = 0; i < Inventory.MAIN_INVENTORY_SIZE; i++) {
            int row = i / Inventory.MAIN_INVENTORY_COLS;
            int col = i % Inventory.MAIN_INVENTORY_COLS;
            int slotX = inventoryStartX + col * (InventoryLayoutCalculator.getSlotSize() + InventoryLayoutCalculator.getSlotPadding());
            int slotY = layout.mainInvContentStartY + InventoryLayoutCalculator.getSlotPadding() +
                       row * (InventoryLayoutCalculator.getSlotSize() + InventoryLayoutCalculator.getSlotPadding());

            if (isMouseOverSlot(mouseX, mouseY, slotX, slotY)) {
                ItemStack currentStack = inventory.getMainInventorySlot(i);
                if (currentStack != null && !currentStack.isEmpty()) {
                    dragState.draggedItemStack = currentStack.copy();
                    inventory.setMainInventorySlot(i, new ItemStack(BlockType.AIR.getId(), 0));
                    dragState.draggedItemOriginalSlotIndex = i;
                    dragState.dragSource = InventoryDragDropHandler.DragSource.MAIN_INVENTORY;
                    actions.send(Region.PLAYER_MAIN, (byte) i, Action.TAKE_ALL);
                    return true;
                }
            }
        }
        return false;
    }

    public boolean tryPickUpFromHotbar(float mouseX, float mouseY,
                                      InventoryLayoutCalculator.InventoryLayout layout,
                                      InventoryDragDropHandler.DragState dragState) {
        int hotbarStartX = InventoryLayoutCalculator.gridStartX(layout);

        for (int i = 0; i < Inventory.HOTBAR_SIZE; i++) {
            int slotX = hotbarStartX + i * (InventoryLayoutCalculator.getSlotSize() + InventoryLayoutCalculator.getSlotPadding());
            int slotY = layout.hotbarRowY;

            if (isMouseOverSlot(mouseX, mouseY, slotX, slotY)) {
                ItemStack currentStack = inventory.getHotbarSlot(i);
                if (currentStack != null && !currentStack.isEmpty()) {
                    dragState.draggedItemStack = currentStack.copy();
                    inventory.setHotbarSlot(i, new ItemStack(BlockType.AIR.getId(), 0));
                    dragState.draggedItemOriginalSlotIndex = i;
                    dragState.dragSource = InventoryDragDropHandler.DragSource.HOTBAR;
                    actions.send(Region.PLAYER_HOTBAR, (byte) i, Action.TAKE_ALL);
                    return true;
                }
            }
        }
        return false;
    }

    public boolean tryPickUpFromEquipment(float mouseX, float mouseY,
                                          InventoryLayoutCalculator.InventoryLayout layout,
                                          InventoryDragDropHandler.DragState dragState) {
        Inventory.EquipmentSlot slot = InventoryLayoutCalculator.equipmentSlotAt(mouseX, mouseY, layout);
        if (slot == null || inventory.getEquipment(slot).isEmpty()) {
            return false;
        }
        dragState.draggedItemStack = inventory.getEquipment(slot).copy();
        inventory.setEquipment(slot, new ItemStack(BlockType.AIR.getId(), 0));
        dragState.draggedItemOriginalSlotIndex = slot.ordinal();
        dragState.dragSource = InventoryDragDropHandler.DragSource.EQUIPMENT;
        actions.send(Region.EQUIPMENT, (byte) slot.ordinal(), Action.TAKE_ALL);
        return true;
    }

    public boolean tryDropOneToEquipment(float mouseX, float mouseY,
                                         InventoryLayoutCalculator.InventoryLayout layout,
                                         InventoryDragDropHandler.DragState dragState) {
        Inventory.EquipmentSlot slot = InventoryLayoutCalculator.equipmentSlotAt(mouseX, mouseY, layout);
        if (slot == null || !slot.accepts(dragState.draggedItemStack.getItem())) {
            return false;
        }
        boolean placed = attemptDropOneToSlot(inventory.getEquipment(slot),
                stack -> inventory.setEquipment(slot, stack), dragState);
        if (placed) actions.send(Region.EQUIPMENT, (byte) slot.ordinal(), Action.DROP_ONE);
        return placed;
    }

    /** Shift-click on a worn item: back into the inventory. */
    public boolean tryShiftClickEquipment(float mouseX, float mouseY,
                                          InventoryLayoutCalculator.InventoryLayout layout) {
        Inventory.EquipmentSlot slot = InventoryLayoutCalculator.equipmentSlotAt(mouseX, mouseY, layout);
        if (slot == null || inventory.getEquipment(slot).isEmpty()) {
            return false;
        }
        ItemStack worn = inventory.getEquipment(slot);
        int added = inventory.addItemAndReturnCount(worn);
        if (added <= 0) {
            return false;
        }
        worn.decrementCount(added);
        if (worn.isEmpty()) {
            inventory.setEquipment(slot, new ItemStack(BlockType.AIR.getId(), 0));
        }
        actions.send(Region.EQUIPMENT, (byte) slot.ordinal(), Action.QUICK_MOVE, true);
        return true;
    }

    /** Shift-click on something wearable: into its first free worn slot, before the hotbar/main rule. */
    private boolean tryWear(ItemStack stack, Runnable clearSource, byte region, int index) {
        Inventory.EquipmentSlot free = Inventory.EquipmentSlot.firstFree(stack.getItem(), inventory::getEquipment);
        if (free == null) {
            return false;
        }
        inventory.setEquipment(free, stack.copy());
        clearSource.run();
        actions.send(region, (byte) index, Action.QUICK_MOVE, true);
        return true;
    }

    /**
     * Shift-click on a main inventory slot: move item from main inventory to hotbar.
     * Consolidates with existing stacks first, then fills empty slots.
     */
    public boolean tryShiftClickMainInventoryToHotbar(float mouseX, float mouseY,
                                                       InventoryLayoutCalculator.InventoryLayout layout) {
        int inventoryStartX = InventoryLayoutCalculator.gridStartX(layout);

        for (int i = 0; i < Inventory.MAIN_INVENTORY_SIZE; i++) {
            int row = i / Inventory.MAIN_INVENTORY_COLS;
            int col = i % Inventory.MAIN_INVENTORY_COLS;
            int slotX = inventoryStartX + col * (InventoryLayoutCalculator.getSlotSize() + InventoryLayoutCalculator.getSlotPadding());
            int slotY = layout.mainInvContentStartY + InventoryLayoutCalculator.getSlotPadding() +
                       row * (InventoryLayoutCalculator.getSlotSize() + InventoryLayoutCalculator.getSlotPadding());

            if (isMouseOverSlot(mouseX, mouseY, slotX, slotY)) {
                ItemStack currentStack = inventory.getMainInventorySlot(i);
                if (currentStack != null && !currentStack.isEmpty()) {
                    int from = i;
                    if (tryWear(currentStack, () -> inventory.setMainInventorySlot(from, new ItemStack(BlockType.AIR.getId(), 0)),
                            Region.PLAYER_MAIN, i)) {
                        return true;
                    }
                    // Try to move this item to hotbar (consolidate first, then empty slots)
                    ItemStack itemToMove = currentStack.copy();
                    int moved = addToHotbar(itemToMove);
                    
                    if (moved > 0) {
                        currentStack.decrementCount(moved);
                        if (currentStack.isEmpty()) {
                            inventory.setMainInventorySlot(i, new ItemStack(BlockType.AIR.getId(), 0));
                        }
                        actions.send(Region.PLAYER_MAIN, (byte) i, Action.QUICK_MOVE, true);
                        return true;
                    }
                }
                return false;
            }
        }
        return false;
    }

    /**
     * Shift-click on a hotbar slot: move item from hotbar to main inventory.
     * Consolidates with existing stacks first, then fills empty slots.
     */
    public boolean tryShiftClickHotbarToMainInventory(float mouseX, float mouseY,
                                                       InventoryLayoutCalculator.InventoryLayout layout) {
        int hotbarStartX = InventoryLayoutCalculator.gridStartX(layout);

        for (int i = 0; i < Inventory.HOTBAR_SIZE; i++) {
            int slotX = hotbarStartX + i * (InventoryLayoutCalculator.getSlotSize() + InventoryLayoutCalculator.getSlotPadding());
            int slotY = layout.hotbarRowY;

            if (isMouseOverSlot(mouseX, mouseY, slotX, slotY)) {
                ItemStack currentStack = inventory.getHotbarSlot(i);
                if (currentStack != null && !currentStack.isEmpty()) {
                    int from = i;
                    if (tryWear(currentStack, () -> inventory.setHotbarSlot(from, new ItemStack(BlockType.AIR.getId(), 0)),
                            Region.PLAYER_HOTBAR, i)) {
                        return true;
                    }
                    // Try to move this item to main inventory (consolidate first, then empty slots)
                    ItemStack itemToMove = currentStack.copy();
                    int moved = addToMainInventory(itemToMove);
                    
                    if (moved > 0) {
                        currentStack.decrementCount(moved);
                        if (currentStack.isEmpty()) {
                            inventory.setHotbarSlot(i, new ItemStack(BlockType.AIR.getId(), 0));
                        }
                        actions.send(Region.PLAYER_HOTBAR, (byte) i, Action.QUICK_MOVE, true);
                        return true;
                    }
                }
                return false;
            }
        }
        return false;
    }

    /**
     * Adds an item to the hotbar, consolidating with existing stacks first, then filling empty slots.
     * Returns the number of items actually added.
     */
    private int addToHotbar(ItemStack itemStack) {
        if (itemStack.isEmpty()) return 0;
        
        int remaining = itemStack.getCount();
        Item item = itemStack.getItem();
        String state = itemStack.getState();
        
        // First pass: consolidate with existing stacks
        for (int i = 0; i < Inventory.HOTBAR_SIZE && remaining > 0; i++) {
            ItemStack slot = inventory.getHotbarSlot(i);
            if (!slot.isEmpty() && slot.getItem().isSameType(item) 
                    && ItemStack.statesMatch(slot.getItem(), slot.getState(), state)
                    && slot.getCount() < slot.getMaxStackSize()) {
                int canAdd = Math.min(remaining, slot.getMaxStackSize() - slot.getCount());
                slot.incrementCount(canAdd);
                remaining -= canAdd;
            }
        }
        
        // Second pass: fill empty slots
        for (int i = 0; i < Inventory.HOTBAR_SIZE && remaining > 0; i++) {
            if (inventory.getHotbarSlot(i).isEmpty()) {
                int canAdd = Math.min(remaining, itemStack.getMaxStackSize());
                inventory.setHotbarSlot(i, new ItemStack(item, canAdd, state));
                remaining -= canAdd;
            }
        }
        
        return itemStack.getCount() - remaining;
    }

    /**
     * Adds an item to the main inventory, consolidating with existing stacks first, then filling empty slots.
     * Returns the number of items actually added.
     */
    private int addToMainInventory(ItemStack itemStack) {
        if (itemStack.isEmpty()) return 0;
        
        int remaining = itemStack.getCount();
        Item item = itemStack.getItem();
        String state = itemStack.getState();
        
        // First pass: consolidate with existing stacks
        for (int i = 0; i < Inventory.MAIN_INVENTORY_SIZE && remaining > 0; i++) {
            ItemStack slot = inventory.getMainInventorySlot(i);
            if (!slot.isEmpty() && slot.getItem().isSameType(item) 
                    && ItemStack.statesMatch(slot.getItem(), slot.getState(), state)
                    && slot.getCount() < slot.getMaxStackSize()) {
                int canAdd = Math.min(remaining, slot.getMaxStackSize() - slot.getCount());
                slot.incrementCount(canAdd);
                remaining -= canAdd;
            }
        }
        
        // Second pass: fill empty slots
        for (int i = 0; i < Inventory.MAIN_INVENTORY_SIZE && remaining > 0; i++) {
            if (inventory.getMainInventorySlot(i).isEmpty()) {
                int canAdd = Math.min(remaining, itemStack.getMaxStackSize());
                inventory.setMainInventorySlot(i, new ItemStack(item, canAdd, state));
                remaining -= canAdd;
            }
        }
        
        return itemStack.getCount() - remaining;
    }

    public boolean tryDropOneToMainInventory(float mouseX, float mouseY,
                                            InventoryLayoutCalculator.InventoryLayout layout,
                                            InventoryDragDropHandler.DragState dragState) {
        int inventoryStartX = InventoryLayoutCalculator.gridStartX(layout);

        for (int i = 0; i < Inventory.MAIN_INVENTORY_SIZE; i++) {
            final int slotIndex = i; // Make effectively final for lambda
            int row = slotIndex / Inventory.MAIN_INVENTORY_COLS;
            int col = slotIndex % Inventory.MAIN_INVENTORY_COLS;
            int slotX = inventoryStartX + col * (InventoryLayoutCalculator.getSlotSize() + InventoryLayoutCalculator.getSlotPadding());
            int slotY = layout.mainInvContentStartY + InventoryLayoutCalculator.getSlotPadding() +
                       row * (InventoryLayoutCalculator.getSlotSize() + InventoryLayoutCalculator.getSlotPadding());

            if (isMouseOverSlot(mouseX, mouseY, slotX, slotY)) {
                boolean placed = attemptDropOneToSlot(inventory.getMainInventorySlot(slotIndex),
                                          (stack) -> inventory.setMainInventorySlot(slotIndex, stack),
                                          dragState);
                if (placed) actions.send(Region.PLAYER_MAIN, (byte) slotIndex, Action.DROP_ONE);
                return placed;
            }
        }
        return false;
    }

    public boolean tryDropOneToHotbar(float mouseX, float mouseY,
                                     InventoryLayoutCalculator.InventoryLayout layout,
                                     InventoryDragDropHandler.DragState dragState) {
        int hotbarStartX = InventoryLayoutCalculator.gridStartX(layout);

        for (int i = 0; i < Inventory.HOTBAR_SIZE; i++) {
            final int slotIndex = i; // Make effectively final for lambda
            int slotX = hotbarStartX + slotIndex * (InventoryLayoutCalculator.getSlotSize() + InventoryLayoutCalculator.getSlotPadding());
            int slotY = layout.hotbarRowY;

            if (isMouseOverSlot(mouseX, mouseY, slotX, slotY)) {
                boolean placed = attemptDropOneToSlot(inventory.getHotbarSlot(slotIndex),
                                          (stack) -> inventory.setHotbarSlot(slotIndex, stack),
                                          dragState);
                if (placed) actions.send(Region.PLAYER_HOTBAR, (byte) slotIndex, Action.DROP_ONE);
                return placed;
            }
        }
        return false;
    }

    public boolean tryRightDragDepositToSlot(float mouseX, float mouseY,
                                              InventoryLayoutCalculator.InventoryLayout layout,
                                              InventoryDragDropHandler.DragState dragState,
                                              java.util.Set<Integer> visitedSlots) {
        if (!dragState.isDragging()) return false;

        // Main inventory (slot IDs 0..MAIN_INVENTORY_SIZE-1)
        int inventoryStartX = InventoryLayoutCalculator.gridStartX(layout);

        for (int i = 0; i < Inventory.MAIN_INVENTORY_SIZE; i++) {
            int row = i / Inventory.MAIN_INVENTORY_COLS;
            int col = i % Inventory.MAIN_INVENTORY_COLS;
            int slotX = inventoryStartX + col * (InventoryLayoutCalculator.getSlotSize() + InventoryLayoutCalculator.getSlotPadding());
            int slotY = layout.mainInvContentStartY + InventoryLayoutCalculator.getSlotPadding()
                      + row * (InventoryLayoutCalculator.getSlotSize() + InventoryLayoutCalculator.getSlotPadding());
            if (isMouseOverSlot(mouseX, mouseY, slotX, slotY)) {
                int slotId = i;
                if (visitedSlots.contains(slotId)) return false;
                final int idx = i;
                boolean placed = attemptDropOneToSlot(
                        inventory.getMainInventorySlot(idx),
                        stack -> inventory.setMainInventorySlot(idx, stack),
                        dragState);
                if (placed) {
                    visitedSlots.add(slotId);
                    actions.send(Region.PLAYER_MAIN, (byte) idx, Action.DROP_ONE);
                }
                return placed;
            }
        }

        // Hotbar (slot IDs 27..35)
        int hotbarStartX = InventoryLayoutCalculator.gridStartX(layout);

        for (int i = 0; i < Inventory.HOTBAR_SIZE; i++) {
            int slotX = hotbarStartX + i * (InventoryLayoutCalculator.getSlotSize() + InventoryLayoutCalculator.getSlotPadding());
            int slotY = layout.hotbarRowY;
            if (isMouseOverSlot(mouseX, mouseY, slotX, slotY)) {
                int slotId = Inventory.MAIN_INVENTORY_SIZE + i;
                if (visitedSlots.contains(slotId)) return false;
                final int idx = i;
                boolean placed = attemptDropOneToSlot(
                        inventory.getHotbarSlot(idx),
                        stack -> inventory.setHotbarSlot(idx, stack),
                        dragState);
                if (placed) {
                    visitedSlots.add(slotId);
                    actions.send(Region.PLAYER_HOTBAR, (byte) idx, Action.DROP_ONE);
                }
                return placed;
            }
        }

        Inventory.EquipmentSlot worn = InventoryLayoutCalculator.equipmentSlotAt(mouseX, mouseY, layout);
        if (worn != null && visitedSlots.add(Inventory.TOTAL_SLOTS + worn.ordinal())) {
            return tryDropOneToEquipment(mouseX, mouseY, layout, dragState);
        }

        return false;
    }

    public void gatherMatchingItemsToStack(InventoryDragDropHandler.DragState dragState) {
        if (dragState.draggedItemStack == null || dragState.draggedItemStack.isEmpty()) return;
        boolean movedAnything = false;
        ItemStack dragged = dragState.draggedItemStack;
        int maxStack = dragged.getMaxStackSize();
        if (dragged.getCount() >= maxStack) return;

        Item draggedItem = dragged.getItem();
        String draggedState = dragged.getState();

        for (int i = 0; i < Inventory.MAIN_INVENTORY_SIZE && dragged.getCount() < maxStack; i++) {
            ItemStack slot = inventory.getMainInventorySlot(i);
            if (!slot.isEmpty() && slot.getItem().isSameType(draggedItem)
                    && ItemStack.statesMatch(slot.getItem(), slot.getState(), draggedState)) {
                int canTake = Math.min(slot.getCount(), maxStack - dragged.getCount());
                dragged.incrementCount(canTake);
                slot.decrementCount(canTake);
                if (slot.isEmpty()) {
                    inventory.setMainInventorySlot(i, new ItemStack(BlockType.AIR.getId(), 0));
                }
                movedAnything = true;
            }
        }

        for (int i = 0; i < Inventory.HOTBAR_SIZE && dragged.getCount() < maxStack; i++) {
            ItemStack slot = inventory.getHotbarSlot(i);
            if (!slot.isEmpty() && slot.getItem().isSameType(draggedItem)
                    && ItemStack.statesMatch(slot.getItem(), slot.getState(), draggedState)) {
                int canTake = Math.min(slot.getCount(), maxStack - dragged.getCount());
                dragged.incrementCount(canTake);
                slot.decrementCount(canTake);
                if (slot.isEmpty()) {
                    inventory.setHotbarSlot(i, new ItemStack(BlockType.AIR.getId(), 0));
                }
                movedAnything = true;
            }
        }
        if (movedAnything) {
            actions.send(Action.GATHER);
        }
    }

    /**
     * Top-left of a slot by address ({@code main:<i>}, {@code hotbar:<i>}, {@code equip:<i>}) in {@code layout} — the same geometry the hit tests above use, so a
     * pointer synthesized there (#289) lands on that slot. Null for an unknown address.
     */
    public int[] slotOrigin(String slot, InventoryLayoutCalculator.InventoryLayout layout) {
        int colon = slot == null ? -1 : slot.indexOf(':');
        if (colon < 0) {
            return null;
        }
        int i;
        try {
            i = Integer.parseInt(slot.substring(colon + 1));
        } catch (NumberFormatException e) {
            return null;
        }
        switch (slot.substring(0, colon)) {
            case "main" -> {
                return i < 0 || i >= Inventory.MAIN_INVENTORY_SIZE ? null : mainOrigin(i, layout);
            }
            case "hotbar" -> {
                return i < 0 || i >= Inventory.HOTBAR_SIZE ? null : hotbarOrigin(i, layout);
            }
            case "equip" -> {
                Inventory.EquipmentSlot worn = Inventory.EquipmentSlot.at(i);
                return worn == null ? null : InventoryLayoutCalculator.equipmentOrigin(worn, layout);
            }
            default -> {
                return null;
            }
        }
    }

    private static int[] mainOrigin(int i, InventoryLayoutCalculator.InventoryLayout layout) {
        int pitch = InventoryLayoutCalculator.getSlotSize() + InventoryLayoutCalculator.getSlotPadding();
        return new int[]{InventoryLayoutCalculator.gridStartX(layout) + (i % Inventory.MAIN_INVENTORY_COLS) * pitch,
            layout.mainInvContentStartY + InventoryLayoutCalculator.getSlotPadding()
                + (i / Inventory.MAIN_INVENTORY_COLS) * pitch};
    }

    private static int[] hotbarOrigin(int i, InventoryLayoutCalculator.InventoryLayout layout) {
        int pitch = InventoryLayoutCalculator.getSlotSize() + InventoryLayoutCalculator.getSlotPadding();
        return new int[]{InventoryLayoutCalculator.gridStartX(layout) + i * pitch, layout.hotbarRowY};
    }

    /**
     * The address ({@code main:<i>}, {@code hotbar:<i>}, {@code equip:<i>})
     * whose slot rect contains the point — the inverse of {@link #slotOrigin(String,
     * InventoryLayoutCalculator.InventoryLayout)}. Null when the point is on no slot (issue #352:
     * double-clicks are counted per slot, not per distance).
     */
    public String slotAt(float mouseX, float mouseY, InventoryLayoutCalculator.InventoryLayout layout) {
        for (int i = 0; i < Inventory.MAIN_INVENTORY_SIZE; i++) {
            int[] o = mainOrigin(i, layout);
            if (isMouseOverSlot(mouseX, mouseY, o[0], o[1])) {
                return "main:" + i;
            }
        }
        for (int i = 0; i < Inventory.HOTBAR_SIZE; i++) {
            int[] o = hotbarOrigin(i, layout);
            if (isMouseOverSlot(mouseX, mouseY, o[0], o[1])) {
                return "hotbar:" + i;
            }
        }
        Inventory.EquipmentSlot worn = InventoryLayoutCalculator.equipmentSlotAt(mouseX, mouseY, layout);
        return worn == null ? null : "equip:" + worn.ordinal();
    }

    private boolean isMouseOverSlot(float mouseX, float mouseY, int slotX, int slotY) {
        return mouseX >= slotX && mouseX <= slotX + InventoryLayoutCalculator.getSlotSize() &&
               mouseY >= slotY && mouseY <= slotY + InventoryLayoutCalculator.getSlotSize();
    }

    private boolean attemptDropOneToSlot(ItemStack targetSlot,
                                        java.util.function.Consumer<ItemStack> slotSetter,
                                        InventoryDragDropHandler.DragState dragState) {
        if (targetSlot.isEmpty()) {
            // keep the state (water bucket, tool wear): one of this stack, not a fresh item (#300)
            ItemStack newItem = new ItemStack(dragState.draggedItemStack.getItem(), 1,
                                              dragState.draggedItemStack.getState());
            slotSetter.accept(newItem);
            dragState.draggedItemStack.decrementCount(1);
            if (dragState.draggedItemStack.isEmpty()) {
                dragState.clear();
            }
            return true;
        } else if (targetSlot.canStackWith(dragState.draggedItemStack) &&
                   targetSlot.getCount() < targetSlot.getMaxStackSize()) {
            targetSlot.incrementCount(1);
            dragState.draggedItemStack.decrementCount(1);
            if (dragState.draggedItemStack.isEmpty()) {
                dragState.clear();
            }
            return true;
        }
        return false;
    }
}