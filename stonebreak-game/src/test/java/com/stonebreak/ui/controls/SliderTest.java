package com.stonebreak.ui.controls;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The slider's interaction contract: a grab jumps the value to the point of the press, drags clamp at the rails, and
 * the change callback fires once per real change — settings write straight through it, so a spurious fire is a
 * spurious config write.
 */
class SliderTest {

    private static Slider slider() {
        return new Slider("Volume", 0f, 100f, 50f, true);
    }

    @Test
    void aGrabJumpsTheValueToTheClickPoint() {
        Slider slider = slider();

        slider.beginDragAt(0.75f);

        assertTrue(slider.isDragging());
        assertEquals(75f, slider.value(), 1e-4f, "three quarters along the rail");
    }

    @Test
    void dragsTrackThePointerAndClampAtTheRails() {
        Slider slider = slider();
        slider.beginDragAt(0.5f);

        slider.dragTo(0f);
        assertEquals(0f, slider.value(), 1e-4f);
        slider.dragTo(2.5f); // way past the right rail
        assertEquals(100f, slider.value(), 1e-4f, "the knob never leaves the track");
        slider.dragTo(-2.5f);
        assertEquals(0f, slider.value(), 1e-4f);
    }

    @Test
    void aReleasedSliderIgnoresThePointer() {
        Slider slider = slider();
        slider.beginDragAt(0.5f);
        slider.stopDragging();

        slider.dragTo(1f);

        assertEquals(50f, slider.value(), 1e-4f, "drag after release must not move the value");
    }

    @Test
    void theCallbackFiresOncePerRealChangeOnly() {
        List<Float> changes = new ArrayList<>();
        Slider slider = slider();
        slider.setOnChange(changes::add);

        slider.setValue(75f);
        slider.setValue(75f);     // no-op — settings must not be rewritten
        slider.setValue(200f);    // clamps to 100
        slider.setValue(150f);    // clamps to 100 again — still no change

        assertEquals(List.of(75f, 100f), changes);
    }

    @Test
    void keyboardNudgesClampLikeDrags() {
        Slider slider = slider();

        slider.adjustValue(60f);
        assertEquals(100f, slider.value(), 1e-4f);
        slider.adjustValue(-250f);
        assertEquals(0f, slider.value(), 1e-4f);
    }

    @Test
    void normalizedIsSafeOnADegenerateRange() {
        Slider slider = new Slider("x", 5f, 5f, 5f, true);

        assertEquals(0f, slider.normalized(), 1e-4f, "a zero-width range must not divide by zero");
    }
}
