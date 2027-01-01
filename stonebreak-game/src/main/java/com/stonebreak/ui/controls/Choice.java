package com.stonebreak.ui.controls;

/** A dropdown: a button with a list of items, one of them selected, that is open or not. */
public final class Choice extends Button {

    private String[] items;
    private int selectedIndex;
    private boolean open;
    private Runnable onSelectionChanged;

    public Choice(String text, String[] items) {
        super(text);
        this.items = items;
    }

    public String[] items() { return items; }

    public void setItems(String[] items) {
        this.items = items;
        if (selectedIndex >= items.length) selectedIndex = 0;
    }

    public int selectedIndex() { return selectedIndex; }

    /** An index outside the list changes nothing. */
    public void setSelectedIndex(int index) {
        if (index >= 0 && index < items.length) this.selectedIndex = index;
    }

    public String selectedItem() { return items.length == 0 ? null : items[selectedIndex]; }

    public boolean isOpen() { return open; }
    public void close() { open = false; }
    public void toggle() { open = !open; }

    /** Runs when the player selects another item, not for {@link #setSelectedIndex}. */
    public void setOnSelectionChanged(Runnable r) { this.onSelectionChanged = r; }

    /** The player picks an item of the open list, which closes it. */
    public void selectItem(int index) {
        if (index < 0 || index >= items.length) return;
        select(index);
        close();
    }

    /** Moves the selection by {@code direction} (-1 or +1) while the list is open; each step counts as a pick. */
    public void adjustSelection(int direction) {
        if (items.length > 0) select(Math.max(0, Math.min(items.length - 1, selectedIndex + direction)));
    }

    private void select(int index) {
        if (index == selectedIndex) return;
        selectedIndex = index;
        if (onSelectionChanged != null) onSelectionChanged.run();
    }
}
