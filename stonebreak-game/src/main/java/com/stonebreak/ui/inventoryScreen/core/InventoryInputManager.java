package com.stonebreak.ui.inventoryScreen.core;

import com.stonebreak.input.InputHandler;
import com.stonebreak.items.Inventory;
import com.stonebreak.items.ItemStack;
import com.stonebreak.ui.inventoryScreen.handlers.ContainerSlotInput;
import com.stonebreak.ui.inventoryScreen.handlers.InventoryDragDropHandler;
import com.stonebreak.ui.inventoryScreen.handlers.PointerFrame;
import org.joml.Vector2f;
import org.lwjgl.glfw.GLFW;

/**
 * The inventory screen's slot rules. The screen's buttons and tabs are the document's own: they reach
 * {@link #sort} as a host action, never through a pointer frame.
 */
public class InventoryInputManager implements ContainerSlotInput {

    private final InputHandler inputHandler;
    private final Inventory inventory;
    private final InventorySlotManager slotManager;
    private final InventoryDragDropHandler.DragState dragState;

    // Screen dimensions (updated each frame for drag release)
    protected int lastScreenWidth, lastScreenHeight;

    // Pointer of the frame being handled
    private float pointerX, pointerY;

    // Double-click gather (#352): a second press, within the window, on the slot the held stack
    // was just picked up from. Every other press clears it, so only a pick-up arms the gather.
    private static final long DOUBLE_CLICK_THRESHOLD_MS = 350L;
    private java.util.function.LongSupplier clock = System::currentTimeMillis;
    private long pickUpTimeMs = 0L;
    private String pickUpSlot;

    // Right-click drag state
    private final java.util.Set<Integer> rightDragVisitedSlots = new java.util.HashSet<>();

    public InventoryInputManager(InputHandler inputHandler,
                                Inventory inventory,
                                InventorySlotManager slotManager) {
        this.inputHandler = inputHandler;
        this.inventory = inventory;
        this.slotManager = slotManager;
        this.dragState = new InventoryDragDropHandler.DragState();
    }

    /**
     * One frame of pointer input, synthesized at a slot by the screen's document (#289,
     * {@link ContainerSlotInput}): every rule below runs from it.
     */
    @Override
    public final void handlePointer(PointerFrame pointer, int screenWidth, int screenHeight) {
        InventoryLayoutCalculator.InventoryLayout layout = layoutFor(screenWidth, screenHeight);

        float mouseX = pointer.x();
        float mouseY = pointer.y();
        this.pointerX = mouseX;
        this.pointerY = mouseY;
        this.lastScreenWidth = screenWidth;
        this.lastScreenHeight = screenHeight;
        boolean shiftDown = pointer.shift();

        boolean leftMouseButtonPressed = pointer.leftPressed();
        boolean rightMouseButtonPressed = pointer.rightPressed();
        boolean rightMouseButtonDown = pointer.rightDown();

        if (pointer.middlePressed() || rightMouseButtonPressed) {
            pickUpSlot = null; // not a pick-up: the next left press never gathers
        }

        if (pointer.middlePressed()) {
            // Never sorts mid-drag (handleSort guards). The sort ships as SORT like the Sort
            // button's — a local-only sort would be undone by the next sync (#334).
            handleSort();
            consumePress(GLFW.GLFW_MOUSE_BUTTON_MIDDLE);
            return;
        }

        if (leftMouseButtonPressed) {
            handleLeftClick(mouseX, mouseY, shiftDown, layout);
        } else if (rightMouseButtonDown && dragState.isDragging()) {
            handleRightDrag(mouseX, mouseY, layout);
        } else if (rightMouseButtonPressed) {
            handleRightClick(mouseX, mouseY, layout);
        } else {
            handleDragRelease(screenWidth, screenHeight);
        }

        if (!rightMouseButtonDown) {
            clearRightDrag();
        }
    }

    @Override
    public float[] slotOrigin(String slot, int screenWidth, int screenHeight) {
        if ("outside".equals(slot)) {
            return new float[]{OUTSIDE, OUTSIDE};
        }
        if ("panel".equals(slot)) {
            // just inside the slot panel's top-left corner, which no slot, button or tab covers
            InventoryLayoutCalculator.InventoryLayout layout = layoutFor(screenWidth, screenHeight);
            float half = slotSize() / 2f;
            return new float[]{layout.panelStartX + 1 - half, layout.panelStartY + 1 - half};
        }
        int[] o = slotManager.slotOrigin(slot, layoutFor(screenWidth, screenHeight));
        return o == null ? null : new float[]{o[0], o[1]};
    }

    @Override
    public float slotSize() {
        return InventoryLayoutCalculator.getSlotSize();
    }

