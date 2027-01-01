/* The weather and the sky's clock of a world (#480).
 *
 *   The clock       day and time, and what of the sky gameplay asks: daylight, the Shade's fog, the moon's name. The sun's and the moon's paths are
 *                   the engine's (mason/atmosphere.h); the values they run on are here.
 *   The clouds      a pure function of the seed, a place and the weather clock, so a server sends the clock and the mode and never a cloud. The
 *                   renderer, rain, sound and lightning all ask it.
 *   The weather     clock, mode and zones. The server's is the truth; a client's runs on by itself and follows.
 *   The map         the weather around a camera, which eases into a new one.
 *   The relief      the ground as the clouds meet it, worked out tile by tile on a thread of the host's.
 *
 * The clouds are also drawn from this on the GPU: shaders/clouds/cloud_field.glsl does the same arithmetic with the same numbers, which it gets as
 * uniforms. Whoever changes one changes the other. All numbers that start with SBG_CLOUD, SBG_INVERSION, SBG_FLOW are such uniforms.
 *
 * THREADS. sbg_clouds never changes and may be asked from any thread. sbg_clock has one writer, and any thread may read its time. sbg_weather and
 * sbg_relief may be used from any thread. A sbg_weather_map belongs to one.
 *
 * "World" positions are blocks; "cloud space" is the world minus how far the wind has carried the clouds. */
#pragma once

#include "stonebreak/content.h"

