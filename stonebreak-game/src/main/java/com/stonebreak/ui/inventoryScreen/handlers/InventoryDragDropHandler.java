package com.stonebreak.ui.inventoryScreen.handlers;

import com.stonebreak.core.Game;
import com.stonebreak.items.Inventory;
import com.stonebreak.items.ItemStack;
import com.stonebreak.player.Player;
import com.stonebreak.ui.inventoryScreen.core.InventoryLayoutCalculator;
import org.joml.Vector2f;

public class InventoryDragDropHandler {

    public enum DragSource { NONE, HOTBAR, MAIN_INVENTORY, EQUIPMENT }

    public static class DragState {
        public ItemStack draggedItemStack;
        public int draggedItemOriginalSlotIndex = -1;
        public DragSource dragSource = DragSource.NONE;

        public boolean isDragging() {
            return draggedItemStack != null && !draggedItemStack.isEmpty();
        }

        public void clear() {
            draggedItemStack = null;
            draggedItemOriginalSlotIndex = -1;
            dragSource = DragSource.NONE;
        }
    }

    /**
     * Places the held stack against {@code layout}, the one the screen hit-tests its clicks against.
     * A stack that lands on no slot is dropped into the world when the pointer is {@code outsidePanel},
     * and otherwise goes back to where it came from. Every outcome also emits the matching atomic
     * {@code ContainerActionC2S} through {@code sink} (issue #334; null = no session semantics).
     */
    public static boolean placeDraggedItem(DragState dragState, Inventory inventory, Vector2f mousePos,
                                         InventoryLayoutCalculator.InventoryLayout layout,
                                         boolean outsidePanel, SlotActionSink sink) {
        if (!dragState.isDragging()) return false;

        boolean placed = tryPlaceInMainInventory(dragState, inventory, layout, mousePos.x, mousePos.y, sink)
                || tryPlaceInHotbar(dragState, inventory, layout, mousePos.x, mousePos.y, sink)
                || tryPlaceInEquipment(dragState, inventory, layout, mousePos.x, mousePos.y, sink);

        // Handle placement results. A placement that leaves something on the cursor (a
        // partial merge's remainder, a swap's displaced stack whose origin is occupied)
        // keeps it there — exactly what the server's MERGE / SWAP leave carried (#334).
        if (!placed && dragState.isDragging()) {
            if (outsidePanel) {
                tossCarried(dragState, sink);
            } else {
                tryReturnToOriginalSlot(dragState, inventory, sink);
            }
        }

        // Final cleanup
        if (!dragState.isDragging()) {
            dragState.clear();
        }

        return placed;
    }

    private static boolean tryPlaceInMainInventory(DragState dragState, Inventory inventory,
                                                 InventoryLayoutCalculator.InventoryLayout layout,
                                                 float mouseX, float mouseY, SlotActionSink sink) {
        for (int i = 0; i < Inventory.MAIN_INVENTORY_SIZE; i++) {
            final int slotIndex = i; // Make effectively final for lambda
            int row = slotIndex / Inventory.MAIN_INVENTORY_COLS;
            int col = slotIndex % Inventory.MAIN_INVENTORY_COLS;
            int slotX = layout.inventorySectionStartX + InventoryLayoutCalculator.getSlotPadding() +
                       col * (InventoryLayoutCalculator.getSlotSize() + InventoryLayoutCalculator.getSlotPadding());
            int slotY = layout.mainInvContentStartY + InventoryLayoutCalculator.getSlotPadding() +
                       row * (InventoryLayoutCalculator.getSlotSize() + InventoryLayoutCalculator.getSlotPadding());

            if (isMouseOverSlot(mouseX, mouseY, slotX, slotY)) {
                ItemStack target = inventory.getMainInventorySlot(slotIndex);
                // Action + drag origin are captured BEFORE the placement mutates the drag
                // state (a swap clears it), so the server replays the same swap-back (#334).
                byte action = placementAction(dragState, target);
                byte originRegion = originRegionOf(dragState, sink); // swap origins: player slots only
                byte originSlot = originSlotOf(dragState);
                boolean placed = handleSlotPlacement(dragState, target,
                        (stack) -> inventory.setMainInventorySlot(slotIndex, stack),
                        inventory);
                if (placed && sink != null) {
                    sink.send(com.stonebreak.network.packet.player.ContainerActionC2S.Region.PLAYER_MAIN,
                            (byte) slotIndex, originRegion, originSlot, action, false);
                }
                return placed;
            }
        }
        return false;
    }

