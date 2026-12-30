package com.stonebreak.ui.controls;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The dropdown's open/select/close protocol: picking an item commits exactly that one and closes the list, and the
 * change callback fires only when the selection actually changes. Where a press lands is the document's.
 */
class ChoiceTest {

    private final AtomicInteger changes = new AtomicInteger();

    private Choice choice() {
        Choice c = new Choice("Quality", new String[] {"Low", "Medium", "High"});
        c.setOnSelectionChanged(changes::incrementAndGet);
        return c;
    }

    @Test
    void theHeaderTogglesTheList() {
        Choice choice = choice();
        assertFalse(choice.isOpen());

        choice.toggle();
        assertTrue(choice.isOpen());
        choice.toggle();
        assertFalse(choice.isOpen());
    }

    @Test
    void pickingAnItemCommitsItAndCloses() {
        Choice choice = choice();
        choice.toggle();

        choice.selectItem(1);

        assertEquals(1, choice.selectedIndex());
        assertEquals("Medium", choice.selectedItem());
        assertFalse(choice.isOpen());
        assertEquals(1, changes.get());
    }

    @Test
    void reSelectingTheCurrentItemClosesWithoutFiring() {
        Choice choice = choice();
        choice.toggle();

        choice.selectItem(0);

        assertFalse(choice.isOpen());
        assertEquals(0, changes.get(), "no change means no settings write");
    }

    @Test
    void keyboardNudgesClampAtTheEndsAndFirePerStep() {
        Choice choice = choice();

        choice.adjustSelection(-1);
        assertEquals(0, choice.selectedIndex(), "already at the top — no wrap");
        assertEquals(0, changes.get());

        choice.adjustSelection(1);
        choice.adjustSelection(1);
        choice.adjustSelection(1);
        assertEquals(2, choice.selectedIndex(), "clamped at the bottom");
        assertEquals(2, changes.get(), "two real moves, two callbacks");
    }
}