#ifdef __cplusplus
extern "C" {
#endif

/* ---- The clock --------------------------------------------------------------------------------------------------------------------------- */

enum {
    SBG_TICKS_PER_DAY = 24000,
    SBG_TICKS_PER_HOUR = 1000,
    SBG_DAWN = 0, /* 6:00 */
    SBG_SUNRISE = 1000,
    SBG_NOON = 6000,
    SBG_SUNSET = 11000,
    SBG_DUSK = 12000, /* 18:00 */
    SBG_MIDNIGHT = 18000,
    SBG_MOON_DAYS = 8 /* from one new moon to the next. Really 29.53; short, so that players see it turn */
};

/* Seconds a day takes: 40 minutes, 20 of them daylight. The one knob for the length of the day. */
#define SBG_DAY_SECONDS 2400.0f
#define SBG_MAX_DAY 1000000000
/* The last tick of that day. Absolute time is day * SBG_TICKS_PER_DAY + tick. */
#define SBG_MAX_TICKS 24000000023999LL
#define SBG_MAX_TIME_SPEED 1000.0f

/* Degrees north the sky is seen from. The sun keeps the equinox path: due east, 90 - latitude up in the south (+Z), due west. It meets the horizon
 * at a slant, so twilight is longer than under an overhead sun. */
#define SBG_LATITUDE 40.0f
/* How much the sky slows at sunrise and sunset and speeds up at noon and midnight to make up for it: its rate is 1 - D on the horizon and 1 + D at
 * noon and midnight, and those four stay on their ticks. At 0.4 the sun sinks 0.069 degrees a second at the horizon, so civil twilight takes about
 * 85 s of a day; an overhead sun without this crossed it in 25. */
#define SBG_TWILIGHT_DILATION 0.4f

/* Ambient light with the sun on the horizon, and with the sun at its lowest. */
#define SBG_HORIZON_AMBIENT 0.3f
#define SBG_MIDNIGHT_AMBIENT 0.15f

typedef struct sbg_celestial { /* field by field a matm_celestial_settings */
    int64_t max_day;
    int32_t ticks_per_day;
    float day_seconds;
    float latitude;
    float declination;
    float twilight_dilation;
    float max_speed;
    double moon_days;
    double moon_epoch; /* each night is centred on one phase: day d's midnight is phase d / SBG_MOON_DAYS */
} sbg_celestial;
SBG_API void sbg_celestial_get(sbg_celestial* out);

typedef struct sbg_sky_key { /* field by field a matm_track_key */
    float x;
    float value[3];
    int32_t ease;
} sbg_sky_key;
/* Ambient light by the sun's elevation, for the engine's sky model. Returns how many keys. */
SBG_API int32_t sbg_ambient_curve(const sbg_sky_key** out);
/* The same at one elevation, in degrees. */
SBG_API float sbg_ambient(float elevation);

typedef struct sbg_clock sbg_clock;
/* NULL when `ticks` is no valid time. */
SBG_API sbg_clock* sbg_clock_create(int64_t ticks);
SBG_API void sbg_clock_destroy(sbg_clock* clock);
SBG_API int64_t sbg_clock_ticks(const sbg_clock* clock); /* absolute */
/* A fraction of a tick is carried to the next call. Refused: a negative or endless step, and one past the last tick. */
SBG_API int32_t sbg_clock_advance(sbg_clock* clock, float seconds);
SBG_API int32_t sbg_clock_set(sbg_clock* clock, int64_t ticks);
SBG_API int32_t sbg_clock_set_time_of_day(sbg_clock* clock, int64_t tick); /* wrapped into the day it is */
/* Towards the server's time: a large error at once, a small one by a tenth with every call, so that the sky never jumps. The day is the server's. */
SBG_API int32_t sbg_clock_follow(sbg_clock* clock, int64_t server_ticks);
SBG_API float sbg_clock_speed(const sbg_clock* clock);
SBG_API int32_t sbg_clock_set_speed(sbg_clock* clock, float speed);
SBG_API int32_t sbg_clock_frozen(const sbg_clock* clock);
SBG_API int32_t sbg_clock_freeze(sbg_clock* clock, int32_t frozen);

SBG_API int32_t sbg_ticks_valid(int64_t ticks);
SBG_API int32_t sbg_time_speed_valid(float speed);
SBG_API int32_t sbg_ticks_day(int64_t ticks); /* whether the sun is up */
/* "12:30 PM". Text result. */
SBG_API int32_t sbg_ticks_text(int64_t ticks, char* out, int32_t cap);
/* The tick of a day at hour:minute of 24. A minute is 16 2/3 ticks and the fraction rounds up, so that sbg_ticks_text shows the same minute back.
 * SBG_ERROR when there is no such time. */
SBG_API int64_t sbg_ticks_at(int32_t hour, int32_t minute);

/* "Waxing Gibbous" and the like for a phase, 0 .. 1 from new moon to new moon. Text result. */
SBG_API int32_t sbg_moon_name(float phase, char* out, int32_t cap);

/* How formed the Shade's night fog is, 0 .. 1, by the height of the sun (the sine of its elevation): it starts to form at the first height and is
 * whole at the second. The client draws it, and the server's mobs and spawner ask the same curve. */
#define SBG_NIGHT_FOG_FORMS 0.03f
#define SBG_NIGHT_FOG_FULL (-0.15f)
SBG_API float sbg_night_fog(float sun_y);

/* ---- Kinds of cloud ---------------------------------------------------------------------------------------------------------------------- */

enum { SBG_CLOUD_CUMULUS = 0, SBG_CLOUD_STRATUS = 1, SBG_CLOUD_NIMBOSTRATUS = 2, SBG_CLOUD_CUMULONIMBUS = 3, SBG_CLOUD_TYPES = 4 }; /* the shaders' ids; append */

typedef struct sbg_cloud_type {
    int32_t base_y;     /* lowest block of such a cloud; a multiple of SBG_CLOUD_VOXEL */
    int32_t max_height; /* how far a column of full density grows above it */
    float sigma;        /* extinction a block at full density: light through d blocks is exp(-sigma * density * d) */
    float albedo;
    float rain;         /* what a full, fully grown column drops, 0 .. 1 */
    int32_t storm;
} sbg_cloud_type;
/* SBG_CLOUD_TYPES of them. */
SBG_API int32_t sbg_cloud_types(const sbg_cloud_type** out);
/* The lowest base and the highest top of any. */
SBG_API int32_t sbg_cloud_slab_bottom(void);
SBG_API int32_t sbg_cloud_slab_top(void);

/* A column's wetness says what it is: stratus below the first, rain from the second, storm from the third. */
#define SBG_CLOUD_STRATUS_BELOW 0.15f
#define SBG_CLOUD_RAIN_FROM 0.66f
#define SBG_CLOUD_STORM_FROM 0.88f
/* How far to each side of those one kind fades into the next, in looks and in rain. */
#define SBG_CLOUD_TYPE_BLEND 0.04f
/* Share of a fully grown column's rain that the smallest cloud drops. */
#define SBG_CLOUD_SMALL_RAIN 0.3f

/* ---- The cloud field --------------------------------------------------------------------------------------------------------------------- */

#define SBG_CLOUD_CELL 12 /* blocks */
#define SBG_CLOUD_VOXEL 4 /* bases and tops are multiples of it */

/* Wind, blocks a second of weather time. */
#define SBG_WIND_X 0.6
#define SBG_WIND_Z 0.15
/* Blocks downwind for each block above the pivot: wind grows with height, so towers lean. The field's columns are the cloud at the pivot, the base of
 * the cumulus, so rain and its fog stay under the cloud drawn there. */
#define SBG_CLOUD_SHEAR 0.3f
#define SBG_CLOUD_SHEAR_PIVOT_Y 176.0f

/* Coverage noise above this starts to cloud, with no bias; a bias of 1 moves it down by the span; over the edge a column goes from wisp to full. */
#define SBG_CLOUD_THRESHOLD 0.58f
#define SBG_CLOUD_BIAS_SPAN 0.42f
#define SBG_CLOUD_EDGE 0.14f
/* Noise over which a cloud system gathers mass. */
#define SBG_CLOUD_DOME_RAMP 0.55f
/* Noise over which a column grows to its full height, on a stable and on an unstable day. Wider than the edge, so a cloud domes up towards the middle
 * of its blob; by the square, so on a stable day only the core of a large cloud rises at all. */
#define SBG_CLOUD_STABLE_BUILD 0.65f
#define SBG_CLOUD_UNSTABLE_BUILD 0.32f
/* Wetness past SBG_CLOUD_STORM_FROM over which a storm grows from the height of rain cloud to its tower. Wetness is smooth and large, so towers come
 * out about as wide as tall. */
#define SBG_CLOUD_TOWER_RAMP 0.12f
/* Height of fair-weather clouds on the most stable and the most unstable day, against their kind's. */
#define SBG_CLOUD_STABLE_HEIGHT 0.45f
#define SBG_CLOUD_UNSTABLE_HEIGHT 1.5f
/* How far a cloud's base may be from its kind's: drier air has to rise farther, and unstable days are the dry ones. */
#define SBG_CLOUD_LIFT_MIN (-12.0f)
#define SBG_CLOUD_LIFT_MAX 32.0f
#define SBG_CLOUD_LIFT_INSTABILITY 44.0f
#define SBG_CLOUD_LIFT_WETNESS 40.0f
#define SBG_CLOUD_LIFT_FAIR_WETNESS (-0.2f) /* CLOUDY's: moves it neither way */
/* Share of the organisation in the coverage of scattered cloud, and of a system organised into one mass; the rest is cumulus noise. */
#define SBG_CLOUD_ORGANISATION 0.5f
#define SBG_CLOUD_ORGANISED 0.75f
/* The organisation channel over which a system goes from cells to one mass. */
#define SBG_CLOUD_ORGANISED_FROM 0.5f
#define SBG_CLOUD_ORGANISED_TO 0.75f
/* How far fair weather organises, a storm being 1: cumulus clumps, only storms fuse. */
#define SBG_CLOUD_FAIR_ORGANISATION 0.25f
/* What an organised storm gains, so that its core grows to full height. */
#define SBG_CLOUD_ORGANISED_COVERAGE 0.12f
#define SBG_CLOUD_ORGANISED_WETNESS 0.1f
/* Share of the cumulus noise in a column's wetness. */
#define SBG_CLOUD_CELL_WETNESS 0.3f
/* Spread the mixed sizes of cumulus noise are scaled to, against that of one. */
#define SBG_CLOUD_SIZE_SPREAD 0.85f

/* Shares of heaps, clouds and puffs on a stable, an ordinary and an unstable day: three by three. */
SBG_API void sbg_cloud_sizes(float out[9]);
/* Seconds in which each size of noise turns once (sbg_cloud_life). None is a multiple of another, so the same sky does not come round again. */
#define SBG_CLOUD_HEAP_TURN 1510.0
#define SBG_CLOUD_CLOUD_TURN 620.0
#define SBG_CLOUD_PUFF_TURN 340.0
/* Each size is a pair of fields turned into each other; these are their weights now: cos and sin of heaps, clouds, puffs. Such a sum has the same
 * spread at every angle, so clouds come and go everywhere while the cover stays what the weather makes it. */
SBG_API void sbg_cloud_life(double seconds, float out[6]);

/* The wind's direction: x, z. */
SBG_API void sbg_wind(float out[2]);
/* How far it has carried the clouds. */
SBG_API double sbg_cloud_drift_x(double seconds);
SBG_API double sbg_cloud_drift_z(double seconds);
/* The cell over a place in the world. */
SBG_API int32_t sbg_cloud_cell_x(double world_x, double seconds);
SBG_API int32_t sbg_cloud_cell_z(double world_z, double seconds);

/* The cells of a stratocumulus deck, baked once: SBG_CLOUD_CELLS squared bytes, x first, 1 at the heart of a cell. The same in every world. */
#define SBG_CLOUD_CELLS 512
#define SBG_CLOUD_CELLS_TEXEL 3 /* blocks */
#define SBG_CLOUD_CELLS_ACROSS 32 /* cells along a side */
SBG_API const uint8_t* sbg_cloud_cells(void);
/* The same at a place in cloud space, as a texture that repeats and is filtered gives it. */
SBG_API float sbg_cloud_cell(double cloud_x, double cloud_z);

/* What the weather adds to the noise. */
typedef struct sbg_bias {
    float coverage;    /* -1 clears the sky, 1 overcasts it */
    float wetness;
    float inversion;   /* 0 .. 1: how strong a lid of warm air lies over the low clouds */
    float instability; /* 0 .. 1: how readily air rises. Stable air makes many small flat puffs on a low base, unstable air few tall heaps on a high one */
} sbg_bias;

/* The noise at one place and moment, each 0 .. 1. */
typedef struct sbg_cloud_channels {
    float cumulus;
    float wetness;
    float detail;
    float organisation;
    float cell; /* sbg_cloud_cell */
} sbg_cloud_channels;

/* The cloud over one column. */
typedef struct sbg_cloud_column {
    float density; /* 0 .. 1; 0 = clear, and the rest is 0 too */
    int32_t type;  /* SBG_CLOUD_CUMULUS ..; -1 = clear */
    int32_t base_y; /* first block */
    int32_t top_y;  /* one past the last */
    float build;    /* 0 .. 1: how far it has grown */
    float wet;      /* what picked its type */
} sbg_cloud_column;
/* What falls from a column with these, 0 .. 1. */
SBG_API float sbg_cloud_rain(float density, float build, float wet);

typedef struct sbg_clouds sbg_clouds;
/* `inversion`: NaN, or the strength every inversion is held at (for captures). */
SBG_API sbg_clouds* sbg_clouds_create(int64_t seed, float inversion);
SBG_API void sbg_clouds_destroy(sbg_clouds* clouds);
/* The raw noise of cells (x .. x + width, z .. z + height) in cloud space, x first, as the GPU's two RGBA8 maps hold it: heap, wetness, other heap,
 * organisation; cloud, other cloud, puff, other puff. Neither weather nor time changes it. */
SBG_API int32_t sbg_clouds_rows(const sbg_clouds* clouds, int32_t x, int32_t z, int32_t width, int32_t height, uint32_t* channels, uint32_t* life);

/* The steps from noise to a column, one by one. */
SBG_API int32_t sbg_clouds_sample(const sbg_clouds* clouds, double cloud_x, double cloud_z, double seconds, float instability, sbg_cloud_channels* out);
/* In the middle of a cell, not filtered. */
SBG_API int32_t sbg_clouds_in_cell(const sbg_clouds* clouds, int32_t x, int32_t z, double seconds, float instability, sbg_cloud_channels* out);
SBG_API int32_t sbg_cloud_resolve(const sbg_cloud_channels* channels, const sbg_bias* bias, sbg_cloud_column* out);
SBG_API float sbg_cloud_wetness(const sbg_cloud_channels* channels, const sbg_bias* bias); /* the column's own: picks its type */
/* How much cloud a system has clumped up, 0 .. 1. Smooth over kilometres, so a whole mass decides together whether it rides over a mountain. */
SBG_API float sbg_cloud_mass(const sbg_cloud_channels* channels, const sbg_bias* bias);

/* ---- Inversions -------------------------------------------------------------------------------------------------------------------------- *
 * Under high pressure a lid of warm air lies over cool air. Cloud rises to it and no higher, so it spreads into stratocumulus: an overcast with a
 * level, lumpy top. Columns that rain break through. Under a weaker lid the cells open: their hearts clear. */

#define SBG_INVERSION_CAP_Y 208 /* no capped top is above it; a multiple of SBG_CLOUD_VOXEL */
#define SBG_INVERSION_RELIEF 12.0f /* how far tops sink where cells meet */
/* The deck forms from here and is whole there. Above what every fixed mode has: only AUTO makes a deck. */
#define SBG_INVERSION_ONSET 0.5f
#define SBG_INVERSION_FULL 0.7f
/* Moisture over which convection breaks the lid. */
#define SBG_INVERSION_DRY 0.5f
#define SBG_INVERSION_BROKEN SBG_CLOUD_RAIN_FROM
/* Coverage noise at which a whole deck starts to cloud: so low that it has no gaps but its open cells. */
#define SBG_INVERSION_THRESHOLD (-SBG_CLOUD_EDGE)
/* How high a capped column stands at its thinnest edge, as a share of its height: no thinner than cloud is ever drawn (cloud_shape.glsl). */
#define SBG_INVERSION_EDGE_RISE 0.6f
/* Inversion over which cells go from able to open to always closed, and coverage bias over which they close anyway. */
#define SBG_INVERSION_CLOSED_FROM 0.8f
#define SBG_INVERSION_CLOSED_TO 0.9f
#define SBG_INVERSION_OPEN_COVERAGE 0.4f
#define SBG_INVERSION_CLOSED_COVERAGE 0.9f
/* Cell noise over which an open cell goes from its ring of cloud to its clear heart. */
#define SBG_INVERSION_HOLE_FROM 0.65f
#define SBG_INVERSION_HOLE_TO 0.9f

/* How far the deck has formed, 0 .. 1. */
SBG_API float sbg_inversion_deck(const sbg_cloud_channels* channels, const sbg_bias* bias);

/* ---- The weather ------------------------------------------------------------------------------------------------------------------------- */

enum { SBG_WEATHER_CLEAR = 0, SBG_WEATHER_CLOUDY = 1, SBG_WEATHER_RAIN = 2, SBG_WEATHER_STORM = 3, SBG_WEATHER_AUTO = 4, SBG_WEATHER_MODES = 5 };
/* A mode by its name, in any case and with blanks around it; SBG_NONE for anything else. */
SBG_API int32_t sbg_weather_mode_parse(const char* name);
/* What a mode holds the weather at; the instability is the middle of what its days wander around. AUTO wanders by itself. */
SBG_API int32_t sbg_weather_mode_bias(int32_t mode, sbg_bias* out);

/* A disc of the world held at one mode. It does not blow away; its edge fades over a third of the radius. */
typedef struct sbg_weather_zone {
    double x;
    double z;
    float radius;
    int32_t mode; /* never AUTO */
} sbg_weather_zone;
#define SBG_ZONE_RADIUS 1500.0f
#define SBG_ZONES_MOST 16 /* placing another drops the oldest */
/* Zones as one line of a save, "x,z,radius,MODE;...". Text result. */
SBG_API int32_t sbg_zones_text(const sbg_weather_zone* zones, int32_t count, char* out, int32_t cap);
/* ... and back; entries that are none are left out. Returns how many there are. */
SBG_API int32_t sbg_zones_parse(const char* text, sbg_weather_zone* out, int32_t cap);

/* The weather at a place in the world: the mode's, with the zones that reach it laid over it in order. */
SBG_API int32_t sbg_clouds_bias(const sbg_clouds* clouds, int32_t mode, const sbg_weather_zone* zones, int32_t count, double x, double z, double seconds,
                                sbg_bias* out);

typedef struct sbg_weather sbg_weather;
/* `pinned`: NaN, or the time the clock is held at (for captures). */
SBG_API sbg_weather* sbg_weather_create(double seconds, int32_t mode, const sbg_weather_zone* zones, int32_t count, double pinned);
SBG_API void sbg_weather_destroy(sbg_weather* weather);
/* Seconds of weather time. They never wrap: the clouds drift by them. */
SBG_API double sbg_weather_seconds(const sbg_weather* weather);
SBG_API int32_t sbg_weather_advance(sbg_weather* weather, float seconds);
SBG_API int32_t sbg_weather_follow(sbg_weather* weather, double server_seconds); /* a large error at once, a small one by a quarter */
SBG_API int32_t sbg_weather_set_seconds(sbg_weather* weather, double seconds);
SBG_API int32_t sbg_weather_mode(const sbg_weather* weather);
SBG_API int32_t sbg_weather_set_mode(sbg_weather* weather, int32_t mode); /* of the whole world: every zone is lifted */
/* Returns how many there are. */
SBG_API int32_t sbg_weather_zones(const sbg_weather* weather, sbg_weather_zone* out, int32_t cap);
SBG_API int32_t sbg_weather_set_zones(sbg_weather* weather, const sbg_weather_zone* zones, int32_t count);
/* It replaces the zones whose middle it reaches. */
SBG_API int32_t sbg_weather_place_zone(sbg_weather* weather, const sbg_weather_zone* zone);
/* Lifts every zone that reaches the place; returns how many. */
SBG_API int32_t sbg_weather_lift_zones(sbg_weather* weather, double x, double z);

/* ---- The weather around a camera --------------------------------------------------------------------------------------------------------- */

#define SBG_WEATHER_MAP 128 /* texels a side; a texel is a place of the world modulo this */
#define SBG_WEATHER_MAP_TEXEL 96 /* blocks */

typedef struct sbg_weather_map sbg_weather_map;
/* Around (0, 0). */
SBG_API sbg_weather_map* sbg_weather_map_create(const sbg_clouds* clouds, const sbg_weather* weather);
SBG_API void sbg_weather_map_destroy(sbg_weather_map* map);
/* Centres it. After a jump, and the first time, it holds the weather there at once. */
SBG_API int32_t sbg_weather_map_focus(sbg_weather_map* map, const sbg_clouds* clouds, const sbg_weather* weather, double x, double z);
/* Twice a second the map is made again; places new to it take their weather at once, the others ease into it. */
SBG_API int32_t sbg_weather_map_update(sbg_weather_map* map, const sbg_clouds* clouds, const sbg_weather* weather, float seconds);
/* Filtered, as the GPU does. */
SBG_API int32_t sbg_weather_map_at(const sbg_weather_map* map, double x, double z, sbg_bias* out);
/* All texels, x first. */
SBG_API int32_t sbg_weather_map_texels(const sbg_weather_map* map, sbg_bias* out);
SBG_API int32_t sbg_weather_map_version(const sbg_weather_map* map); /* another one whenever the map was made again */
SBG_API int32_t sbg_weather_map_has_deck(const sbg_weather_map* map); /* whether an inversion makes a deck anywhere on it */

/* ---- The ground under the clouds --------------------------------------------------------------------------------------------------------- *
 * Coarse relief in cells of SBG_CLOUD_CELL blocks of the world. Where nothing is known yet the ground is flat at 0, which leaves clouds alone. */

#define SBG_RELIEF_TILE 64 /* cells a side */
#define SBG_RELIEF_RADIUS 7 /* tiles kept to each side of a camera's */
#define SBG_RELIEF_MARGIN 30 /* cells around a tile that its derivation reads */

enum { /* of a worked out tile */
    SBG_RELIEF_HEIGHT = 0,
    SBG_RELIEF_SMOOTH = 1, /* the height blurred to the scale a mountain blocks air at */
    SBG_RELIEF_GRAD_X = 2, /* the slope of that, blocks a block */
    SBG_RELIEF_GRAD_Z = 3,
    SBG_RELIEF_PILEUP = 4, /* 0 .. 1: on the windward face of high ground, where blocked cloud clumps */
    SBG_RELIEF_SHIFT_X = 5, /* how far from here light cloud is taken from, blocks */
    SBG_RELIEF_SHIFT_Z = 6,
    SBG_RELIEF_STEER = 7, /* 0 .. 1: how hard the ground steers light cloud */
    SBG_RELIEF_CHANNELS = 8
};
typedef struct sbg_relief_sample {
    float height;
    float smooth;
    float grad_x;
    float grad_z;
    float pileup;
    float shift_x;
    float shift_z;
    float steer;
} sbg_relief_sample;

typedef struct sbg_relief sbg_relief;
/* Keeps `radius` tiles to each side of each place it is for. */
SBG_API sbg_relief* sbg_relief_create(int32_t radius);
SBG_API void sbg_relief_destroy(sbg_relief* relief); /* after the host's thread is out of it */
/* The places it is for: x, z of each. Cheap when they are in the same tiles as before. */
SBG_API int32_t sbg_relief_focus(sbg_relief* relief, const double* places, int32_t count);
/* For the host's thread: works out tiles, nearest first, until it needs the heights of one. Returns 1 with that tile's x and z, 0 once the relief is
 * closed; waits while there is nothing to do. */
SBG_API int32_t sbg_relief_next(sbg_relief* relief, int32_t tile[2]);
/* The heights of that tile's cells, [x * SBG_RELIEF_TILE + z]; cell (x, z) of tile (tx, tz) is the block ((tx * SBG_RELIEF_TILE + x) * SBG_CLOUD_CELL +
 * SBG_CLOUD_CELL / 2, ...). NULL: there is no telling, and it stays flat. */
SBG_API int32_t sbg_relief_heights(sbg_relief* relief, const int32_t tile[2], const int32_t* heights);
/* Ends sbg_relief_next. What is worked out stays. */
SBG_API int32_t sbg_relief_close(sbg_relief* relief);
SBG_API int32_t sbg_relief_at(const sbg_relief* relief, double x, double z, sbg_relief_sample* out);
/* Whether a tile is worked out; then its height, and its pile-up, shift x, shift z and steer, for the GPU's two maps. Each may be NULL. */
SBG_API int32_t sbg_relief_tile(const sbg_relief* relief, int32_t x, int32_t z, float* height, float* flow);
/* A tile from the heights of its cells and of SBG_RELIEF_MARGIN around it, x first: [channel][z][x]. */
SBG_API int32_t sbg_relief_derive(const float* heights, float* out);

/* How ground moves cloud. Wind piles it up on the windward face of high ground: more cover. Beside ground that rises through the cloud layer a place
 * looks up to SBG_FLOW_REACH blocks uphill and has the cloud from there, so cloud goes round mountains and through valleys, unless it is massive
 * enough to ride over. Cloud reaches the surface but is never inside it. */
#define SBG_FLOW_REACH 96.0f
#define SBG_FLOW_CONVERGE 0.3f /* coverage where cloud squeezes past */
#define SBG_FLOW_PILEUP 0.6f   /* coverage at full pile-up */
/* sbg_cloud_mass over which cloud goes from round to over. */
#define SBG_FLOW_PASS_FROM 0.4f
#define SBG_FLOW_PASS_TO 0.9f
#define SBG_FLOW_CLIP_SINK 4.0f /* blocks below the surface over which cloud fades: the relief is coarse, and the terrain hides the rest */
/* How cloud of a mass is steered here: shift x, shift z, and the coverage it gains. */
SBG_API int32_t sbg_flow_around(const sbg_relief_sample* ground, float mass, float out[3]);
/* How much cloud there is at `y` over ground of a height: none in it, all of it above. */
SBG_API float sbg_flow_clip(float height, float y);
/* What is left of a column over ground of a height. */
SBG_API int32_t sbg_flow_above_ground(const sbg_cloud_column* column, float height, sbg_cloud_column* out);

/* ---- The cloud over a place ------------------------------------------------------------------------------------------------------------- *
 * With the weather there, piled up and steered by the ground: what rain, sound and lightning go by, and the rule the clouds are drawn with. */

/* At `count` places, x and z of each, with the map's weather. `relief`, `columns` and `rain` may be NULL. */
SBG_API int32_t sbg_sky_columns(const sbg_clouds* clouds, const sbg_weather_map* map, const sbg_relief* relief, double seconds, const double* places,
                                int32_t count, sbg_cloud_column* columns, float* rain);
/* At size x size places, x first, `step` blocks apart from (x, z) on. */
SBG_API int32_t sbg_sky_grid(const sbg_clouds* clouds, const sbg_weather_map* map, const sbg_relief* relief, double seconds, int32_t x, int32_t z,
                             int32_t step, int32_t size, float* rain, int32_t* base_y);
/* For a server, which has no map: the weather is worked out at each place. */
SBG_API int32_t sbg_sky_rain(const sbg_clouds* clouds, const sbg_weather* weather, const sbg_relief* relief, const double* places, int32_t count,
                             float* rain, int32_t* top_y);

typedef struct sbg_strike {
    double seconds; /* weather time of the flash */
    double x;
    double z;
    int64_t seed; /* for the bolt's shape and sound */
} sbg_strike;
/* The lightning with from <= seconds < to within `range` blocks, in order. Nobody sends it: seed and clock say where and when, and the cloud there has
 * to be a storm. Of more than ten seconds only the last ten count. Returns how many there are. */
SBG_API int32_t sbg_sky_strikes(const sbg_clouds* clouds, const sbg_weather_map* map, const sbg_relief* relief, double from, double to, double x, double z,
                                double range, sbg_strike* out, int32_t cap);

/* ---- Where rain lands -------------------------------------------------------------------------------------------------------------------- *
 * `top` is a column's first free y over its topmost block that is not air; `known` whether the cell below that (or the world's lowest) is loaded or known
 * to be air. */

#define SBG_SURFACE_UNKNOWN (-2147483647 - 1)
/* The y rain stops at, or SBG_SURFACE_UNKNOWN. `top` is a guess where the world is not loaded: who says it is known anyway gets that, so that a cave
 * under such land is no open sky. */
SBG_API int32_t sbg_surface_ground(int64_t top, int32_t known);
/* Blocks of world over `y` with the ground there; 0 in the open and where nothing is known. */
SBG_API double sbg_surface_cover(int32_t ground, double y);
/* How deep under ground a place is: the median cover of its column and eight around it, whose x and z the first gives. One alone lies, under a
 * skylight or a single tree. */
#define SBG_SURFACE_AROUND 9
SBG_API void sbg_surface_around(double x, double z, int64_t out[18]);
SBG_API double sbg_surface_cover_around(const int32_t grounds[9], double y);
/* Whether it snows where this block is on top. */
SBG_API int32_t sbg_surface_snows(const sbg_content* content, int32_t block);

/* ---- The middle deck --------------------------------------------------------------------------------------------------------------------- *
 * Altostratus and altocumulus between the low clouds and the cirrus. Only drawn (mid_deck.glsl): no rain, no lightning, no shadow on the ground.
 * Sizes of patterns divide the cloud map's period, or they would jump when it wraps. */

#define SBG_MID_BOTTOM_Y 336
#define SBG_MID_TOP_Y 368
#define SBG_MID_MIN_THICKNESS 4.0f
/* Extinction a block at full density; final values, the deck is barely eroded. Altostratus shows a high sun as a dimmed disc. */
#define SBG_MID_ALTOSTRATUS_SIGMA 0.03f
#define SBG_MID_ALTOCUMULUS_SIGMA 0.04f
#define SBG_MID_ALBEDO 0.9f
/* Coverage noise at which it starts, what a bias of 1 moves that by, and how far from there to full cover. */
#define SBG_MID_THRESHOLD 0.5f
#define SBG_MID_BIAS_SPAN 0.44f
#define SBG_MID_EDGE 0.24f
/* Tiles of the broad cover and of the smaller variation in it. */
#define SBG_MID_COVER_TILE 4096.0f
#define SBG_MID_PATCH_TILE 1536.0f
/* The wind's frame, in which the cloudlets lie in rolls across the wind: (x, z) becomes (X x + Z z, X z - Z x). Whole numbers, so that a wrap of the
 * cloud offset is a whole number of wraps here too. */
#define SBG_MID_WIND_X 4
#define SBG_MID_WIND_Z 1
#define SBG_MID_CELL_TILE 768.0f  /* about 47 blocks a cloudlet */
#define SBG_MID_ROLL_TILE 1536.0f
/* The slice through the cloudlets' noise tilts by a tile over these, so that repeats do not look alike. */
#define SBG_MID_SLICE_ALONG 3072.0f
#define SBG_MID_SLICE_ACROSS 4096.0f
/* The most optical depth it adds to a low cloud's sun ray. */
#define SBG_MID_MAX_SHADOW 1.5f
/* Virga: trails of ice that never reach the ground. */
#define SBG_MID_VIRGA_MIN_LENGTH 10.0f
#define SBG_MID_VIRGA_MAX_LENGTH 48.0f
#define SBG_MID_VIRGA_BOTTOM_Y (SBG_MID_BOTTOM_Y - SBG_MID_VIRGA_MAX_LENGTH)
#define SBG_MID_VIRGA_SIGMA 0.02f
#define SBG_MID_VIRGA_ALBEDO 0.95f
#define SBG_MID_VIRGA_HOOK 36.0f /* blocks the lowest a trail reaches is swept upwind, on top of the lean of every cloud; by the square of the fall */
#define SBG_MID_VIRGA_MIN_WETNESS 0.45f
#define SBG_MID_VIRGA_RAIN_MARGIN 0.05f /* it is gone this much short of rain */
#define SBG_MID_FADE_END 5530.0f /* blocks away: past the terrain's horizon, or the deck would end above the low sun it should catch */

#ifdef __cplusplus
}
#endif
