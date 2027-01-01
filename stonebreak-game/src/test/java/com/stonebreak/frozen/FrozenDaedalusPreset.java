package com.stonebreak.frozen;

import com.stonebreak.world.generation.HeightCurveVersion;

/**
 * The Java this was until 2026-12-31, before libstonebreak did it (#480): what the parity tests hold the C++ to. Never edit.
 */
public enum FrozenDaedalusPreset {
    /**
     * 60 m blocks (today's world). v2 sea (round 2, sweep vs 16 real coasts): shallows 4 m per block to ~-24 m,
     * shelf 6 to ~-300 m, deep ocean 32 (v1: 48): coastal seas 5 / 12 / 20 / 38 blocks deep at 0-0.5 / 0.5-2 / 2-5 /
     * 5-15 km, 6.7 % of the coastal sea under 3 blocks, 38 % block-flat (v1: 62 %); trench -9.7 km at y -275.
     */
    ONE_TO_FOUR(60.0, new double[]{48.0, 16.0, 24.0, 38.0}, FrozenDaedalusSea.scaled(1.0, 32.0)),
    /**
     * 30 m blocks (the terrain model's native pixels); rates halved, same exaggeration. v2 sea: half of 1:4's
     * shallows and shelf rates; deep ocean 32 so the deepest trench (-9.7 km) lands at y -312 (24 would put it on
     * the -384 floor; 40 left the far sea block-flat).
     */
    ONE_TO_TWO(30.0, new double[]{24.0, 8.0, 12.0, 19.0}, FrozenDaedalusSea.scaled(0.5, 32.0)),
    /**
     * 15 m blocks (EXPERIMENTAL, 2026-11-19): DaedalusTGM-Exp draws them with its SR-15 node (30 m pixels -&gt; 15 m).
     * Height curve = the user's CAP decision (2026-11-18), not less exaggeration: 1:4's exaggeration (a quarter of
     * its rates: lowland 4, midland ramp to ~6) holds up to ~2 km; above it the rate climbs smoothly (highland
     * blend +-1 km around 2.6 km) to 32 m per block, so the model's soft-capped summits (&lt; 5150 m) end at
     * y ~631 under the build limit (3 km: y ~563, 4 km: y ~595). v2 sea: a quarter of 1:4's shallows and shelf
     * rates (1 / 1.5 m per block), deep ocean 48, so the deepest trench (-9.7 km) lands at y -277 (Challenger
     * -10.9 km at -302). Standard worlds use the v1 rates (ocean 12) with the same knots.
     */
    ONE_TO_ONE(15.0, new double[]{12.0, 4.0, 6.85, 32.0}, FrozenDaedalusSea.scaled(0.25, 48.0),
            new double[]{600.0, 2600.0, 60.0, 150.0, 1000.0});

    private static final double[] KNOTS = {600.0, 2000.0, 60.0, 150.0, 300.0};
    private final double horizontalMetresPerBlock;
    private final double[] curveRates;
    private final FrozenDaedalusSea seaV2;
    /** The preset's own knots, or null for the shared {@link #KNOTS}. */
    private final double[] knots;

    FrozenDaedalusPreset(double horizontalMetresPerBlock, double[] curveRates, FrozenDaedalusSea seaV2) {
        this(horizontalMetresPerBlock, curveRates, seaV2, null);
    }

    FrozenDaedalusPreset(double horizontalMetresPerBlock, double[] curveRates, FrozenDaedalusSea seaV2, double[] knots) {
        this.horizontalMetresPerBlock = horizontalMetresPerBlock;
        this.curveRates = curveRates;
        this.seaV2 = seaV2;
        this.knots = knots;
    }

    public double horizontalMetresPerBlock() {
        return horizontalMetresPerBlock;
    }

    /** v1 rates (ocean, lowland, midland, highland): the Standard generator's curve. */
    public double[] curveRates() {
        return curveRates.clone();
    }

    /** v1 knots (lowland top, highland base, shore / midland / highland blend half-widths). */
    public double[] curveKnots() {
        return knots != null ? knots.clone() : KNOTS.clone();
    }

    /** This preset's v2 sea bands. */
    public FrozenDaedalusSea seaV2() {
        return seaV2;
    }

    /** The height curve of a DaedalusTGM-Exp world at this scale created with {@code version} (null = current). */
    public FrozenDaedalusCurve heightCurve(HeightCurveVersion version) {
        HeightCurveVersion v = HeightCurveVersion.orCurrent(version);
        FrozenDaedalusSea sea = seaV2;
        if (v == HeightCurveVersion.V1) {
            return new FrozenDaedalusCurve(v, curveRates.clone(), curveKnots(), 0.0, sea.shelfBaseM(),
                    sea.shelfBlendM(), 0.0, sea.shallowBaseM(), sea.shallowBlendM());
        }
        double[] rates = curveRates.clone();
        rates[0] = sea.deepMetresPerBlock();
        double[] k = curveKnots();
        k[2] = sea.shoreBlendM();
        return new FrozenDaedalusCurve(v, rates, k, sea.shelfMetresPerBlock(), sea.shelfBaseM(), sea.shelfBlendM(),
                sea.shallowMetresPerBlock(), sea.shallowBaseM(), sea.shallowBlendM());
    }
}
