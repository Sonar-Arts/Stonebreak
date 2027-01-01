package com.stonebreak.ui.fidelity;

import com.openmason.engine.ui.data.UiValue;
import com.openmason.engine.ui.runtime.UiElement;
import com.openmason.engine.ui.runtime.Wire;

/** What tests ask of an element beyond what a game needs. Not a test class. */
public final class Elements {

    private Elements() {
    }

    /** A number of its own computed style. */
    public static double number(UiElement el, String property, double fallback) {
        return el.style(property) instanceof UiValue.Num n ? n.value() : fallback;
    }

    /** A word of its own computed style. */
    public static String keyword(UiElement el, String property, String fallback) {
        return el.style(property) instanceof UiValue.Str s ? s.value() : fallback;
    }

    /** {@code display: none} on the element itself; {@link UiElement#isCollapsed} counts its ancestors too. */
    public static boolean collapsed(UiElement el) {
        return "none".equals(keyword(el, "display", "flex"));
    }

    /** The text a label shows, its message formatted. */
    public static String label(UiElement el) {
        return Wire.text(el.owner().call("label_text", el.handle()));
    }

    public static boolean isScrollContainer(UiElement el) {
        return Wire.flag(fact(el, "scrolls"));
    }

    public static float maxScrollY(UiElement el) {
        return Wire.real(Wire.item(fact(el, "scroll"), 3));
    }

    private static UiValue fact(UiElement el, String name) {
        return el.owner().call("fact", el.handle(), UiValue.of(name));
    }
}