    /** Where the pointer of the frame being handled is. */
    protected Vector2f pointerPosition() {
        return new Vector2f(pointerX, pointerY);
    }

    /**
     * The slot layout this screen's clicks are hit-tested against — the same layout its document
     * draws. The inventory screen uses the centre column of its three-column layout.
     */
    protected InventoryLayoutCalculator.InventoryLayout layoutFor(int screenWidth, int screenHeight) {
        return InventoryLayoutCalculator.calculateThreeColumnLayout(screenWidth, screenHeight).center;
    }

    /** Marks the real button press handled, so nothing else acts on it this frame. */
    private final void consumePress(int button) {
        if (inputHandler != null) {
            inputHandler.consumeMouseButtonPress(button);
        }
    }

    protected void handleLeftClick(float mouseX, float mouseY, boolean shiftDown,
                                  InventoryLayoutCalculator.InventoryLayout layout) {
        String slot = slotManager.slotAt(mouseX, mouseY, layout);
        boolean doubleClick = isDoubleClick(slot);
        pickUpSlot = null;
        if (shiftDown) {
            handleShiftClickTransfer(mouseX, mouseY, layout);
            consumePress(GLFW.GLFW_MOUSE_BUTTON_LEFT);
            return;
        }

        // If dragging, check for double-click gather before placing.
        if (dragState.draggedItemStack != null && !dragState.draggedItemStack.isEmpty()) {
            if (doubleClick) {
                handleDoubleClickGather();
                recordPickUp(slot);
                consumePress(GLFW.GLFW_MOUSE_BUTTON_LEFT);
                return;
            }
            placeDraggedItem(layout);
            consumePress(GLFW.GLFW_MOUSE_BUTTON_LEFT);
            return;
        }

        if (dragState.draggedItemStack == null) {
            // Try to pick up item
            if (tryPickUpItem(mouseX, mouseY, layout)) {
                recordPickUp(slot);
                consumePress(GLFW.GLFW_MOUSE_BUTTON_LEFT);
            }
        }
    }

    protected void handleRightClick(float mouseX, float mouseY,
                                   InventoryLayoutCalculator.InventoryLayout layout) {
        // Single right-click just drops one item when dragging (old behavior)
        if (dragState.draggedItemStack != null && !dragState.draggedItemStack.isEmpty()) {
            boolean placedOne = tryHandleRightClickDropSingle(mouseX, mouseY, layout);
            if (placedOne) {
                consumePress(GLFW.GLFW_MOUSE_BUTTON_RIGHT);
            }
        }
    }

    protected void handleDragRelease(int screenWidth, int screenHeight) {
        if (dragState.draggedItemStack == null || dragState.draggedItemStack.isEmpty()) {
            clearDraggedItemState();
        }
        // Otherwise: dragging in progress — wait for the second left-click (handled in handleLeftClick)
    }

    /** The Sort button's rule (never mid-drag), for UI documents (#289). */
    @Override
    public boolean sort() {
        handleSort();
        return true;
    }

    private void handleSort() {
        if (dragState.isDragging()) return; // never mid-drag: it would re-populate the drag's source slot
        inventory.sortInventory();
        slotManager.actions.send(com.stonebreak.network.packet.player.ContainerActionC2S.Action.SORT);
    }

    private boolean tryPickUpItem(float mouseX, float mouseY,
                              InventoryLayoutCalculator.InventoryLayout layout) {
        // Try main inventory slots
        if (slotManager.tryPickUpFromMainInventory(mouseX, mouseY, layout, dragState)) return true;

        // Try hotbar slots
        if (slotManager.tryPickUpFromHotbar(mouseX, mouseY, layout, dragState)) return true;

        return slotManager.tryPickUpFromEquipment(mouseX, mouseY, layout, dragState);
    }

    private void handleShiftClickTransfer(float mouseX, float mouseY,
                                         InventoryLayoutCalculator.InventoryLayout layout) {
        if (slotManager.tryShiftClickEquipment(mouseX, mouseY, layout)) return;

        // Check main inventory -> hotbar transfer
        if (slotManager.tryShiftClickMainInventoryToHotbar(mouseX, mouseY, layout)) return;

        // Check hotbar -> main inventory transfer
        if (slotManager.tryShiftClickHotbarToMainInventory(mouseX, mouseY, layout)) return;
    }

    private boolean tryHandleRightClickDropSingle(float mouseX, float mouseY,
                                                 InventoryLayoutCalculator.InventoryLayout layout) {
        if (dragState.draggedItemStack == null || dragState.draggedItemStack.isEmpty()) {
            return false;
        }

        // Try main inventory slots
        if (slotManager.tryDropOneToMainInventory(mouseX, mouseY, layout, dragState)) return true;

        // Try hotbar slots
        if (slotManager.tryDropOneToHotbar(mouseX, mouseY, layout, dragState)) return true;

        return slotManager.tryDropOneToEquipment(mouseX, mouseY, layout, dragState);
    }

