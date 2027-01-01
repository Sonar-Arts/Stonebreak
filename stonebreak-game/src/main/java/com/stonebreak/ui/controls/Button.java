package com.stonebreak.ui.controls;

/** A button: its text, whether it can be pressed, and what a press does. */
public sealed class Button implements Control permits TaggedButton, Choice {

    private String text;
    private boolean enabled = true;
    private Runnable onClick;

    public Button(String text) {
        this.text = text;
    }

    public String text() { return text; }
    public void setText(String value) { this.text = value; }

    public boolean enabled() { return enabled; }
    public void setEnabled(boolean v) { this.enabled = v; }

    public void setOnClick(Runnable action) { this.onClick = action; }

    /** Presses it; a disabled button takes the press and does nothing. */
    public void click() {
        if (enabled && onClick != null) onClick.run();
    }
}
