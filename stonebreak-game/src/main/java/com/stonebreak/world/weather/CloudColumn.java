package com.stonebreak.world.weather;

import com.stonebreak.abi.WeatherAbi;
import com.stonebreak.abi.WeatherAbi.sbg_cloud_column;

import java.lang.foreign.MemorySegment;

/**
 * The cloud over one column, resolved for the current weather: how dense it
 * is, what type it is and the block range it fills.
 *
 * @param density in [0, 1]; 0 means clear sky
 * @param type    null when clear
 * @param baseY   first block of cloud (inclusive)
 * @param topY    block above the last block of cloud (exclusive)
 * @param build   0..1: how far the column has grown toward its type's full height
 * @param wet     wetness with the weather bias applied (what picked the type)
 */
public record CloudColumn(float density, CloudType type, int baseY, int topY, float build, float wet) {

    /** Share of a fully grown column's rain that the smallest cloud drops. */
    public static final float SMALL_CLOUD_RAIN = WeatherAbi.SBG_CLOUD_SMALL_RAIN;

    /** No cloud. */
    public static final CloudColumn CLEAR = new CloudColumn(0f, null, 0, 0, 0f, 0f);

    /** From a {@code sbg_cloud_column}. */
    static CloudColumn of(MemorySegment c) {
        return new CloudColumn(sbg_cloud_column.get_density(c), CloudType.byId(sbg_cloud_column.get_type(c)), sbg_cloud_column.get_base_y(c),
                sbg_cloud_column.get_top_y(c), sbg_cloud_column.get_build(c), sbg_cloud_column.get_wet(c));
    }

    public boolean isClear() {
        return density <= 0f;
    }

    /** Rain or snow falling from this column, in [0, 1]. */
    public float precipitation() {
        return WeatherAbi.sbg_cloud_rain(density, build, wet);
    }
}