    private static boolean tryPlaceInHotbar(DragState dragState, Inventory inventory,
                                          InventoryLayoutCalculator.InventoryLayout layout,
                                          float mouseX, float mouseY, SlotActionSink sink) {
        for (int i = 0; i < Inventory.HOTBAR_SIZE; i++) {
            final int slotIndex = i; // Make effectively final for lambda
            int col = slotIndex % Inventory.MAIN_INVENTORY_COLS;
            int slotX = layout.inventorySectionStartX + InventoryLayoutCalculator.getSlotPadding() +
                       col * (InventoryLayoutCalculator.getSlotSize() + InventoryLayoutCalculator.getSlotPadding());
            int slotY = layout.hotbarRowY;

            if (isMouseOverSlot(mouseX, mouseY, slotX, slotY)) {
                ItemStack target = inventory.getHotbarSlot(slotIndex);
                byte action = placementAction(dragState, target);
                byte originRegion = originRegionOf(dragState, sink);
                byte originSlot = originSlotOf(dragState);
                boolean placed = handleSlotPlacement(dragState, target,
                        (stack) -> inventory.setHotbarSlot(slotIndex, stack),
                        inventory);
                if (placed && sink != null) {
                    sink.send(com.stonebreak.network.packet.player.ContainerActionC2S.Region.PLAYER_HOTBAR,
                            (byte) slotIndex, originRegion, originSlot, action, false);
                }
                return placed;
            }
        }
        return false;
    }

    /** A worn slot takes only what {@code EquipmentSlot.accepts}: the server refuses anything else. */
    private static boolean tryPlaceInEquipment(DragState dragState, Inventory inventory,
                                               InventoryLayoutCalculator.InventoryLayout layout,
                                               float mouseX, float mouseY, SlotActionSink sink) {
        Inventory.EquipmentSlot slot = InventoryLayoutCalculator.equipmentSlotAt(mouseX, mouseY, layout);
        if (slot == null || !slot.accepts(dragState.draggedItemStack.getItem())) {
            return false;
        }
        ItemStack target = inventory.getEquipment(slot);
        byte action = placementAction(dragState, target);
        byte originRegion = originRegionOf(dragState, sink);
        byte originSlot = originSlotOf(dragState);
        boolean placed = handleSlotPlacement(dragState, target, stack -> inventory.setEquipment(slot, stack), inventory);
        if (placed && sink != null) {
            sink.send(com.stonebreak.network.packet.player.ContainerActionC2S.Region.EQUIPMENT,
                    (byte) slot.ordinal(), originRegion, originSlot, action, false);
        }
        return placed;
    }

