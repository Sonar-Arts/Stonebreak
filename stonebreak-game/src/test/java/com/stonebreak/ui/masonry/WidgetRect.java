package com.stonebreak.ui.masonry;

/** Where a widget was put: only tests ask. Not a test class. */
public final class WidgetRect {

    private WidgetRect() {
    }

    /** {@code {x, y, width, height}} */
    public static float[] of(MWidget w) {
        return new float[]{w.x, w.y, w.width, w.height};
    }
}
