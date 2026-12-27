package com.stonebreak.ui.inventoryScreen.core;

import com.stonebreak.items.Inventory;
import com.stonebreak.ui.HotbarScreen;

/**
 * Controller responsible for coordinating inventory UI operations.
 * Follows Single Responsibility Principle by handling only coordination logic.
 */
public class InventoryController {

    private final HotbarScreen hotbarScreen;
    private final InventoryInputManager inputManager;

    private boolean visible;

    public InventoryController(Inventory inventory,
                              InventoryInputManager inputManager) {
        this.inputManager = inputManager;
        this.hotbarScreen = new HotbarScreen(inventory);
        this.visible = false;
    }

    public void toggleVisibility() {
        if (this.visible) {
            returnHeldItemsToPlayer();
        }
        this.visible = !this.visible;
    }

    /**
     * Hands back the stack on the cursor when the screen closes; what the inventory cannot take is
     * dropped at the player's feet (issue #307). Safe to call when nothing is held. The SERVER's copy
     * of the cursor is returned the same way, whatever this side thinks it holds (issue #334).
     */
    public void returnHeldItemsToPlayer() {
        inputManager.handleCloseWithDraggedItems();
        inputManager.sendCloseReturnOps();
    }

    public boolean isVisible() {
        return visible;
    }

    public void setVisible(boolean visible) {
        this.visible = visible;
    }

    public void update(float deltaTime) {
        hotbarScreen.update(deltaTime);
    }

    public HotbarScreen getHotbarScreen() {
        return hotbarScreen;
    }

    public void displayHotbarItemTooltip(com.stonebreak.blocks.BlockType blockType) {
        hotbarScreen.displayItemTooltip((com.stonebreak.items.Item) blockType);
    }

    public void displayHotbarItemTooltip(com.stonebreak.items.ItemStack itemStack) {
        hotbarScreen.displayItemTooltip(itemStack);
    }

    protected InventoryInputManager getInputManager() {
        return inputManager;
    }
}