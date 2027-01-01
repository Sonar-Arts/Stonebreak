package com.stonebreak.world.weather;

import com.stonebreak.abi.WeatherAbi;
import com.stonebreak.abi.WeatherAbi.sbg_cloud_type;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * The kinds of cloud the {@link CloudField} produces. Each type is a vertical
 * profile plus optics; the field picks one per column from its wetness. The values are libstonebreak's ({@code sbg_cloud_types}); the GPU gets
 * them as uniforms (see {@code CloudUniforms}).
 *
 * <p>The ordinal is the type id the shaders index by; append new types at the end.</p>
 */
public enum CloudType {
    CUMULUS, STRATUS, NIMBOSTRATUS, CUMULONIMBUS;

    /** Lowest block a cloud of this type occupies; a multiple of {@link CloudField#VOXEL}. */
    public final int baseY;
    /** Tallest a full-density column of this type grows above {@link #baseY}. */
    public final int maxHeight;
    /** Extinction per block at full density: a ray crossing {@code d} blocks keeps {@code exp(-sigma * density * d)} of the light behind it. */
    public final float sigma;
    /** Reflectance in [0, 1]; storm clouds are dark from every side. */
    public final float albedo;
    /** Rain or snow a full-density, fully grown column of this type drops, 0..1. */
    public final float rain;
    public final boolean precipitates;
    public final boolean storm;

    private static final class Table {
        static final MemorySegment ALL = all();

        private static MemorySegment all() {
            MemorySegment pointer = Arena.ofAuto().allocate(ValueLayout.ADDRESS);
            int count = WeatherAbi.sbg_cloud_types(pointer);
            return pointer.get(ValueLayout.ADDRESS, 0).reinterpret(sbg_cloud_type.BYTES * count);
        }
    }

    CloudType() {
        MemorySegment me = Table.ALL.asSlice(sbg_cloud_type.BYTES * ordinal(), sbg_cloud_type.BYTES);
        baseY = sbg_cloud_type.get_base_y(me);
        maxHeight = sbg_cloud_type.get_max_height(me);
        sigma = sbg_cloud_type.get_sigma(me);
        albedo = sbg_cloud_type.get_albedo(me);
        rain = sbg_cloud_type.get_rain(me);
        precipitates = rain > 0f;
        storm = sbg_cloud_type.get_storm(me) != 0;
    }

    private static final CloudType[] VALUES = values();

    /** Wetness below this is stratus. */
    public static final float STRATUS_MAX_WETNESS = WeatherAbi.SBG_CLOUD_STRATUS_BELOW;
    /** Wetness at or above this rains. */
    public static final float NIMBOSTRATUS_MIN_WETNESS = WeatherAbi.SBG_CLOUD_RAIN_FROM;
    /** Wetness at or above this storms. */
    public static final float CUMULONIMBUS_MIN_WETNESS = WeatherAbi.SBG_CLOUD_STORM_FROM;
    /** Wetness to each side of those over which one type fades into the next. */
    public static final float TYPE_BLEND = WeatherAbi.SBG_CLOUD_TYPE_BLEND;

    /** The type with this id; null for -1, a clear sky's. */
    static CloudType byId(int id) {
        return id < 0 ? null : VALUES[id];
    }

    /** Lowest base of any type: the bottom of the cloud slab. */
    public static int slabBottom() {
        return WeatherAbi.sbg_cloud_slab_bottom();
    }

    /** Highest possible top of any type: the top of the cloud slab. */
    public static int slabTop() {
        return WeatherAbi.sbg_cloud_slab_top();
    }
}