    /**
     * One placement of the carried stack onto {@code targetStack}, with the server's rules
     * (issue #334): an empty slot takes all (PUT_ALL); a stackable one takes what fits and
     * the remainder STAYS carried (MERGE — a full slot is no placement at all); anything
     * else swaps ({@link #swapIntoSlot}). Returns false when nothing was placed.
     */
    static boolean handleSlotPlacement(DragState dragState, ItemStack targetStack,
                                       java.util.function.Consumer<ItemStack> slotSetter,
                                       Inventory inventory) {
        if (targetStack.isEmpty()) {
            slotSetter.accept(dragState.draggedItemStack);
            dragState.draggedItemStack = null;
            return true;
        } else if (sameKind(targetStack, dragState.draggedItemStack)) {
            // Same item + state: merge what fits. A FULL same-kind slot is no placement
            // (the server refuses both MERGE and SWAP there) — nothing moves or is sent.
            int canAdd = targetStack.getMaxStackSize() - targetStack.getCount();
            int toAdd = Math.min(canAdd, dragState.draggedItemStack.getCount());
            if (toAdd <= 0) {
                return false;
            }
            targetStack.incrementCount(toAdd);
            dragState.draggedItemStack.decrementCount(toAdd);
            if (dragState.draggedItemStack.isEmpty()) {
                dragState.draggedItemStack = null;
            }
            return true;
        }
        swapIntoSlot(dragState, targetStack, slotSetter, inventory);
        return true;
    }

    /**
     * The server's SWAP (issue #334): the carried stack goes into the slot; the displaced
     * stack goes to the drag's ORIGIN slot when that is an EMPTY hotbar/main slot (checked
     * after the target is written, as the server does), otherwise — an occupied origin, a
     * equipment/furnace/output-sourced drag (the server only knows player origins) — it stays
     * carried.
     */
    public static void swapIntoSlot(DragState dragState, ItemStack targetStack,
                                    java.util.function.Consumer<ItemStack> slotSetter,
                                    Inventory inventory) {
        ItemStack displaced = targetStack.copy();
        slotSetter.accept(dragState.draggedItemStack.copy());
        dragState.draggedItemStack = displaced;
        if (placeIntoEmptyOrigin(dragState, inventory)) {
            dragState.clear();
        }
    }

    /** Puts the whole carried stack into its origin slot iff that slot is empty. */
    private static boolean placeIntoEmptyOrigin(DragState dragState, Inventory inventory) {
        int idx = dragState.draggedItemOriginalSlotIndex;
        switch (dragState.dragSource) {
            case HOTBAR -> {
                if (idx >= 0 && idx < Inventory.HOTBAR_SIZE && inventory.getHotbarSlot(idx).isEmpty()) {
                    inventory.setHotbarSlot(idx, dragState.draggedItemStack);
                    return true;
                }
            }
            case MAIN_INVENTORY -> {
                if (idx >= 0 && idx < Inventory.MAIN_INVENTORY_SIZE && inventory.getMainInventorySlot(idx).isEmpty()) {
                    inventory.setMainInventorySlot(idx, dragState.draggedItemStack);
                    return true;
                }
            }
            default -> { }
        }
        return false;
    }

    /**
     * Throws the whole carried stack into the world. With a replaying sink the server owns
     * the carried stack, so the toss ships as DROP_CARRIED (DropItemC2S would debit the 36
     * slots, not the server cursor); in local-only play it drops locally (issue #334).
     */
    public static void tossCarried(DragState dragState, SlotActionSink sink) {
        if (!dragState.isDragging()) {
            dragState.clear();
            return;
        }
        if (sink != null && sink.live()) {
            short n = (short) dragState.draggedItemStack.getCount();
            dragState.clear();
            sink.sendWithCount(com.stonebreak.network.packet.player.ContainerActionC2S.Action.DROP_CARRIED, n);
        } else {
            dropEntireStackIntoWorld(dragState);
        }
    }

