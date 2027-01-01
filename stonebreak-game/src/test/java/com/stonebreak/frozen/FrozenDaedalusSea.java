package com.stonebreak.frozen;

import com.stonebreak.world.generation.HeightCurveVersion;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit.
 */
public record FrozenDaedalusSea(double shallowMetresPerBlock, double shallowBaseM, double shallowBlendM,
                         double shelfMetresPerBlock, double shelfBaseM, double shelfBlendM,
                         double deepMetresPerBlock, double shoreBlendM) {
    /** 1:4's sea bands with the shallows and shelf rates times {@code rateScale} (1:2 = 0.5, 1:1 = 0.25) and its own
     *  deep-ocean rate (chosen per preset for trench headroom above the column floor). */
    public static FrozenDaedalusSea scaled(double rateScale, double deepMetresPerBlock) {
        return new FrozenDaedalusSea(4.0 * rateScale, -24.0, 12.0, 6.0 * rateScale, -300.0, 150.0, deepMetresPerBlock,
                10.0);
    }
}