    /**
     * Whether a press on {@code slot} gathers: it is the slot the held stack was just picked up
     * from, within the window. Same slot only (#352): a distance radius misread a click on the next
     * slot as a double-click once the slot pitch dropped below it at small UI scales.
     */
    private boolean isDoubleClick(String slot) {
        return slot != null && slot.equals(pickUpSlot)
            && clock.getAsLong() - pickUpTimeMs <= DOUBLE_CLICK_THRESHOLD_MS;
    }

    private void recordPickUp(String slot) {
        pickUpTimeMs = clock.getAsLong();
        pickUpSlot = slot;
    }

    /** Test seam: the clock the double-click window is measured on, in milliseconds. */
    void useClock(java.util.function.LongSupplier clock) {
        this.clock = clock;
    }

    private void handleDoubleClickGather() {
        slotManager.gatherMatchingItemsToStack(dragState);
    }

    private void handleRightDrag(float mouseX, float mouseY,
                                 InventoryLayoutCalculator.InventoryLayout layout) {
        slotManager.tryRightDragDepositToSlot(mouseX, mouseY, layout, dragState, rightDragVisitedSlots);
    }

    private void clearRightDrag() {
        rightDragVisitedSlots.clear();
    }

    /**
     * Places (or swaps/stacks) the held stack into the slot under the cursor, falling back to
     * its original slot or a world drop.
     */
    protected void placeDraggedItem(InventoryLayoutCalculator.InventoryLayout layout) {
        Vector2f mousePos = pointerPosition();
        InventoryDragDropHandler.placeDraggedItem(dragState, inventory, mousePos, layout,
                isOutsidePanel(mousePos.x, mousePos.y, lastScreenWidth, lastScreenHeight), slotManager.actions);
    }

    /**
     * Whether a point is beyond everything the inventory screen draws: all three columns and the
     * tab strip above them. Only there does a stack that landed on no slot go into the world; on
     * the side columns or a tab it goes back where it came from.
     */
    protected boolean isOutsidePanel(float x, float y, int screenWidth, int screenHeight) {
        InventoryLayoutCalculator.InventoryLayout3Col l =
            InventoryLayoutCalculator.calculateThreeColumnLayout(screenWidth, screenHeight);
        int top = com.stonebreak.ui.TabStripLayout.tabY(l.panelStartY);
        return x < l.panelStartX || x > l.panelStartX + l.totalPanelWidth
            || y < top || y > l.panelStartY + l.totalPanelHeight;
    }

    private void clearDraggedItemState() {
        dragState.clear();
    }

    public InventoryDragDropHandler.DragState getDragState() {
        return dragState;
    }

    /** The slot manager owning the region bindings + action sink (issue #334). */
    public InventorySlotManager getSlotManager() {
        return slotManager;
    }

    /**
     * The close return of the carried stack: to its original slot, else into the inventory, else the
     * world. Every local step is mirrored by the matching action (issue #334): the return to the
     * origin slot as PUT_ALL/MERGE, the rest as DEPOSIT_CARRIED.
     */
    @Override
    public void handleCloseWithDraggedItems() {
        if (!dragState.isDragging()) {
            return;
        }
        InventoryDragDropHandler.tryReturnToOriginalSlot(dragState, inventory, slotManager.actions);
        if (dragState.isDragging()) {
            // addItem fills partially before reporting failure, so drop only the remainder
            // (dropping the whole stack after a partial add duplicated the difference).
            ItemStack held = dragState.draggedItemStack;
            held.setCount(held.getCount() - inventory.addItemAndReturnCount(held));
            // The SERVER deposits the carried stack into the replica and drops whatever
            // does not fit at the player (issue #334); the local add above is the
            // prediction only. With a live session the client must NOT also drop the
            // remainder — DropItemC2S debits the 36 slots, not the server cursor, so it
            // would consume unrelated stock. Without a session the local drop is the
            // only one (issue #307: closing a screen never destroys items).
            sendCloseReturnOps();
            if (!held.isEmpty() && !com.stonebreak.network.MultiplayerSession.isClient()) {
                InventoryDragDropHandler.dropEntireStackIntoWorld(dragState);
            }
        }
        clearDraggedItemState();
    }

    /**
     * Returns the SERVER's copy of the cursor on close (issue #334): it may still hold a stack the
     * prediction thinks is placed. Harmless when it is empty; no-op without a live session.
     */
    public void sendCloseReturnOps() {
        slotManager.actions.send(com.stonebreak.network.packet.player.ContainerActionC2S.Action.DEPOSIT_CARRIED);
    }
}
