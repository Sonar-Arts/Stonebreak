package com.stonebreak.ui.masonry;

import com.openmason.engine.ui.masonry.MStyle;
import com.openmason.engine.ui.masonry.MasonryUI;
import com.openmason.engine.ui.paint.Canvas;
import com.openmason.engine.ui.paint.Looks;

/**
 * Small rounded pill with a short text — status chips, a mode tag.
 *
 * <p>Defaults to the accent-gold fill with dark text so it pops against the
 * stone surfaces. {@link #preferredWidth} sizes the pill to its text
 * and never lets it get narrower than it is tall, so one-character badges
 * stay perfect circles.
 */
public class MBadge extends MWidget {

    private static final int DEFAULT_TEXT = 0xFF2B2317;

    private final String text;
    private int fillColor = MStyle.TEXT_ACCENT;
    private int textColor = DEFAULT_TEXT;
    private float fontSize = 12f;
    private boolean outlined;
    private int outlineColor;
    private String trailing = "";
    private int dotColor;

    public MBadge(String text) {
        this.text = text != null ? text : "";
    }

    // ─────────────────────────────────────────────── Fluent config

    public MBadge fillColor(int c) { this.fillColor = c; return this; }
    public MBadge textColor(int c) { this.textColor = c; return this; }
    public MBadge fontSize(float v) { this.fontSize = v; return this; }

    /**
     * Status-chip look: a dark fill, a 1px outline and shadowed label in
     * {@code color}, instead of the solid pill. For chips that sit on HUD frames, where a row of
     * solid gold pills would shout.
     */
    public MBadge outlined(int color) { this.outlined = true; this.outlineColor = color; return this; }

    /** A second, dimmer text after the label: a timer ("12s"), a count. Null/empty = none. */
    public MBadge trailing(String value) { this.trailing = value != null ? value : ""; return this; }

    /** Small leading status dot; a fully transparent colour (0) = none. */
    public MBadge dot(int color) { this.dotColor = color; return this; }

    public String text() { return text; }
    public String trailing() { return trailing; }

    // Covariant returns keep fluent chains typed as MBadge.
    @Override public MBadge scale(float scale) { super.scale(scale); return this; }
    @Override public MBadge size(float w, float h) { super.size(w, h); return this; }
    @Override public MBadge bounds(float x, float y, float w, float h) {
        super.bounds(x, y, w, h); return this;
    }

    /**
     * Intrinsic pill width for the current text at the current height —
     * text plus side padding, floored at the height (circular minimum).
     */
    public float preferredWidth(MasonryUI ui) {
        return Looks.badgeWidth(fontFor(ui, fontSize), look(), text, trailing);
    }

    @Override
    public void render(MasonryUI ui) {
        Canvas canvas = ui.canvas();
        if (canvas != null) Looks.badge(canvas, fontFor(ui, fontSize), look(), text, trailing);
    }

    private Looks.Badge look() {
        return new Looks.Badge(x, y, width, height, textScale(), fontSize, fillColor, textColor, outlined, outlineColor, dotColor);
    }
}
