package com.stonebreak.ui.masonry;

import com.openmason.engine.ui.masonry.MStyle;
import com.openmason.engine.ui.masonry.MasonryUI;
import com.openmason.engine.ui.paint.Canvas;
import com.openmason.engine.ui.paint.Looks;

/** A stone button of a widget the game paints itself ({@link MResultCard}), which also decides what is pressed. */
public class MButton extends MWidget {

    private final String text;
    private boolean enabled = true;
    private float fontSize = MStyle.FONT_BUTTON;
    private Runnable onClick;

    public MButton(String text) {
        this.text = text;
    }

    public MButton onClick(Runnable action) { this.onClick = action; return this; }
    public MButton enabled(boolean v) { this.enabled = v; return this; }
    public MButton fontSize(float v) { this.fontSize = v; return this; }

    public boolean enabled() { return enabled; }
    public Runnable getOnClick() { return onClick; }

    @Override public MButton bounds(float x, float y, float width, float height) {
        super.bounds(x, y, width, height); return this;
    }

    /** Runs the callback of an enabled button. */
    public void click() {
        if (enabled && onClick != null) onClick.run();
    }

    @Override
    public void render(MasonryUI ui) {
        Canvas canvas = ui.canvas();
        if (canvas == null) return;
        Looks.ButtonState state = !enabled ? Looks.ButtonState.DISABLED
                : hovered || selected ? Looks.ButtonState.LIT : Looks.ButtonState.NORMAL;
        Looks.button(canvas, fontFor(ui, fontSize), x, y, width, height, textScale(), state, text);
    }
}
