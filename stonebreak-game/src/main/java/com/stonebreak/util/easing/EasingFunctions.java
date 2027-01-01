package com.stonebreak.util.easing;

import com.stonebreak.abi.OptionsAbi;

/** How far along something is at a time of 0 to 1: libstonebreak's curves ({@code sbg_ease}). */
public final class EasingFunctions {

    private EasingFunctions() {}

    public static float apply(float t, EasingType type) {
        return OptionsAbi.sbg_ease(type.ordinal(), t);
    }
}
