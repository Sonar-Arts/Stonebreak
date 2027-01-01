package com.stonebreak.ui.masonry;

import com.openmason.engine.ui.masonry.MasonryEnvironment;
import com.openmason.engine.ui.masonry.MasonryUI;
import com.openmason.engine.ui.paint.Font;

/**
 * What the game's own HUD widgets share: where they are, at which scale, and whether they are hovered
 * or selected. Menus are documents and have none of these.
 */
public abstract class MWidget {

    protected float x, y, width, height;
    protected boolean hovered;
    protected boolean selected;

    /**
     * When true this widget renders its text at {@code baseSize * uiScale} so
     * labels track the surrounding scaled geometry. Opt-in (default false) so
     * widgets on screens that are not scale-aware keep their fixed text size.
     */
    protected boolean scaleText = false;

    public MWidget scaleText(boolean v) { this.scaleText = v; return this; }

    /**
     * Explicit scale for this widget's text and internal metrics; 0 = not set. Takes precedence over
     * {@link #scaleText}. For UI that lays itself out at its own scale (a HUD that grows with the
     * window, a panel capped to fit) instead of the global UI scale; it also keeps the widget free
     * of the Settings singleton, so it renders identically in headless tests.
     */
    protected float explicitScale = 0f;

    public MWidget scale(float scale) { this.explicitScale = Math.max(0f, scale); return this; }

    /** Scale to apply to this widget's text/offsets: the explicit one, else the UI scale, else 1. */
    protected float textScale() {
        if (explicitScale > 0f) return explicitScale;
        return scaleText ? MasonryEnvironment.uiScale() : 1f;
    }

    /** Fetches a font at {@code baseSize} times {@link #textScale()}. */
    protected Font fontFor(MasonryUI ui, float baseSize) {
        if (explicitScale > 0f) return ui.fonts().get(baseSize, explicitScale);
        return scaleText ? ui.fonts().getScaled(baseSize) : ui.fonts().get(baseSize);
    }

    public MWidget position(float x, float y) {
        this.x = x;
        this.y = y;
        return this;
    }

    public MWidget size(float width, float height) {
        this.width = width;
        this.height = height;
        return this;
    }

    public MWidget bounds(float x, float y, float width, float height) {
        return position(x, y).size(width, height);
    }

    public void setHovered(boolean v) { this.hovered = v; }

    public boolean isSelected() { return selected; }
    public void setSelected(boolean v) { this.selected = v; }

    public abstract void render(MasonryUI ui);
}
