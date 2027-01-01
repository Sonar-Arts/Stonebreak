/* The player's settings, and other choices with names (#479). */
#pragma once

#include "stonebreak/game.h"

#ifdef __cplusplus
extern "C" {
#endif

/* ---- Settings ----------------------------------------------------------------------------------------------------------------------------
 * Which there are, their defaults and what they may be. Values, the file and listeners are the engine's (mason/settings.h): a host adds these to a
 * store, in this order, which is also that of the file. */

/* The limits that others need too. */
#define SBG_MIN_SHADOW_DISTANCE 48
#define SBG_MAX_SHADOW_DISTANCE 160
#define SBG_MIN_LIGHT_SOURCES 4
#define SBG_DEFAULT_LIGHT_SOURCES 80
#define SBG_MAX_LIGHT_SOURCES 1024 /* what the engine's light block holds */
#define SBG_MIN_RENDER_DISTANCE 4
#define SBG_DEFAULT_RENDER_DISTANCE 8
#define SBG_MAX_RENDER_DISTANCE 24
#define SBG_MIN_LOD_RANGE 0
#define SBG_DEFAULT_LOD_RANGE 24
#define SBG_MAX_LOD_RANGE 64
#define SBG_MIN_VERTICAL_RENDER_DISTANCE 64
#define SBG_DEFAULT_VERTICAL_RENDER_DISTANCE 128
#define SBG_MAX_VERTICAL_RENDER_DISTANCE 384
#define SBG_VERTICAL_RENDER_DISTANCE_STEP 32 /* a cube */
#define SBG_MIN_MAX_FPS 30
#define SBG_MAX_MAX_FPS 260 /* means: no limit */

typedef struct sbg_setting { /* field by field a mst_setting */
    const char* name;
    int32_t type;               /* MST_BOOL .. */
    int32_t flags;              /* MST_IGNORE_CASE .. */
    double min;
    double max;
    double step;
    double number;
    const char* text;
    const char* const* choices;
    int32_t choice_count;
    int32_t reserved;
} sbg_setting;

/* All of them; returns how many. */
SBG_API int32_t sbg_settings(const sbg_setting** out);

/* The window sizes to choose from, width and height after one another, smallest first. Returns how many sizes. */
SBG_API int32_t sbg_resolutions(const int32_t** out);
/* Which of them this is, or -1. */
SBG_API int32_t sbg_resolution_index(int32_t width, int32_t height);

/* ---- The scale of a world's terrain: 0 is 1:4, 1 is 1:2, 2 is 1:1 ------------------------------------------------------------------------ */

enum { SBG_TERRAIN_SCALES = 3, SBG_DEFAULT_TERRAIN_SCALE = 0 };
/* "1:4", or with `described` "1:4 (60 m blocks)". Text results. */
SBG_API int32_t sbg_terrain_scale_name(int32_t scale, int32_t described, char* out, int32_t cap);
/* "1:4", "4" or "ONE_TO_FOUR", in any case: SBG_NONE for anything else. */
SBG_API int32_t sbg_terrain_scale_parse(const char* text);
/* The one after it, round and round. */
SBG_API int32_t sbg_terrain_scale_next(int32_t scale);

/* ---- Easing ------------------------------------------------------------------------------------------------------------------------------ */

enum {
    SBG_EASE_LINEAR = 0, SBG_EASE_IN_QUAD = 1, SBG_EASE_OUT_QUAD = 2,
    SBG_EASE_IN_OUT_QUAD = 3, SBG_EASE_IN_CUBIC = 4, SBG_EASE_OUT_CUBIC = 5,
    SBG_EASE_IN_OUT_CUBIC = 6, SBG_EASE_IN_QUART = 7, SBG_EASE_OUT_QUART = 8,
    SBG_EASE_IN_OUT_QUART = 9, SBG_EASE_IN_EXPO = 10, SBG_EASE_OUT_EXPO = 11,
    SBG_EASE_IN_OUT_EXPO = 12, SBG_EASE_IN_ELASTIC = 13, SBG_EASE_OUT_ELASTIC = 14,
    SBG_EASE_IN_OUT_ELASTIC = 15, SBG_EASE_IN_BOUNCE = 16, SBG_EASE_OUT_BOUNCE = 17,
    SBG_EASE_IN_OUT_BOUNCE = 18,
    SBG_EASINGS = 19
};
/* How far along something is at `t` of its time, 0 .. 1. */
SBG_API float sbg_ease(int32_t easing, float t);

#ifdef __cplusplus
}
#endif
