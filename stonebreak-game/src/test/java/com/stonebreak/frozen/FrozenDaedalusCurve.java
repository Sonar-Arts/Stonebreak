package com.stonebreak.frozen;

import com.stonebreak.world.generation.HeightCurveVersion;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit.
 */
public record FrozenDaedalusCurve(HeightCurveVersion version, double[] rates, double[] knots,
                              double shelfMetresPerBlock, double shelfBaseM, double shelfBlendM,
                              double shallowMetresPerBlock, double shallowBaseM, double shallowBlendM) {
    public FrozenDaedalusCurve {
        rates = rates.clone();
        knots = knots.clone();
    }

    @Override
    public double[] rates() {
        return rates.clone();
    }

    @Override
    public double[] knots() {
        return knots.clone();
    }
}
