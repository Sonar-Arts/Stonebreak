/* Stonebreak's weather - C ABI, used by the game through FFM (com.stonebreak.world.weather.NativeWeather). In
 * libstonebreak_worldgen beside the generator; it shares nothing with it but the noise.
 *
 * An sbw_weather is one world's clouds: a pure function of the seed, a position, the weather clock, the hour and the land
 * underneath, so the server sends only the clock, the mode and the zones. The client also keeps the weather around its camera on a map
 * (sbw_weather_update), which its picture, rain and sound are taken from; the server asks column by column.
 * A handle belongs to one thread. */
#pragma once

#include "stonebreak/worldgen.h"

#ifdef __cplusplus
extern "C" {
#endif

typedef struct sbw_weather sbw_weather;

/* mode: 0 clear, 1 cloudy, 2 rain, 3 storm, 4 auto (WeatherMode's ordinals). */
typedef struct sbw_weather_zone {
    double x, z;
    float radius;
    int32_t mode;
} sbw_weather_zone;

/* A supercell that a player called up: where it stood in the world at its birth. */
typedef struct sbw_weather_summon {
    double born, x, z;
    int64_t seed;
} sbw_weather_summon;

/* The weather the server sets. */
typedef struct sbw_weather_state {
    double seconds;
    const sbw_weather_zone* zones;
    int32_t zone_count;
    int32_t mode;
    float day;                  /* the hour: 0 at dawn .. 0.25 noon .. 0.5 dusk .. 1 */
    int32_t summon_count;
    const sbw_weather_summon* summons;
} sbw_weather_state;

/* The low cloud over a world column; cover 0 = none. */
typedef struct sbw_cloud_column {
    float cover;        /* 0..1 */
    float base, top;    /* blocks */
    float rain;         /* rain or snow falling, 0..1 */
    float storm;        /* 0..1 */
} sbw_cloud_column;

typedef struct sbw_lightning_strike {
    double seconds, x, z;
    int64_t seed;
} sbw_lightning_strike;

/* What the game must know of the clouds' layout. The shaders have it from cloud_column.glsl, as this library does. */
typedef struct sbw_weather_layout {
    double wind_x, wind_z;      /* blocks a second */
    double epoch_seconds;
    float slab_bottom, slab_top;  /* all cloud lies between... */
    float low_top;              /* ...and what rains lies under this */
    float rain_base;            /* what rain falls from (a storm's base is the slab's bottom) */
    float lean_x, lean_z;       /* blocks a cloud leans downwind per block of height */
    float cell;                 /* blocks per cell of the pattern map */
    int32_t map_cells;          /* its cells a side */
    int32_t weather_size;       /* texels a side of the weather map */
    int32_t land_cell;          /* blocks a side of a cell of land */
    float calm_top;             /* all cloud but a supercell's lies under this */
} sbw_weather_layout;

SBW_API void sbw_weather_get_layout(sbw_weather_layout* out);

SBW_API sbw_weather* sbw_weather_create(int64_t seed);
SBW_API void sbw_weather_destroy(sbw_weather* w);

/* Dev: holds the inversion (the sea of clouds) at `strength` 0..1 everywhere; NaN leaves it to the weather. */
SBW_API void sbw_weather_force_inversion(sbw_weather* w, float strength);

/* What the ground gives the air over one cell of land, each -1 .. 1 about meadow's 0: `heat` ice .. desert, `moisture`
 * desert .. sea; `swing` 0..1: how far the day heats it. Land that was never set counts as meadow. */
SBW_API void sbw_weather_set_land(sbw_weather* w, int32_t cell_x, int32_t cell_z, float heat, float moisture, float swing);

/* Advances the weather map by `dt` seconds around a world column; `snap` != 0 fills it at once. Returns its version, which
 * goes up when it is worth uploading again. */
SBW_API int32_t sbw_weather_update(sbw_weather* w, const sbw_weather_state* state, double x, double z, float dt, int32_t snap);
/* The map as two pictures of weather_size^2 texels of 4 floats, z-major: (lift, wet, deck, instability) and (base, grow,
 * mid, high) of CloudLocal (cloud_column.glsl). `span` takes two heights between which all its low cloud lies. */
SBW_API void sbw_weather_texels(const sbw_weather* w, float* first, float* second, float* span);

/* The cloud over a column with the ground at `ground`, at the weather time `seconds`: under the map's weather
 * (state NULL), or under `state`'s where the column is outside any map. */
SBW_API void sbw_weather_column(const sbw_weather* w, const sbw_weather_state* state, double x, double z, double seconds,
                                float ground, sbw_cloud_column* out);

/* The storms within `range` blocks of a world column, the
 * supercells first and then the nearest: SBW_STORM_FLOATS each of at most `cap`, as
 * cloud_storm.glsl takes them (StormBody), their places relative to the column. Returns how many. */
#define SBW_STORM_FLOATS 60
SBW_API int32_t sbw_weather_storms(const sbw_weather* w, const sbw_weather_state* state, double x, double z, double range,
                                   float* out, int32_t cap);

/* How dark a supercell's dry base makes the air below it over a column, 0..1, under the map's weather. */
SBW_API float sbw_weather_gloom(const sbw_weather* w, double x, double z);

/* Lightning with from <= seconds < to within `range` blocks, under the map's weather. Returns how many of at most `cap`. */
SBW_API int32_t sbw_weather_strikes(const sbw_weather* w, double from, double to, double x, double z, double range,
                                    sbw_lightning_strike* out, int32_t cap);

/* The pattern map (RGBA8 cells) of an epoch: `prepare` works out a square of it on a thread, `fill` writes cells. */
SBW_API void sbw_weather_prepare_pattern(sbw_weather* w, int64_t epoch, int64_t x, int64_t z, int32_t size);
SBW_API void sbw_weather_fill_pattern(sbw_weather* w, int64_t epoch, int64_t x, int64_t z, int32_t width, int32_t height,
                                      uint32_t* out);

/* Sunlight on the clouds by height: `count` RGB colours from slab_bottom to slab_top. Returns whether the sun still
 * lights the highest cloud (otherwise all are black). */
SBW_API int32_t sbw_weather_sunlight(float sun_y, float aerosol, float strength, int32_t count, float* rgb);

#ifdef __cplusplus
}
#endif
