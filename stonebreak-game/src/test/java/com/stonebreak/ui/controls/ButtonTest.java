package com.stonebreak.ui.controls;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** A press runs a button's action, unless it is disabled. */
class ButtonTest {

    @Test
    void aPressFiresTheAction() {
        AtomicInteger fired = new AtomicInteger();
        Button button = new Button("Play");
        button.click(); // nothing to do yet
        button.setOnClick(fired::incrementAndGet);

        button.click();

        assertEquals(1, fired.get());
    }

    @Test
    void aDisabledButtonNeverFires() {
        AtomicInteger fired = new AtomicInteger();
        Button button = new Button("Play");
        button.setOnClick(fired::incrementAndGet);
        button.setEnabled(false);

        button.click();

        assertEquals(0, fired.get());
    }
}
