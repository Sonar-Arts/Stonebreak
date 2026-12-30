package com.stonebreak.ui.controls;

import java.util.function.Consumer;

/** A value on a track between two ends, with its label. */
public final class Slider implements Control {

    private final float min;
    private final float max;
    private String label;
    private float value;
    private boolean dragging;
    private Consumer<Float> onChange;
    private final boolean showPercent;

    /** @param showPercent the label is followed by ": NN%"; false for labels that carry their own value */
    public Slider(String label, float min, float max, float initial, boolean showPercent) {
        this.label = label;
        this.min = min;
        this.max = max;
        this.value = clamp(initial);
        this.showPercent = showPercent;
    }

    public void setOnChange(Consumer<Float> consumer) { this.onChange = consumer; }
    public void setLabel(String label) { this.label = label; }

    public String displayLabel() {
        return showPercent ? String.format("%s: %d%%", label, Math.round(normalized() * 100f)) : label;
    }

    public float value() { return value; }

    public void setValue(float v) {
        float clamped = clamp(v);
        if (clamped != value) {
            value = clamped;
            if (onChange != null) onChange.accept(value);
        }
    }

    public void adjustValue(float step) { setValue(value + step); }

    /** Where on the track it is, 0..1. */
    public float normalized() {
        return max == min ? 0f : (value - min) / (max - min);
    }

    public boolean isDragging() { return dragging; }
    public void stopDragging() { dragging = false; }

    /** A press at {@code fraction} of the track (0 = left end): starts a drag there. */
    public void beginDragAt(float fraction) {
        dragging = true;
        dragTo(fraction);
    }

    /** Continues a drag at {@code fraction} of the track; no-op unless dragging. */
    public void dragTo(float fraction) {
        if (dragging) setValue(min + Math.max(0f, Math.min(1f, fraction)) * (max - min));
    }

    private float clamp(float v) { return Math.max(min, Math.min(max, v)); }
}