    /**
     * Return-to-origin with a server sink (issue #334; null = none): the local return is the
     * prediction; the server replays it as PUT_ALL (empty origin) or MERGE (stackable origin)
     * against the replica's carried stack. Sent only when the return moved something, so the
     * action always matches the local outcome.
     */
    public static void tryReturnToOriginalSlot(DragState dragState, Inventory inventory, SlotActionSink sink) {
        byte originRegion = dragState.isDragging() && dragState.dragSource == DragSource.EQUIPMENT
                ? com.stonebreak.network.packet.player.ContainerActionC2S.Region.EQUIPMENT
                : originRegionOf(dragState, sink);
        byte originSlot = originSlotOf(dragState);
        ItemStack originStack = originStackOf(dragState, inventory);
        int before = dragState.isDragging() ? dragState.draggedItemStack.getCount() : 0;
        byte action = (originStack == null || originStack.isEmpty())
                ? com.stonebreak.network.packet.player.ContainerActionC2S.Action.PUT_ALL
                : com.stonebreak.network.packet.player.ContainerActionC2S.Action.MERGE;
        returnToOriginalSlot(dragState, inventory);
        int after = dragState.isDragging() ? dragState.draggedItemStack.getCount() : 0;
        if (sink != null && originRegion != com.stonebreak.network.packet.player.ContainerActionC2S.Region.NONE
                && after < before) {
            sink.send(originRegion, originSlot, action);
        }
    }

    /** The stack currently in the drag's origin slot, or null when it has none. */
    private static ItemStack originStackOf(DragState dragState, Inventory inventory) {
        int idx = dragState.draggedItemOriginalSlotIndex;
        return switch (dragState.dragSource) {
            case HOTBAR -> idx >= 0 && idx < Inventory.HOTBAR_SIZE ? inventory.getHotbarSlot(idx) : null;
            case MAIN_INVENTORY -> idx >= 0 && idx < Inventory.MAIN_INVENTORY_SIZE
                    ? inventory.getMainInventorySlot(idx) : null;
            case EQUIPMENT -> { // after a swap the cursor may hold something that slot does not take
                Inventory.EquipmentSlot slot = Inventory.EquipmentSlot.at(idx);
                yield slot == null || !dragState.isDragging() || !slot.accepts(dragState.draggedItemStack.getItem())
                        ? null : inventory.getEquipment(slot);
            }
            case NONE -> null;
        };
    }

    private static void returnToOriginalSlot(DragState dragState, Inventory inventory) {
        if (!dragState.isDragging()) {
            if (dragState.draggedItemStack != null) dragState.draggedItemStack = null;
            dragState.dragSource = DragSource.NONE;
            return;
        }
        // No origin (e.g. a stack adopted from the server's cursor by a sync): it stays
        // on the cursor. Nulling it here deleted it from the prediction while the server
        // still carried it; the close's DEPOSIT_CARRIED hands it back (issue #334).
        ItemStack origin = originStackOf(dragState, inventory);
        if (origin == null) {
            return;
        }
        int idx = dragState.draggedItemOriginalSlotIndex;
        java.util.function.Consumer<ItemStack> setter = switch (dragState.dragSource) {
            case HOTBAR -> stack -> inventory.setHotbarSlot(idx, stack);
            case MAIN_INVENTORY -> stack -> inventory.setMainInventorySlot(idx, stack);
            case EQUIPMENT -> stack -> inventory.setEquipment(Inventory.EquipmentSlot.at(idx), stack);
            case NONE -> stack -> { };
        };
        if (tryStackOrPlace(dragState, origin, setter)) {
            dragState.clear();
        }
    }

    private static boolean tryStackOrPlace(DragState dragState, ItemStack targetSlot,
                                         java.util.function.Consumer<ItemStack> slotSetter) {
        if (targetSlot.isEmpty()) {
            slotSetter.accept(dragState.draggedItemStack);
            dragState.draggedItemStack = null;
            return true;
        } else if (targetSlot.canStackWith(dragState.draggedItemStack)) {
            int canAdd = targetSlot.getMaxStackSize() - targetSlot.getCount();
            int toAdd = Math.min(canAdd, dragState.draggedItemStack.getCount());
            targetSlot.incrementCount(toAdd);
            dragState.draggedItemStack.decrementCount(toAdd);
            if (dragState.draggedItemStack.isEmpty()) {
                dragState.draggedItemStack = null;
                return true;
            }
        }
        return false;
    }

