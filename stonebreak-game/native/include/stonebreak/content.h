/* Blocks and items: what their files say (.sbo), the tables the game makes of them, and hot reload (#479).
 *
 * A file never changes once it is read, and neither does a table. What a function or a struct points to stays until sbg_content_destroy (a file
 * on its own: until sbg_sbo_drop), also after a hot reload, which keeps the old files: it is for development. So any thread may read. */
#pragma once

#include "stonebreak/game.h"

#ifdef __cplusplus
extern "C" {
#endif

/* ---- The game's data in an .sbo (the "stonebreak:gameplay" extension) ------------------------------------------------------------------
 * A part the file does not have is NULL. A part that is malformed counts as not there, and a bad recipe, drop or shape row is left out; the
 * log says so. */

typedef struct sbg_properties {
    int32_t number;        /* the id saves and packets have; -1: none */
    float hardness;        /* seconds to break it by hand */
    int32_t solid;
    int32_t breakable;
    int32_t atlas_x;       /* -1: no icon there */
    int32_t atlas_y;
    int32_t flower;
    int32_t stackable;
    int32_t max_stack;
    int32_t placeable;
    int32_t required_tier; /* of a tool that is to be any help */
    int32_t facing;        /* it turns to face whoever places it */
    const char* category;  /* or NULL */
    const char* material;  /* lower case, or NULL: no tool helps */
} sbg_properties;

typedef struct sbg_ingredient {
    const char* item; /* an object id, or "#" and a dictionary's */
    int32_t count;
    int32_t reserved;
} sbg_ingredient;

typedef struct sbg_recipe {
    const sbg_ingredient* ingredients; /* each item once */
    int32_t ingredient_count;
    int32_t output_count;
    int32_t always_succeeds;
    int32_t reserved;
} sbg_recipe;

typedef struct sbg_smelting {
    const char* input;
    int32_t output_count;
    int32_t reserved;
} sbg_smelting;

typedef struct sbg_fuel {
    const char* ingredient; /* as in a recipe */
    int32_t burn_ticks;
    int32_t reserved;
} sbg_fuel;

typedef struct sbg_fuel_table { /* there, maybe empty */
    const sbg_fuel* entries;
    int32_t count;
    int32_t reserved;
} sbg_fuel_table;

typedef struct sbg_drop {
    const char* object;
    int32_t min;
    int32_t max;
    float chance;
    int32_t reserved;
} sbg_drop;

typedef struct sbg_tool_drops {
    const char* tool; /* an item's object id */
    const sbg_drop* drops;
    int32_t count;
    int32_t reserved;
} sbg_tool_drops;

typedef struct sbg_drops { /* there, maybe empty: it drops nothing */
    const sbg_drop* drops;
    const sbg_tool_drops* by_tool; /* instead of the above, for that tool */
    int32_t count;
    int32_t by_tool_count;
} sbg_drops;

typedef struct sbg_tool {
    const char* tool_class;
    const char* const* materials;
    int32_t material_count;
    int32_t tier;
    float speed;         /* what the hardness is multiplied with: less is faster */
    int32_t durability;  /* 0: not said */
    float attack_damage; /* negative: not said */
    int32_t reserved;
} sbg_tool;

/* `count` dice of `sides` and `bonus`; no dice: `bonus` alone. */
typedef struct sbg_dice {
    int32_t count;
    int32_t sides;
    float bonus;
} sbg_dice;

typedef struct sbg_weapon {
    const char* group;
    const char* damage_type;
    sbg_dice dice;
    float swing_seconds;
} sbg_weapon;

/* The neighbours a shape can ask about; the first six in the order of the mesher's faces. */
enum {
    SBG_UP = 0, SBG_DOWN = 1, SBG_NORTH = 2, SBG_SOUTH = 3, SBG_EAST = 4, SBG_WEST = 5,
    SBG_NORTHEAST = 6, SBG_NORTHWEST = 7, SBG_SOUTHEAST = 8, SBG_SOUTHWEST = 9, SBG_SIDES = 10
};
enum { SBG_TEST_FULL_CUBE = 0, SBG_TEST_SAME = 1, SBG_TEST_TAG = 2 };

typedef struct sbg_condition {
    int32_t side;
    int32_t test;
    const char* tag; /* of SBG_TEST_TAG */
    int32_t negate;
    int32_t reserved;
} sbg_condition;

typedef struct sbg_part { /* one of the file's own states, drawn when all of the conditions hold */
    const char* state;
    const sbg_condition* when; /* by side, each at most once */
    const float* boxes;        /* 6 each: min x y z, max x y z, in the cell */
    int32_t condition_count;
    int32_t box_count;
} sbg_part;

typedef struct sbg_held_point {
    const char* name;
    float position[3];
    float rotation[3];
} sbg_held_point;

typedef struct sbg_held { /* how it sits in a hand */
    const char* socket;
    const sbg_held_point* points; /* in the order of the file */
    float position[3];
    float rotation[3]; /* degrees, x y z */
    float scale;
    int32_t point_count;
} sbg_held;

typedef struct sbg_gameplay {
    const sbg_properties* properties;
    const sbg_recipe* recipes;
    const sbg_smelting* smelting;
    const sbg_fuel_table* fuel_table;
    const sbg_drops* drops;
    const sbg_tool* tool;
    const sbg_weapon* weapon;
    const char* const* dictionaries;
    const char* const* connect_tags;
    const sbg_part* parts;
    const sbg_held* held;
    int32_t recipe_count;
    int32_t smelting_count;
    int32_t burn_ticks; /* of the object itself; 0: it is no fuel */
    int32_t dictionary_count;
    int32_t connect_tag_count;
    int32_t part_count;
} sbg_gameplay;

/* From the JSON of the extension, for a file somebody else has read. NULL when it is no JSON object. */
SBG_API const sbg_gameplay* sbg_gameplay_read(const char* json);
SBG_API void sbg_gameplay_drop(const sbg_gameplay* gameplay);

/* A tier as a number or a name ("stone"): -1 when it is neither. The name of a tier is a text result. */
SBG_API int32_t sbg_tier_parse(const char* text);
SBG_API int32_t sbg_tier_name(int32_t tier, char* out, int32_t cap);
/* "stonebreak:wooden_planks", with or without "#", for people: "Wooden Planks". A text result. */
SBG_API int32_t sbg_dictionary_name(const char* id, char* out, int32_t cap);

/* ---- Files ------------------------------------------------------------------------------------------------------------------------------ */

enum { SBG_LAYER_OPAQUE = 0, SBG_LAYER_CUTOUT = 1, SBG_LAYER_TRANSLUCENT = 2 };

typedef struct sbg_sbo {
    const char* id;
    const char* name;
    const char* type;
    const void* file;             /* the engine's mct_file: models, pictures, states, sounds, FX */
    const sbg_gameplay* gameplay; /* NULL: none, or none that can be read */
    int32_t is_model;             /* 0: it is about a picture */
    int32_t render_layer;         /* the most see-through of what the file and the model's materials say */
    int32_t transparent;          /* it hides no neighbour's face */
    int32_t animated;             /* a state has a clip */
} sbg_sbo;

/* Counted: whoever holds a file longer than the content keeps it. */
SBG_API void sbg_sbo_keep(const sbg_sbo* sbo);
SBG_API void sbg_sbo_drop(const sbg_sbo* sbo);
/* Reads one; it is the caller's (sbg_sbo_drop). `name` is what messages call it. */
SBG_API const sbg_sbo* sbg_sbo_read(const void* bytes, int64_t size, const char* name);

/* ---- Loading ----------------------------------------------------------------------------------------------------------------------------
 * The files are assets of the engine's registry (mason/assets.h). A host with assets of its own shares its registry: it runs the loop and
 * passes on the jobs and events of types that are not its own. */

/* The file at `path` ("/sbo/blocks/SB_Stone.sbo") into `to`: 1. 0: there is none. Negative: it cannot be read, and `to` has why. */
typedef int32_t (*sbg_read_fn)(void* user, const char* path, sbg_bytes* to);
/* The paths of a folder's files that end with `suffix`, sorted, a zero after each. The same results. */
typedef int32_t (*sbg_list_fn)(void* user, const char* folder, const char* suffix, sbg_bytes* to);
/* Loads the asset of a mas_job of one of the host's own types. */
typedef void (*sbg_run_fn)(void* user, const void* job);

typedef struct sbg_host { /* its functions are called from any thread */
    void* user;
    sbg_read_fn read;
    sbg_list_fn list;
    sbg_run_fn run;
} sbg_host;

typedef struct sbg_content sbg_content;

/* `registry` is a mas_registry that outlives the content. Adds the content's asset types to it and loads nothing yet: the host first has to know
 * whom to pass their jobs to. */
SBG_API sbg_content* sbg_content_create(void* registry, const sbg_host* host);
/* When nothing of the registry runs any more (after mas_shutdown), and before it is destroyed. */
SBG_API void sbg_content_destroy(sbg_content* content);

/* A mas_job, a mas_event of a type that is not the host's: 1 = it was one of the content's, 0 = nobody's. */
SBG_API int32_t sbg_content_run(sbg_content* content, const void* job);
SBG_API int32_t sbg_content_handle(sbg_content* content, const void* event);

/* The number of the asset type of an .sbo by path, for a host's asset that is made from one. */
SBG_API int32_t sbg_content_sbo_type(const sbg_content* content);
/* The value of such an asset, as the host's load got to require it (`staged`: the new one, which has not landed yet), or as it is. The caller's
 * (sbg_sbo_drop). NULL when it has none. */
SBG_API const sbg_sbo* sbg_content_sbo(sbg_content* content, int64_t asset, int32_t staged);

/* Begins to load the files in the background. */
SBG_API int32_t sbg_content_start(sbg_content* content);
/* Waits for all files and makes the tables, the first time. Fails when a block or an item that the game itself names is missing. */
SBG_API int32_t sbg_content_load(sbg_content* content);

/* 1 when files were reloaded since the last sbg_content_take. */
SBG_API int32_t sbg_content_changed(const sbg_content* content);
/* Takes the reloaded files as far as a running game can: the same objects under the same numbers. What was added, removed or renumbered waits for
 * the next start, and so do the values in sbg_block and sbg_item; the log says which. */
SBG_API int32_t sbg_content_take(sbg_content* content);

/* ---- Tables ----------------------------------------------------------------------------------------------------------------------------- */

enum { SBG_BLOCKS = 0, SBG_ITEMS = 1 };

/* The files as they count now, in the order of their file names; an id that two have is the later one's. Returns how many. */
SBG_API int32_t sbg_content_files(sbg_content* content, int32_t kind, const sbg_sbo* const** out);
/* The file with an object id, or with a number. NULL when there is none: air, for one. */
SBG_API const sbg_sbo* sbg_content_file(sbg_content* content, int32_t kind, const char* id);
SBG_API const sbg_sbo* sbg_content_file_numbered(sbg_content* content, int32_t kind, int32_t number);

enum { /* sbg_block.rules */
    SBG_FLOWER = 1 << 0,
    SBG_HOLDS_WATER = 1 << 1,     /* its cell is full of water */
    SBG_GROWS_IN_WATER = 1 << 2,
    SBG_PASSES_SHOTS = 1 << 3,    /* arrows and spells fly through it */
    SBG_STAIRS = 1 << 4,
    SBG_SLAB = 1 << 5,
    SBG_WALL = 1 << 6,            /* corner walls too */
    SBG_CORNER_WALL = 1 << 7,
    SBG_LOG = 1 << 8,
    SBG_LEAVES = 1 << 9,
    SBG_HOLDS_TORCH = 1 << 10,
    SBG_UNIT_CUBE = 1 << 11,      /* it fills its cell and looks like a cube */
    SBG_FACES_PLACER = 1 << 12,   /* sbg_properties.facing */
    SBG_HAS_CLIPS = 1 << 13,      /* a state of its file has a clip: it is drawn by itself, not with the land */
    SBG_SHAPED = 1 << 14          /* how high it is depends on its cell: sbg_cell_height */
};

typedef struct sbg_block {
    const char* name;      /* "STONE" */
    const char* title;     /* "Stone" */
    const char* object;    /* "stonebreak:stone" */
    int32_t number;
    int32_t solid;
    int32_t breakable;
    int32_t atlas_x;
    int32_t atlas_y;
    float hardness;
    int32_t render_layer;
    int32_t transparent;
    int32_t animated;
    uint32_t rules;
    float height;          /* it collides up to here; without SBG_SHAPED, everywhere in its cell */
} sbg_block;

enum { /* in the order inventories are sorted by */
    SBG_CATEGORY_BLOCKS = 0, SBG_CATEGORY_TOOLS = 1, SBG_CATEGORY_MATERIALS = 2, SBG_CATEGORY_FOOD = 3, SBG_CATEGORY_DECORATIVE = 4
};

typedef struct sbg_item {
    const char* name;
    const char* title;
    const char* object;
    int32_t number;
    int32_t atlas_x;
    int32_t atlas_y;
    int32_t category;
    int32_t max_stack;
    int32_t reserved;
} sbg_item;

/* All of them; those the game names itself come first, in its order. After a reload blocks have other `rules` where the file
 * says so, in a new table; everything else stays what it was at the start. */
SBG_API int32_t sbg_content_blocks(sbg_content* content, const sbg_block** out);
SBG_API int32_t sbg_content_items(sbg_content* content, const sbg_item** out);

/* The state an item shows when its stack names none; NULL when it has no states. */
SBG_API const char* sbg_content_default_state(sbg_content* content, int32_t item);

#ifdef __cplusplus
}
#endif
