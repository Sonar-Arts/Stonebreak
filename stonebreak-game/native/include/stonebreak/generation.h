/* How a world's land is asked for: seeds, shapes, biomes, heights, trees, animals, the spawn (#480). */
#pragma once

#include "stonebreak/content.h"
#include "stonebreak/world.h"

#ifdef __cplusplus
extern "C" {
#endif

/* ---- The trees that grow from saplings --------------------------------------------------------------------------------------------------- */

enum { SBG_TREE_OAK = 0, SBG_TREE_ELM, SBG_TREE_PINE, SBG_TREE_CYPRESS, SBG_TREE_DRY_OAK };

typedef struct sbg_tree_cell { /* from the trunk's base */
    int32_t x;
    int32_t y;
    int32_t z;
    int32_t block;
} sbg_tree_cell;

/* The tree of a place, which is always the same one, in the order its cells are to be written. Leaves that no log would hold are not in it. Writes
 * at most `cap` cells and returns how many there are: none where it would reach out of the world. */
SBG_API int32_t sbg_tree_cells(sbg_content* content, int32_t species, int32_t x, int32_t y, int32_t z, sbg_tree_cell* out, int32_t cap);

/* ---- What a world's land is made with: chosen when the world is made, and kept ------------------------------------------------------------- */

#define SBG_MIN_Y (-384)
#define SBG_MAX_Y 640 /* not in it */
#define SBG_SEA_LEVEL 64
#define SBG_NO_WATER INT32_MIN /* the water level of dry land */

enum { SBG_TERRAIN_STANDARD = 0 /* noise */, SBG_TERRAIN_MODEL = 1 /* the tiles of the terrain model */ };

/* Height curves, sets of features and Standard shapes go by the numbers that saves have; of worlds saved without one they are the OLDEST. */
enum {
    SBG_CURVES = 2, SBG_OLDEST_CURVE = 1, SBG_CURRENT_CURVE = 2,
    SBG_FEATURE_SETS = 6, SBG_OLDEST_FEATURES = 0, SBG_CURRENT_FEATURES = 5,
    SBG_SHAPES = 3, SBG_OLDEST_SHAPE = 1, SBG_CURRENT_SHAPE = 3,
    SBG_CLIMATE_LAYOUTS = 3, SBG_DEFAULT_CLIMATE_LAYOUT = 0
};

/* A height curve at a scale (sbg_terrain_scale_name): metres of height to blocks. */
typedef struct sbg_curve {
    double metres;       /* that a block is wide at this scale */
    double rates[4];     /* metres per block of height: ocean, lowland, midland, highland */
    double knots[5];     /* metres: the lowland's top, the highland's base, half the width of the blends at shore, midland and highland */
    double shelf_rate;   /* the bands of the sea, from the waterline down: shallows, shelf, the deep; a rate of 0 is none */
    double shelf_base;
    double shelf_blend;
    double shallow_rate;
    double shallow_base;
    double shallow_blend;
} sbg_curve;
SBG_API int32_t sbg_height_curve(int32_t scale, int32_t curve, sbg_curve* out);

/* A curve's number as saves and hooks write it, "2" or "V2": SBG_NONE for anything else. */
SBG_API int32_t sbg_height_curve_parse(const char* text);

/* What the generator does in a world besides its heights. A world keeps its set, because it would show where explored land ends. */
typedef struct sbg_features {
    int32_t number;
    int32_t boulders;     /* this to vegetation: of worlds of the terrain model */
    int32_t rock_bank;    /* the file of shapes they are made from, worldgen/rocks/rock_bank_v<n>.sbrb */
    int32_t land_surface; /* rock, scree and broken ground where the model has them */
    int32_t vegetation;   /* trees and plants where the model has them */
    int32_t open_land;    /* ... and meadows between */
    int32_t shade;        /* there is the Shade, in Standard worlds too */
} sbg_features;
SBG_API int32_t sbg_feature_sets(const sbg_features** out); /* by number; returns how many */

typedef struct sbg_shape_version { /* of the Standard generator */
    int32_t number;
    int32_t curve;
    int32_t surface;   /* with all of the above, from channels the generator makes itself */
    int32_t rock_bank;
} sbg_shape_version;
SBG_API int32_t sbg_standard_shapes(const sbg_shape_version** out); /* from 1 on */

/* A world's generator by its name in saves, "STANDARD" or "DIFFUSION", in any case: SBG_TERRAIN_*, SBG_NONE for anything else. */
SBG_API int32_t sbg_terrain_type_parse(const char* name);

/* The terrain model a world was made with: the folder it was in, and the content_id of its release (none: ""). Text results: the folder as it is
 * kept, and what players are told. */
SBG_API int32_t sbg_model_ref_path(const char* path, char* out, int32_t cap);
SBG_API int32_t sbg_model_ref_title(const char* path, const char* content_id, char* out, int32_t cap);

/* Text results: how the terrain model spells a climate layout, or with `label` what menus show. */
SBG_API int32_t sbg_climate_layout_name(int32_t layout, int32_t label, char* out, int32_t cap);
SBG_API int32_t sbg_climate_layout_parse(const char* text); /* either, in any case; SBG_NONE for anything else */

#define SBG_SHADE_CHANCE 0.03 /* of a region to be the Shade's */
/* Whether a block lies in a region that is the Shade's; the land there has to be fit for it too. */
SBG_API int32_t sbg_shade_region(int64_t seed, int64_t x, int64_t z);

/* ---- Columns from somewhere else: the terrain model's tiles ------------------------------------------------------------------------------ */

/* Fills the sbw_column_profile of 32 x 32 columns (stonebreak/worldgen.h), which comes with no data in `surface` and zeros in the rest: 1, or 0
 * when it cannot. From any thread of the generator's, several at once; it may wait. It must not ask the generator for anything. */
typedef int32_t (*sbg_profile_fn)(void* user, int64_t cx, int64_t cz, void* profile);

typedef struct sbg_profiles {
    void* user;
    sbg_profile_fn fill;
    void (*resize)(void* user, int32_t tiles, int32_t most); /* how many tiles are worth keeping, and how many at most; may be NULL */
    void (*close)(void* user); /* nobody asks any more: those that wait give up. Once, before the generator goes; may be NULL */
} sbg_profiles;

/* ---- A world's land ---------------------------------------------------------------------------------------------------------------------- */

/* The land is made by libstonebreak_worldgen (stonebreak/worldgen.h). `function` is any function of it, as with sbg_engine. Once, before
 * everything below. */
SBG_API int32_t sbg_worldgen(const void* function);

/* What the functions of a terrain and a generator return once it is closing. */
enum { SBG_CLOSED = -4 };

enum { /* sbg_terrain_desc.without: for comparisons; never kept with a world */
    SBG_WITHOUT_SHADE = 1, SBG_WITHOUT_BOULDERS = 2, SBG_WITHOUT_LAND_SURFACE = 4, SBG_WITHOUT_VEGETATION = 8,
    SBG_WITHOUT_COARSE = 16,     /* everything from exact tiles */
    SBG_WITHOUT_TILE_BUDGET = 32 /* somebody else says how many exact tiles are kept */
};

typedef struct sbg_terrain_desc {
    int64_t seed;
    int32_t type;     /* SBG_TERRAIN_* */
    int32_t scale;    /* of sbg_terrain_scale_name */
    int32_t layout;   /* and `curve`: of the terrain model's worlds */
    int32_t curve;
    int32_t features;
    int32_t shape;    /* of Standard worlds */
    int32_t without;
    int32_t reserved;
    sbg_states* states; /* the world's; the generator writes some of them. NULL: a new one's */
    void* user;
    /* Of worlds of the terrain model: their columns, exact ones for lod 1, else one sample for lod x lod blocks. 1, or 0 when there are none. */
    int32_t (*columns)(void* user, int32_t lod, sbg_profiles* out);
} sbg_terrain_desc;

typedef struct sbg_terrain sbg_terrain;
typedef struct sbg_generator sbg_generator;

/* The sbw_gen_config such a world's generator gets, without its columns. Its block flags stay until the next call on this thread. */
SBG_API int32_t sbg_terrain_config(sbg_content* content, const sbg_terrain_desc* world, void* config);
/* NULL when it cannot be made. */
SBG_API sbg_terrain* sbg_terrain_create(sbg_content* content, const sbg_terrain_desc* world);
/* Turns away who asks from now on, lets go who waits for columns, and returns when the last one is out. The engine's stream and its far terrain
 * have to end before. Afterwards everything here answers SBG_CLOSED. Any thread, and again. */
SBG_API void sbg_terrain_close(sbg_terrain* terrain);
SBG_API void sbg_terrain_destroy(sbg_terrain* terrain); /* closes it too */
SBG_API sbg_generator* sbg_terrain_generator(sbg_terrain* terrain); /* the exact one, which goes with the terrain */

/* count x count columns at (x0 + ix * stride, z0 + iz * stride), [ix * count + iz]. `carved`: after caves and ravines. All but the heights may be
 * NULL. A tree is (kind + 1) | height of the trunk << 8, or 0; the kinds are SBG_TREE_*. Steps of 8 blocks and more may be answered from coarse
 * columns. */
SBG_API int32_t sbg_terrain_sample(sbg_terrain* terrain, int64_t x0, int64_t z0, int32_t count, int32_t stride, int32_t carved, int32_t* heights,
                                   int32_t* water, uint16_t* surface, int32_t* trees);
/* For the weather: the height of the land, or of the water on it, from the coarsest columns there are. */
SBG_API int32_t sbg_terrain_relief(sbg_terrain* terrain, int64_t x0, int64_t z0, int32_t count, int32_t stride, int32_t* heights);
/* ... and its biomes, SBG_BIOME_*. */
SBG_API int32_t sbg_terrain_biomes(sbg_terrain* terrain, int64_t x0, int64_t z0, int32_t count, int32_t stride, int32_t* biomes);

/* The far terrain begins `inner` blocks away and ends at `outer`; its cells of 2^k blocks begin at 2^k * blocks_per_cell. As many tiles are kept
 * as it needs. */
SBG_API int32_t sbg_terrain_ring(sbg_terrain* terrain, int32_t inner, int32_t outer, int32_t blocks_per_cell);
/* Before the engine's far terrain asks the generator (cv_lod_source). */
SBG_API int32_t sbg_terrain_far_open(sbg_terrain* terrain);
/* Names the land for what is kept of it. In worlds of the terrain model ":" and what names the model's tiles has to follow, or ":offline". */
SBG_API int32_t sbg_terrain_tag(const sbg_terrain* terrain, char* out, int32_t cap);

typedef struct sbg_far { /* of a cv_lod_source */
    int64_t version;
    int32_t carve_level;
    int32_t tree_level;
    int32_t keep;
    int32_t reserved;
} sbg_far;
SBG_API int32_t sbg_terrain_far(const sbg_terrain* terrain, int32_t quality, const char* tag, sbg_far* out);

/* A generator alone, of a sbw_gen_config; `columns` for SBW_KIND_PROFILE. Its functions are those of worldgen.h behind the same gate. */
SBG_API sbg_generator* sbg_generator_create(const void* config, const sbg_profiles* columns);
SBG_API void sbg_generator_destroy(sbg_generator* generator);
SBG_API void sbg_generator_close(sbg_generator* generator);
SBG_API int32_t sbg_generator_closing(const sbg_generator* generator);
SBG_API int32_t sbg_generator_inside(const sbg_generator* generator); /* how many calls are in it */
/* The cv_generator for the engine; NULL once it is closing. */
SBG_API const void* sbg_generator_table(const sbg_generator* generator);

typedef struct sbg_column { /* a sbw_column_info */
    int32_t height;        /* the first y above the ground */
    int32_t carved_height; /* ... after caves and ravines */
    int32_t water;         /* the first y above the water, or SBG_NO_WATER */
    int32_t biome;
    int32_t surface;       /* the block on top */
    int32_t pool_depth;
    int32_t tree;
    int32_t top;
    float temperature;
    float moisture;
} sbg_column;
SBG_API int32_t sbg_generator_column(sbg_generator* generator, int64_t x, int64_t z, sbg_column* out);
SBG_API int32_t sbg_generator_sample(sbg_generator* generator, int64_t x0, int64_t z0, int32_t count, int32_t stride, int32_t carved, int32_t* heights,
                                     int32_t* water, uint16_t* surface, int32_t* trees);
/* 1, or 0 where it is not known. 1024 each. */
SBG_API int32_t sbg_generator_surface(sbg_generator* generator, int64_t cx, int64_t cz, int64_t* sky, int64_t* top);
SBG_API int32_t sbg_generator_preview(sbg_generator* generator, int64_t x, int64_t z, int32_t hydro, int32_t* ints, float* fields);
SBG_API int32_t sbg_generator_lod_coarse(sbg_generator* generator, int32_t min_cell, sbg_generator* coarse);
/* In a call for columns: how far away the far terrain wants them, in blocks; -1 when it is not the far terrain that asks. */
SBG_API int32_t sbg_far_distance(void);

/* ---- The far terrain --------------------------------------------------------------------------------------------------------------------- */

enum { SBG_LOD_QUALITIES = 4, SBG_DEFAULT_LOD_QUALITY = 1, SBG_LOD_LEVELS = 8 /* the coarsest; its nodes are 8192 blocks wide */ };

typedef struct sbg_lod_quality {
    const char* name;  /* "MEDIUM", as the settings have it */
    const char* label; /* "Medium" */
    int32_t blocks_per_cell; /* cells of 2^k blocks begin 2^k times this far away, so that none ever looks larger than another */
    int32_t tree_level;      /* the coarsest level with trees */
    int32_t carve_level;     /* ... with caves and ravines */
    int32_t reserved;
} sbg_lod_quality;
SBG_API int32_t sbg_lod_qualities(const sbg_lod_quality** out);
SBG_API int32_t sbg_lod_quality_parse(const char* name); /* in any case; the default for anything else */

typedef struct sbg_lod_bands { /* of a cv_lod_policy */
    int32_t blocks_per_cell;
    int32_t level;   /* the coarsest that is drawn */
    int32_t standby; /* nodes of loaded land from here on are kept ready to be drawn */
} sbg_lod_bands;
/* Out to `radius`, when the near land reaches to `near_reach`. */
SBG_API void sbg_lod_policy(int32_t blocks_per_cell, int32_t radius, int32_t near_reach, sbg_lod_bands* out);
/* What is kept of the far terrain is thrown away when this is another number: of every block's name, number and flags (sbg_block_flags).
 * `clear_leaves`: as in sbg_looks. */
SBG_API int64_t sbg_lod_content_version(sbg_content* content, int32_t clear_leaves);

/* ---- Places on the land ------------------------------------------------------------------------------------------------------------------ */

enum { /* sbw_biome */
    SBG_BIOME_PLAINS = 0, SBG_BIOME_DESERT, SBG_BIOME_RED_SAND_DESERT, SBG_BIOME_SNOWY_PLAINS, SBG_BIOME_TUNDRA, SBG_BIOME_TAIGA, SBG_BIOME_STONY_PEAKS,
    SBG_BIOME_BEACH, SBG_BIOME_ICE_FIELDS, SBG_BIOME_BADLANDS, SBG_BIOME_MEADOW, SBG_BIOME_OCEAN, SBG_BIOME_SWAMP, SBG_BIOME_SHADE, SBG_BIOMES
};

/* What is asked about the land by who looks for a place on it. Lent for a call, whose thread gets the questions. */
typedef struct sbg_land {
    void* user;
    const sbg_world* world; /* for its cells; NULL: the next four are asked about them, which may be NULL otherwise */
    int32_t (*block)(void* user, int64_t x, int64_t y, int64_t z);   /* negative: nothing is there, not even air */
    int32_t (*still_water)(void* user, int64_t x, int64_t y, int64_t z); /* 1 for a source */
    int64_t (*surface)(void* user, int64_t x, int64_t z); /* the first y above everything that keeps the sky out; water does not */
    int64_t (*top)(void* user, int64_t x, int64_t z);     /* ... above everything that is not air */
    int32_t (*ready)(void* user, int64_t cx, int64_t cz); /* 1 when all there is to see of the column of cubes is loaded */
    /* Of the land as it was made, loaded or not (sbg_generator_column). */
    int32_t (*biome)(void* user, int32_t x, int32_t z); /* SBG_BIOME_*; SBG_NONE where the world has no land of its own yet */
    int32_t (*height)(void* user, int32_t x, int32_t z);
    int32_t (*made_water)(void* user, int64_t x, int64_t z); /* the first y above it, or SBG_NO_WATER */
} sbg_land;

/* Where players begin: dry land with more of it on all sides, near the middle of the world, or as far out as it takes, for the middle may be sea. */
typedef struct sbg_spawn_search sbg_spawn_search;
SBG_API sbg_spawn_search* sbg_spawn_search_create(int64_t seed, int32_t radius); /* the world's; 0: as far as ever */
SBG_API void sbg_spawn_search_destroy(sbg_spawn_search* search);

typedef struct sbg_spawn_place {
    int64_t x;
    int64_t y; /* where the feet are, by the land as it was made */
    int64_t z;
    int32_t radius;  /* how far out it looked, */
    int32_t attempt; /* and how often, over all calls */
} sbg_spawn_place;
/* The next one: 1, or 0 when there is none as far as it looks, with the middle of the world high up instead. */
SBG_API int32_t sbg_spawn_search_next(sbg_spawn_search* search, const sbg_land* land, sbg_spawn_place* out);

#define SBG_NO_STAND INT64_MIN
/* The highest y at or below `from` with ground under it and room for a player, in the blocks that are loaded; SBG_NO_STAND. */
SBG_API int64_t sbg_stand_below(sbg_content* content, const sbg_land* land, int64_t x, int64_t z, int64_t from);
/* A place of the search, once it is loaded: 1 and where exactly to stand, or 0 when it turned out to be a pit or under water. */
SBG_API int32_t sbg_spawn_accept(sbg_content* content, const sbg_land* land, double x, double y, double z, double out[3]);
/* The nearest such place to a column, itself first. */
SBG_API int32_t sbg_spawn_nearest(sbg_content* content, const sbg_land* land, int64_t x, int64_t z, int32_t radius, double out[3]);

/* The middle of the water of a column where bass live, in the lakes and rivers the land was made with, out of reach of the sea: 1, or 0. */
SBG_API int32_t sbg_fresh_water_spot(const sbg_land* land, int64_t x, int64_t z, double out[3]);

/* ---- Creatures: when and where they come, and when they go -------------------------------------------------------------------------------- */

enum { /* those that come by themselves */
    SBG_MOB_OTHER = 0, SBG_MOB_COW, SBG_MOB_CHICKEN, SBG_MOB_SHEEP, SBG_MOB_GOOSE, SBG_MOB_GOBLIN, SBG_MOB_VESTIGE, SBG_MOB_BASS
};

typedef struct sbg_spawn_player {
    double x;
    double y;
    double z;
    int32_t view;   /* how far they see, in 16 blocks */
    int32_t alive;  /* nothing comes for the dead, but nothing goes because of them either */
    int32_t number; /* whose it is */
    int32_t reserved;
} sbg_spawn_player;

typedef struct sbg_creature {
    double x;
    double y;
    double z;
    int32_t kind;
    int32_t called; /* by a command: it is no surplus */
    int32_t stays;  /* however far everybody is */
    int32_t reserved;
} sbg_creature;

typedef struct sbg_spawn_host { /* who has the creatures */
    void* user;
    int32_t (*players)(void* user, sbg_spawn_player* out, int32_t cap); /* returns how many there are */
    int32_t (*creatures)(void* user, sbg_creature* out, int32_t cap);   /* all that live, those of this tick too; returns how many */
    int32_t (*crowd)(void* user, double x, double y, double z); /* how many are within 5 blocks */
    int32_t (*night)(void* user);
    float (*fog)(void* user); /* the Shade's, 0 .. 1 */
    int32_t (*camp)(void* user, double x, double y, double z); /* 1 in a goblin camp's territory */
    /* Makes one: a number for the two below, or -1 when it could not be. `look`: of a cow. */
    int32_t (*place)(void* user, int32_t kind, int32_t look, double x, double y, double z);
    void (*turn)(void* user, int32_t placed, float yaw);
    void (*group)(void* user, const int32_t* placed, int32_t count); /* they came together */
    void (*remove)(void* user, int32_t creature); /* by its place in what `creatures` gave last */
} sbg_spawn_host;

enum { SBG_COW_LOOKS = 3 };

typedef struct sbg_spawner sbg_spawner; /* of a world */
SBG_API sbg_spawner* sbg_spawner_create(void);
SBG_API void sbg_spawner_destroy(sbg_spawner* spawner);
/* So many seconds pass. */
SBG_API int32_t sbg_spawner_tick(sbg_spawner* spawner, sbg_content* content, const sbg_land* land, const sbg_spawn_host* host, const sbg_random* random,
                                 float seconds);
/* How many animals the land the players see may have. */
SBG_API int32_t sbg_spawner_most(sbg_spawner* spawner, const sbg_land* land, const sbg_spawn_host* host);

/* The animals a column of cubes has from the beginning: once, when it is all there. `seed` is the world's. */
SBG_API int32_t sbg_animals_begin(sbg_content* content, const sbg_land* land, const sbg_spawn_host* host, int64_t seed, int64_t cx, int64_t cz);

#ifdef __cplusplus
}
#endif
