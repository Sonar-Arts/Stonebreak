/* The terrain model of Daedalus worlds: its files and its setup, the pipeline that makes tiles with it, and what a world reads out of them (#480).
 *
 * The model itself is libstonebreak_terrain (stonebreak/terrain.h) on the engine's inference runtime. This library links neither and loads
 * neither: its host says where they are (sbg_tile_maker_of). What it needs of the machine, to start nvidia-smi and to download a file, it asks
 * of the host too, and decides itself what is asked for and what the answers mean. */
#pragma once

#include "stonebreak/game.h"
#include "stonebreak/generation.h"
#include "stonebreak/terrain.h"

#ifdef __cplusplus
extern "C" {
#endif

/* More results of the functions here that wait for tiles. */
enum {
    SBG_TILE_FAILED = -5,   /* the pipeline could not make it */
    SBG_TILE_CANCELLED = -6 /* nobody wants it any more: its cache was closed, or the far terrain was */
};

/* ---- Tiles ------------------------------------------------------------------------------------------------------------------------------- */

#define SBG_TILE_SIZE 256 /* columns along a side */
#define SBG_SURFACE_SLOTS 16 /* as SBW_SURFACE_SLOTS */
#define SBG_NO_DATA 255

/* One tile of the model. Rows go along x and columns along z: a column's values are at (x - x0) * cols + (z - z0). Of a cache with a level of
 * detail all coordinates are samples of that many blocks. It does not change any more, and is counted: everybody who got one gives it back. */
typedef struct sbg_tile {
    int32_t tile_x;
    int32_t tile_z;
    int32_t x0;
    int32_t z0;
    int32_t rows;
    int32_t cols;
    const int16_t* height;      /* the lowest y that is not ground */
    const int16_t* biome;       /* the model's own numbers */
    const int16_t* water;       /* the first y that is not water, or -1 */
    const int16_t* river_floor; /* a river under standing ground is what lies between floor and roof; -1 for none. NULL: nowhere in the tile */
    const int16_t* river_roof;
    const int16_t* river_flow;  /* which way it runs, in eighths of a turn from +x, or -1. NULL: nowhere */
    const int16_t* carve;       /* sbw_column_profile.carve. NULL: 0 everywhere */
    const uint8_t* surface[SBG_SURFACE_SLOTS]; /* SBW_SURF_*; NULL for a channel the tile has not */
} sbg_tile;

/* A tile of these values, which are copied. */
SBG_API const sbg_tile* sbg_tile_make(const sbg_tile* values);
SBG_API const sbg_tile* sbg_tile_keep(const sbg_tile* tile);
SBG_API void sbg_tile_release(const sbg_tile* tile);

/* ---- The model ----------------------------------------------------------------------------------------------------------------------------- */

typedef struct sbg_model sbg_model;

/* The functions of stonebreak/terrain.h that are used. */
typedef const char* (*sbg_maker_last_error_fn)(void);
typedef sbtg_terrain* (*sbg_maker_open_fn)(const char* engine, const char* folder, const sbtg_terrain_options* options);
typedef void (*sbg_maker_close_fn)(sbtg_terrain* t);
typedef const char* (*sbg_maker_info_fn)(sbtg_terrain* t);
typedef int32_t (*sbg_maker_warmup_fn)(sbtg_terrain* t);
typedef int32_t (*sbg_maker_set_world_fn)(sbtg_terrain* t, int32_t index, const char* json);
typedef int32_t (*sbg_maker_set_lanes_fn)(sbtg_terrain* t, int32_t lanes);
typedef int32_t (*sbg_maker_lanes_fn)(sbtg_terrain* t);
typedef int32_t (*sbg_maker_tile_fn)(sbtg_terrain* t, int32_t world, int64_t seed, int32_t x, int32_t z, int32_t lod, sbtg_tile** out);
typedef int32_t (*sbg_maker_tile_lane_fn)(sbtg_terrain* t, int32_t lane, int32_t world, int64_t seed, int32_t x, int32_t z, int32_t lod, sbtg_tile** out);
typedef const int16_t* (*sbg_maker_planes_fn)(const sbtg_tile* tile, int32_t* planes, int32_t* rows, int32_t* cols);
typedef int32_t (*sbg_maker_surface_count_fn)(const sbtg_tile* tile);
typedef const char* (*sbg_maker_surface_name_fn)(const sbtg_tile* tile, int32_t i);
typedef const uint8_t* (*sbg_maker_surface_fn)(const sbtg_tile* tile, int32_t i);
typedef void (*sbg_maker_tile_free_fn)(sbtg_tile* tile);
typedef int32_t (*sbg_maker_stats_fn)(sbtg_terrain* t, char* out, int32_t cap);
typedef int32_t (*sbg_maker_release_fn)(sbtg_terrain* t);
typedef int32_t (*sbg_maker_trim_fn)(sbtg_terrain* t);

typedef struct sbg_tile_maker {
    sbg_maker_last_error_fn last_error;
    sbg_maker_open_fn open;
    sbg_maker_close_fn close;
    sbg_maker_info_fn info;
    sbg_maker_warmup_fn warmup;
    sbg_maker_set_world_fn set_world;
    sbg_maker_set_lanes_fn set_lanes;
    sbg_maker_lanes_fn lanes;
    sbg_maker_tile_fn tile;
    sbg_maker_tile_lane_fn tile_lane;
    sbg_maker_planes_fn planes;
    sbg_maker_surface_count_fn surface_count;
    sbg_maker_surface_name_fn surface_name;
    sbg_maker_surface_fn surface;
    sbg_maker_tile_free_fn tile_free;
    sbg_maker_stats_fn stats;
    sbg_maker_release_fn release;
    sbg_maker_trim_fn trim;
} sbg_tile_maker;

/* All of them from the library `function` lies in, which is the loaded libstonebreak_terrain. */
SBG_API int32_t sbg_tile_maker_of(const void* function, sbg_tile_maker* out);

/* Where a download goes. Gives SBG_ERROR when there is no point in going on. */
typedef struct sbg_download sbg_download;
SBG_API int32_t sbg_download_put(sbg_download* to, const void* data, int64_t size);

/* What was set for this run, by the name Java gives it: stonebreak..., and user.dir, os.name, os.arch. 1 and the text, or 0. */
typedef int32_t (*sbg_model_property_fn)(void* user, const char* name, sbg_bytes* out);
/* Runs a program to its end: SBG_OK with its exit code and all it wrote; SBG_ERROR with the reason when it cannot be started; SBG_NONE when it is
 * not done after `seconds` and was ended, or the wait was. */
typedef int32_t (*sbg_model_run_fn)(void* user, const char* const* command, int32_t words, int32_t seconds, int32_t* exit_code, sbg_bytes* out);
/* Gets a file, following redirects: the status the server answered with, and for 200 the bytes, in order. SBG_ERROR with the reason otherwise. */
typedef int32_t (*sbg_model_download_fn)(void* user, const char* url, int32_t connect_seconds, int32_t seconds, sbg_download* to, sbg_bytes* why);
/* SBG_OK, or SBG_ERROR with the reason why there is no terrain library. */
typedef int32_t (*sbg_model_maker_fn)(void* user, sbg_tile_maker* out, sbg_bytes* why);

/* Called from any thread, several at once, and never with a lock held. */
typedef struct sbg_model_host {
    void* user;
    sbg_model_property_fn property;
    sbg_model_run_fn run;
    sbg_model_download_fn download;
    sbg_model_maker_fn maker;
    const char* engine_file;  /* of the engine's library and libstonebreak_terrain; NULL for none */
    const char* terrain_file;
    int64_t ram_mib; /* -1: unknown */
    int32_t cpus;
    int32_t reserved;
} sbg_model_host;

/* There is one in a game. Nothing is started yet. */
SBG_API sbg_model* sbg_model_create(const sbg_model_host* host);
/* Waits for what is running. */
SBG_API void sbg_model_destroy(sbg_model* model);

/* The texts of the structs below are the calling thread's, until its next call of the same function. */

/* Which model made a world: its folder, and the identity of a release, "" for a folder that is none. */
typedef struct sbg_model_ref {
    const char* path;
    const char* content_id;
} sbg_model_ref;
/* The model new worlds are made with; or what lies in the folder `path`. */
SBG_API int32_t sbg_model_ref_of(sbg_model* model, const char* path, sbg_model_ref* out);

typedef struct sbg_model_choice {
    const char* path;
    const char* notice; /* what the player has to be told when it is another than the world's; NULL otherwise */
    int32_t own;
    int32_t reserved;
} sbg_model_choice;
/* The model to run for a world made with `world`. */
SBG_API int32_t sbg_model_resolve(sbg_model* model, const char* path, const char* content_id, sbg_model_choice* out);
/* The same, and runs it from now on: a pipeline with another one is stopped. */
SBG_API int32_t sbg_model_use(sbg_model* model, const char* path, const char* content_id, sbg_model_choice* out);
SBG_API int32_t sbg_model_use_default(sbg_model* model);

/* Text result: why the model in this folder cannot run, SBG_NONE when it can. */
SBG_API int32_t sbg_model_problem(sbg_model* model, const char* path, char* out, int32_t cap);

enum { SBG_MODEL_PATH = 0, /* the model to run, as it is named */ SBG_MODEL_EXPORT, SBG_MODEL_PROJECT, SBG_MODEL_LOGS, SBG_MODEL_TOOLS, SBG_MODEL_KERNELS, SBG_MODEL_TILES,
       SBG_MODEL_LABEL /* what menus call it */ };
SBG_API int32_t sbg_model_place(sbg_model* model, int32_t which, char* out, int32_t cap);

/* Whether this machine can run it. Asked once. */
typedef struct sbg_machine {
    const char* gpu; /* NULL without one */
    int64_t vram_mib;
    int64_t ram_mib;
    int32_t cpus;
    int32_t enough;
    const char* reason; /* what is missing, NULL when it is enough */
} sbg_machine;
SBG_API int32_t sbg_model_machine(sbg_model* model, sbg_machine* out);

/* ---- The setup at the start of the game ------------------------------------------------------------------------------------------------------- */

enum { SBG_STEP_GPU = 0, SBG_STEP_NVRTC, SBG_STEP_MODEL, SBG_STEP_VERIFY, SBG_STEP_KERNELS, SBG_STEPS };
enum { SBG_STEP_PENDING = 0, SBG_STEP_RUNNING, SBG_STEP_DONE, SBG_STEP_SKIPPED, SBG_STEP_FAILED };
enum { SBG_SETUP_NOT_STARTED = 0, SBG_SETUP_RUNNING, SBG_SETUP_READY, SBG_SETUP_UNAVAILABLE, SBG_SETUP_FAILED };

typedef struct sbg_setup_step {
    const char* detail;
    double fraction; /* 0 .. 1; negative when the step cannot tell */
    int32_t status;
    int32_t reserved;
} sbg_setup_step;

typedef struct sbg_setup {
    int32_t outcome;
    int32_t work_needed; /* there was something to download, load or compile */
    int64_t elapsed_ms;
    const char* activity;
    const char* message; /* why it failed or the model cannot be used; NULL otherwise */
    sbg_setup_step steps[SBG_STEPS];
} sbg_setup;

SBG_API const char* sbg_setup_title(int32_t step);
SBG_API int32_t sbg_setup_start(sbg_model* model); /* on a thread of its own; once */
SBG_API int32_t sbg_setup_retry(sbg_model* model);
SBG_API int32_t sbg_setup_get(sbg_model* model, sbg_setup* out);
SBG_API int32_t sbg_setup_shows(sbg_model* model); /* whether its screen comes before the main menu */

/* ---- The pipeline --------------------------------------------------------------------------------------------------------------------------- */

/* Hears 0 when something begins and 1 when it is done; and while it waits about twice a second a negative number, to be asked whether to go on.
 * 0 ends the wait. */
typedef int32_t (*sbg_model_progress_fn)(void* user, double fraction);

/* Starts the pipeline if it is not up, after the setup is done, and returns when it is. SBG_TILE_FAILED when it cannot be. */
SBG_API int32_t sbg_setup_wait(sbg_model* model, sbg_model_progress_fn progress, void* user); /* only for the setup */
SBG_API int32_t sbg_model_start(sbg_model* model, sbg_model_progress_fn progress, void* user);
SBG_API int32_t sbg_model_stop(sbg_model* model);
/* Ahead of a world that will probably be played, on a thread of its own; `path` NULL: with the model that is chosen. If nobody starts it by
 * sbg_model_start it is stopped again after a while, or by _forget. */
SBG_API int32_t sbg_model_prestart(sbg_model* model, const char* path, const char* content_id);
SBG_API int32_t sbg_model_prestart_forget(sbg_model* model);
SBG_API int32_t sbg_model_is_shut_down(sbg_model* model); /* stopped on purpose, and not started since */

/* Text result: what the tiles of such a world depend on, as the pipeline said when it started; SBG_NONE before. */
SBG_API int32_t sbg_model_namespace(sbg_model* model, int32_t scale, int32_t layout, int32_t curve, char* out, int32_t cap);
SBG_API int32_t sbg_model_status(sbg_model* model, char* out, int32_t cap); /* JSON; SBG_TILE_FAILED when it is not up */

/* Its GPU memory in bytes, -1 for what is not said; SBG_NONE without a new reading. Asks at most once a second. */
typedef struct sbg_vram {
    char device[32]; /* "" for none */
    char gpu[128];
    int64_t process;
    int64_t allocated;
    int64_t reserved;
    int64_t peak;
    int64_t device_used;
    int64_t device_total;
} sbg_vram;
SBG_API int32_t sbg_model_vram(sbg_model* model, int64_t now_ms, sbg_vram* out);
SBG_API int32_t sbg_vram_parse(const char* status, sbg_vram* out); /* of a status */

/* ---- What the blocks of a world are to the model ------------------------------------------------------------------------------------------ */

/* Curves go by their number here, as in generation.h; -1 is the current one. The same for a scale and a layout of -1: their defaults. */
SBG_API int32_t sbg_tile_world(int32_t scale, int32_t layout, int32_t curve);                                          /* its number */
SBG_API int32_t sbg_tile_world_config(int32_t scale, int32_t layout, int32_t curve, char* out, int32_t cap); /* JSON */

/* How the model's biomes become the game's: where beaches are, and whether the Shade stands in this world. */
typedef struct sbg_tile_rule {
    int32_t beach_reach; /* columns from the open sea */
    int32_t beach_band;  /* blocks above it */
    int32_t across;      /* looks for the sea in the next tile too */
    int32_t shade;
    int64_t seed;
} sbg_tile_rule;
SBG_API int32_t sbg_beach(int32_t scale, int32_t curve, sbg_tile_rule* out); /* only the beach's values */

/* The game's biome of a column with the model's `biome`, `sea` the level of open sea beside it or -1. */
SBG_API int32_t sbg_tile_biome(int32_t biome, int32_t height, int32_t sea, int32_t beach_band);

typedef int32_t (*sbg_sea_fn)(void* user, int64_t x, int64_t z); /* whether the open sea is there */
/* `mapped`, or the Shade where the column takes it. */
SBG_API int32_t sbg_tile_shade(const sbg_tile_rule* rule, int32_t mapped, int32_t biome, int64_t x, int64_t z, sbg_sea_fn sea, void* user);
SBG_API int32_t sbg_clear_of_sea(int64_t x, int64_t z, sbg_sea_fn sea, void* user);

/* ---- Tiles of one world ------------------------------------------------------------------------------------------------------------------- */

/* Lower goes first. */
enum { SBG_PRIORITY_WORLD = 0, SBG_PRIORITY_LOD = 1, SBG_PRIORITY_LOD_MAX = 199, SBG_PRIORITY_RELIEF = 200, SBG_PRIORITY_PREVIEW = 255 };
#define SBG_LOD_PRIORITY_BLOCKS 64
SBG_API int32_t sbg_lod_priority(int64_t blocks);

/* The tiles of a world at a level of detail (a power of two: blocks per sample), the last used ones kept. Any thread. */
typedef struct sbg_tiles sbg_tiles;
SBG_API sbg_tiles* sbg_tiles_create(sbg_model* model, int64_t seed, int32_t lod, int32_t priority, int32_t scale, int32_t layout, int32_t curve, int32_t keep); /* keep 0: as many as is usual */
/* Gives up what was asked for and not answered. It takes no more questions. */
SBG_API void sbg_tiles_close(sbg_tiles* tiles);
SBG_API void sbg_tiles_destroy(sbg_tiles* tiles);

/* Waits for the tile of a column. SBG_TILE_FAILED and SBG_TILE_CANCELLED with the reason. */
SBG_API int32_t sbg_tiles_get(sbg_tiles* tiles, int32_t x, int32_t z, const sbg_tile** out);
/* Called once, from any thread and maybe before the call returns; the tile is the callee's to give back. Without one `result` and `why` say it. */
typedef void (*sbg_tile_done_fn)(void* user, int32_t result, const sbg_tile* tile, const char* why);
SBG_API int32_t sbg_tiles_ask(sbg_tiles* tiles, int32_t x, int32_t z, sbg_tile_done_fn done, void* user);

SBG_API void sbg_tiles_keep(sbg_tiles* tiles, int32_t keep);
/* It may grow up to `most` when it asks again for what it has just dropped; 0: never. */
SBG_API void sbg_tiles_grow(sbg_tiles* tiles, int32_t most);
SBG_API int32_t sbg_tiles_kept(sbg_tiles* tiles);

/* Until _end, what this thread asks for can wait behind this priority. May be nested. */
SBG_API void sbg_tiles_defer(int32_t priority);
SBG_API void sbg_tiles_defer_end(void);

/* How long work that is not urgent should wait before it asks again, 0 for no longer: until nothing urgent was asked for during `quiet_ms`, but
 * `most_ms` at most, of which `waited_ms` are over. */
SBG_API int64_t sbg_model_wait_more(sbg_model* model, int64_t quiet_ms, int64_t waited_ms, int64_t most_ms);

/* Tiles that somebody else makes. Each fetch is answered once by sbg_tile_answer or sbg_tile_refuse, from any thread, or not at all after
 * `unwanted` was called for it. */
typedef void (*sbg_tile_fetch_fn)(void* user, int64_t request, int64_t seed, int32_t x, int32_t z, int32_t lod, int32_t priority);
typedef void (*sbg_tile_unwanted_fn)(void* user, int64_t request);
SBG_API sbg_tiles* sbg_tiles_create_from(sbg_tile_fetch_fn fetch, sbg_tile_unwanted_fn unwanted, void* user, int64_t seed, int32_t lod, int32_t priority, int32_t size, int32_t keep);
SBG_API void sbg_tile_answer(int64_t request, const sbg_tile* tile);
SBG_API void sbg_tile_refuse(int64_t request, int32_t result, const char* why);

/* ---- What is read out of them --------------------------------------------------------------------------------------------------------------- */

/* The tile of a column, which stays the source's own; NULL when it could not get it. */
typedef const sbg_tile* (*sbg_tile_at_fn)(void* user, int32_t x, int32_t z);
typedef struct sbg_tile_source {
    sbg_tiles* tiles; /* or NULL, and the two below */
    sbg_tile_at_fn at;
    void* user;
} sbg_tile_source;

typedef struct sbg_tile_column {
    int32_t height; /* inside the world */
    int32_t biome;  /* the game's, after `rule`; the model's without one */
    int32_t water;
    int32_t river_floor;
    int32_t river_roof;
    int32_t river_flow;
} sbg_tile_column;
SBG_API int32_t sbg_tile_column_get(const sbg_tile_source* from, const sbg_tile_rule* rule, int32_t x, int32_t z, sbg_tile_column* out);
/* Whether the sample that block lies in is open sea. */
SBG_API int32_t sbg_tile_is_sea(const sbg_tile_source* from, int32_t lod, int64_t x, int64_t z);

/* The far terrain's calls: they take the priority of their distance, and none waits once it was closed. */
typedef struct sbg_far_land sbg_far_land;
SBG_API sbg_far_land* sbg_far_land_create(void);
SBG_API void sbg_far_land_destroy(sbg_far_land* far);
SBG_API void sbg_far_land_open(sbg_far_land* far); /* it is, when it is new */
SBG_API void sbg_far_land_close(sbg_far_land* far);

/* A world of the model, for sbg_terrain_desc: `sbg_daedalus_columns` is its `columns`, and this what it is called with. With a level of detail
 * above 1 (up to 32) a sample stands for all its blocks. */
typedef struct sbg_daedalus_world {
    sbg_model* model; /* has to be started before */
    sbg_far_land* far; /* may be NULL */
    int64_t seed;
    int32_t scale;
    int32_t layout;
    int32_t curve;
    int32_t shade;
} sbg_daedalus_world;
/* What it fills in is good until its `close`; the memory goes with the model. */
SBG_API int32_t sbg_daedalus_columns(void* world, int32_t lod, sbg_profiles* out);
/* The same over any tiles; `close` closes those of a cache too. Free it with _destroy when nobody can call it any more. */
typedef struct sbg_tile_profiles sbg_tile_profiles;
SBG_API sbg_tile_profiles* sbg_tile_profiles_create(const sbg_tile_source* from, int32_t lod, const sbg_tile_rule* rule, sbg_far_land* far, sbg_profiles* out);
SBG_API void sbg_tile_profiles_destroy(sbg_tile_profiles* profiles);

/* ---- The parts, for tools and tests --------------------------------------------------------------------------------------------------------- */

/* Tiles on disk: <root>/<namespace>/s<seed>_x<x>_z<z>_l<lod>.tile, the last used ones up to a number of bytes. `planes` are int16, one after
 * the other, `surface` the channels' bytes in the order of their names. */
typedef struct sbg_tile_store sbg_tile_store;
typedef struct sbg_tile_file {
    int32_t rows;
    int32_t cols;
    int32_t planes;
    int32_t channels;
    const int16_t* values;
    const char* const* names;
    const uint8_t* surface;
} sbg_tile_file;
SBG_API sbg_tile_store* sbg_tile_store_create(const char* root, const char* const* namespaces, int32_t count, int64_t bytes);
SBG_API void sbg_tile_store_destroy(sbg_tile_store* store);
SBG_API int32_t sbg_tile_store_put(sbg_tile_store* store, int32_t world, int64_t seed, int32_t x, int32_t z, int32_t lod, const sbg_tile_file* tile);
/* SBG_NONE when it is not there or broken. What it points to is the calling thread's until its next call. */
SBG_API int32_t sbg_tile_store_get(sbg_tile_store* store, int32_t world, int64_t seed, int32_t x, int32_t z, int32_t lod, int32_t planes, sbg_tile_file* out);
SBG_API int32_t sbg_tile_store_stats(sbg_tile_store* store, char* out, int32_t cap);
SBG_API int32_t sbg_tile_namespace(const char* world_config, const char* model_id, const char* export_key, char* out, int32_t cap);

/* The surface channel of this name, SBG_NONE for an unknown one. */
SBG_API int32_t sbg_surface_slot(const char* name);

/* Pins: "name=sha256" a line. */
SBG_API int32_t sbg_nvrtc_verify(const char* folder, const char* pins);
SBG_API int32_t sbg_nvrtc_unpack(const char* wheel, const char* folder, const char* pins);
/* Text result, lines: the library, the address, its SHA-256, its size, the pins. SBG_NONE where there is none. */
SBG_API int32_t sbg_nvrtc_wheel(const char* os, const char* arch, char* out, int32_t cap);

/* What the setup would do its work for. `files` and `facts` are "role=text" a line, `stamp` the file of an earlier one or NULL. Text result: the
 * fingerprint, then its parts and its records as "part.role=..." and "file.role=...". With `write` they become the new stamp. */
SBG_API int32_t sbg_setup_fingerprint(const char* files, const char* facts, const char* stamp, const char* write, char* out, int32_t cap);

/* Of lines "name, MiB" from nvidia-smi the card the model would use, and whether that and the rest are enough. */
SBG_API int32_t sbg_machine_judge(const char* smi, int64_t ram_mib, int32_t cpus, sbg_machine* out);

enum { SBG_LANES = 0, SBG_HOST_CACHE_BYTES, SBG_POOL_KEEP_BYTES, SBG_DISK_CACHE_BYTES };
/* What the pipeline is opened with. */
SBG_API int64_t sbg_model_setting(sbg_model* model, int32_t which);
SBG_API int32_t sbg_lanes_for(int64_t vram_mib, int64_t ram_mib);
SBG_API int64_t sbg_host_cache_for(int64_t ram_mib);

#ifdef __cplusplus
}
#endif