    public static void dropEntireStackIntoWorld(DragState dragState) {
        if (!dragState.isDragging()) {
            dragState.clear();
            return;
        }

        worldDrop.accept(dragState.draggedItemStack.copy());
        dragState.clear();
    }

    /** Where a dropped stack goes: in front of the local player (nowhere without one). */
    private static java.util.function.Consumer<ItemStack> worldDrop = InventoryDragDropHandler::dropFromPlayer;

    private static void dropFromPlayer(ItemStack stack) {
        Player player = Game.getPlayer();
        if (player != null) {
            com.stonebreak.util.DropUtil.dropItemFromPlayer(player, stack);
        }
    }

    /**
     * Sends every stack the container screens drop into the world to {@code sink} until the returned
     * handle is closed (interaction tests count them instead of losing them). Main thread only.
     */
    public static AutoCloseable redirectWorldDrops(java.util.function.Consumer<ItemStack> sink) {
        java.util.function.Consumer<ItemStack> previous = worldDrop;
        worldDrop = sink;
        return () -> worldDrop = previous;
    }

    /**
     * The atomic action a placement onto {@code target} maps to (issue #334): a same-kind
     * target (type + state, full or not) is a MERGE, never a SWAP — a full one is no
     * placement at all, and callers send nothing then.
     */
    public static byte placementAction(DragState dragState, ItemStack target) {
        if (target == null || target.isEmpty()) {
            return com.stonebreak.network.packet.player.ContainerActionC2S.Action.PUT_ALL;
        }
        return sameKind(target, dragState.draggedItemStack)
                ? com.stonebreak.network.packet.player.ContainerActionC2S.Action.MERGE
                : com.stonebreak.network.packet.player.ContainerActionC2S.Action.SWAP;
    }

    /**
     * Same item AND same state ({@link ItemStack#statesMatch}) — the server's "not a different
     * item" test for SWAP. Unlike {@link ItemStack#canStackWith} it ignores room, so a full
     * same-kind slot is still "same kind" (no swap), while a water bucket and an empty
     * bucket are different kinds (they swap).
     */
    public static boolean sameKind(ItemStack a, ItemStack b) {
        return a != null && b != null && !a.isEmpty() && !b.isEmpty()
                && a.getItem().isSameType(b.getItem())
                && ItemStack.statesMatch(a.getItem(), a.getState(), b.getState());
    }

    /** The player slots' region the carried stack came from (for the server's swap-back), or NONE. */
    public static byte originRegionOf(DragState dragState, SlotActionSink sink) {
        if (sink == null || !dragState.isDragging()) {
            return com.stonebreak.network.packet.player.ContainerActionC2S.Region.NONE;
        }
        return switch (dragState.dragSource) {
            case HOTBAR -> com.stonebreak.network.packet.player.ContainerActionC2S.Region.PLAYER_HOTBAR;
            case MAIN_INVENTORY -> com.stonebreak.network.packet.player.ContainerActionC2S.Region.PLAYER_MAIN;
            case EQUIPMENT, NONE -> com.stonebreak.network.packet.player.ContainerActionC2S.Region.NONE;
        };
    }

    /** The index of the slot the carried stack came from, or -1. */
    public static byte originSlotOf(DragState dragState) {
        if (!dragState.isDragging()) {
            return -1;
        }
        return switch (dragState.dragSource) {
            case HOTBAR, MAIN_INVENTORY, EQUIPMENT -> (byte) dragState.draggedItemOriginalSlotIndex;
            case NONE -> -1;
        };
    }

    private static boolean isMouseOverSlot(float mouseX, float mouseY, int slotX, int slotY) {
        return mouseX >= slotX && mouseX <= slotX + InventoryLayoutCalculator.getSlotSize() &&
               mouseY >= slotY && mouseY <= slotY + InventoryLayoutCalculator.getSlotSize();
    }
}
