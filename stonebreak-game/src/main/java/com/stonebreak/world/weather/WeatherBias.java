package com.stonebreak.world.weather;

import com.stonebreak.abi.Scratch;
import com.stonebreak.abi.WeatherAbi.sbg_bias;

import java.lang.foreign.MemorySegment;

/**
 * Offsets the weather applies to the raw cloud noise at a place: the regional
 * weather, {@link WeatherZone}s and the terrain's own effect all add up to one.
 *
 * @param coverage in [-1, 1]: -1 clears the sky, 1 overcasts it
 * @param wetness  added to each column's wetness noise, pushing types toward rain and storm
 * @param inversion in [0, 1]: how strong a lid of warm air caps the low clouds ({@link Inversion})
 * @param instability in [0, 1]: how readily warm air rises, the character of the day
 */
public record WeatherBias(float coverage, float wetness, float inversion, float instability) {

    /** A bias on an ordinary day, neither stable nor unstable. */
    public WeatherBias(float coverage, float wetness, float inversion) {
        this(coverage, wetness, inversion, 0.5f);
    }

    /** From a {@code sbg_bias}. */
    static WeatherBias of(MemorySegment b) {
        return new WeatherBias(sbg_bias.get_coverage(b), sbg_bias.get_wetness(b), sbg_bias.get_inversion(b), sbg_bias.get_instability(b));
    }

    /** A {@code sbg_bias}. */
    MemorySegment in(Scratch s) {
        return s.floats(coverage, wetness, inversion, instability);
    }
}
