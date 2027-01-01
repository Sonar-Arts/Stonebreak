/* The world (#480): the cubes of blocks and what is kept with them, every way a cell changes, and what changes by itself: water, leaves, plants,
 * soil, furnaces and fires.
 *
 * The blocks themselves are in the engine's voxel world (cenda/voxel_world.h), which the host makes and hands over, with its stream. A world here
 * is the game's rules over it: one for a server, one for what a client sees, one for a scene or a test.
 *
 * A cell has a block, a raw state (stonebreak/blocks.h), and by its block water or snow. States are numbers in the voxel world, by the table of
 * names of the world (sbg_states); a text that holds more than how its block looks is kept whole with the cube.
 *
 * THREADS. One thread owns a world: it writes, ticks, and gets the host's calls. Blocks, states and sections may be read from any thread.
 * Nothing here is locked while the host is called, and the host may call back in.
 * After sbg_world_close everything reads as an empty world that takes no writes. */
#pragma once

#include "stonebreak/blocks.h"
#include "stonebreak/content.h"

#ifdef __cplusplus
extern "C" {
#endif

/* ---- Names of states -------------------------------------------------------------------------------------------------------------------- */

typedef struct sbg_states sbg_states;

/* A name got its number, on the thread that asked for it. */
typedef void (*sbg_state_named_fn)(void* user, int32_t number, const char* name);

enum { SBG_STATES_FIXED = 26 }; /* the stalagmites' states, 1 .. 26 in every world; the generator writes them */

/* `named` may be NULL. */
SBG_API sbg_states* sbg_states_create(sbg_state_named_fn named, void* user);
SBG_API void sbg_states_destroy(sbg_states* states);
/* The number of a name, which gets the next one when it is new; 0 for NULL and for blanks. */
SBG_API int32_t sbg_states_number(sbg_states* states, const char* name);
SBG_API int32_t sbg_states_find(const sbg_states* states, const char* name); /* 0 when it has none */
SBG_API const char* sbg_states_name(const sbg_states* states, int32_t number); /* NULL when nobody has it; stays as long as the table */
SBG_API int32_t sbg_states_count(const sbg_states* states);
/* All names become these, one after the other with a zero after each: a saved world's, or the server's. Refused unless they begin with the fixed
 * ones. Everybody hears of every name again. */
SBG_API int32_t sbg_states_replace(sbg_states* states, const char* names, int32_t count);
/* One name in a line. Loading returns 1, or 0 when there is no such file. */
SBG_API int32_t sbg_states_load(sbg_states* states, const char* path);
/* So that it is there after a power cut; nothing when it has not grown since it was last saved. */
SBG_API int32_t sbg_states_save(sbg_states* states, const char* path);

/* ---- A world ----------------------------------------------------------------------------------------------------------------------------- */

typedef struct sbg_world sbg_world;

enum {
    SBG_WORLD_SERVER = 0,  /* it decides, and things happen in it */
    SBG_WORLD_CLIENT = 1,  /* what a client has been sent; nothing happens by itself */
    SBG_WORLD_DETACHED = 2 /* without a stream: writing makes the cubes. For tests, tools and scenes */
};

/* What is stored for each cell beside its block (cv_layer_*). */
enum { SBG_LAYER_WATER = 0, SBG_LAYER_STATE = 1, SBG_LAYER_SNOW = 2 };

enum { /* sbg_world_host.cube */
    SBG_CUBE_INSTALLED = 0,
    SBG_CUBE_LEAVING = 1,   /* it will go with the next tick; nothing of it has been written down yet */
    SBG_CUBE_PENDING = 2,   /* ... its sections may be written now, for the last time */
    SBG_CUBE_STAYS = 3,     /* it was wanted again after all */
    SBG_CUBE_GONE = 4,
    SBG_CUBE_CHANGED = 5,
    SBG_CUBE_SAVING = 6,    /* write down what belongs to it, and keep it */
    SBG_CUBE_PREDICTED = 7, /* a client's world made it, before the server has said anything */
    SBG_COLUMN_READY = 8,   /* cy is 0 */
    SBG_COLUMN_UNREADY = 9
};

enum { /* sbg_world_host.happened: what the world did by itself, for those who have to be told */
    SBG_HAPPENED_BLOCK = 0, /* value: the block */
    SBG_HAPPENED_WATER = 1, /* value: the water, 0 .. 8 */
    SBG_HAPPENED_SNOW = 2,  /* value: the layers; 0: none any more */
    SBG_HAPPENED_BUSH = 3,  /* the state of a bush, of wheat, of tilled ground */
    SBG_HAPPENED_WHEAT = 4,
    SBG_HAPPENED_SOIL = 5,
    SBG_HAPPENED_META = 6   /* a facing or an animation state was set, by anybody */
};

typedef struct sbg_world_host {
    void* user;
    int64_t (*nanos)(void* user); /* the clock of play; what limits the work of a tick reads it */
    void (*cube)(void* user, int32_t what, int64_t cx, int64_t cy, int64_t cz);
    void (*mesh)(void* user, int32_t slot); /* of the stream, in this tick */
    void (*block)(void* user, int64_t x, int64_t y, int64_t z, int32_t before, int32_t now); /* any change of a block, except raw ones */
    void (*state)(void* user, int64_t x, int64_t y, int64_t z); /* a state was written */
    void (*happened)(void* user, int32_t what, int64_t x, int64_t y, int64_t z, int32_t value);
    /* A block broke by itself: what it leaves is the host's to make. `state` is its own, or NULL. */
    void (*broken)(void* user, double x, double y, double z, int32_t block, const char* state);
    void* (*physics)(void* user); /* the cp_world of this world, made when it is first needed; NULL when there is none any more */
} sbg_world_host;

typedef struct sbg_world_desc {
    sbg_content* content;
    sbg_states* states;
    void* voxels; /* cv_world*; the host's */
    int64_t min_y;
    int64_t max_y; /* not in it */
    int64_t chance; /* the seed of everything left to chance */
    int32_t mode;
    int32_t reserved;
    sbg_world_host host;
} sbg_world_desc;

SBG_API sbg_world* sbg_world_create(const sbg_world_desc* desc);
/* Forgets everything and touches neither the voxels, nor the stream, nor the physics, nor the host again. */
SBG_API void sbg_world_close(sbg_world* world);
SBG_API void sbg_world_destroy(sbg_world* world);
/* The physics of this world (cp_world*) was made, or is about to go: NULL. */
SBG_API void sbg_world_set_physics(sbg_world* world, void* physics);

/* The seed of a stream of chance, by its name; and every stream of this world from its beginning. */
SBG_API int64_t sbg_chance_seed(int64_t seed, const char* name);
SBG_API void sbg_world_chance_restart(sbg_world* world);

/* ---- Cells ------------------------------------------------------------------------------------------------------------------------------- */

enum { SBG_SET_FAILED = 0, SBG_SET_SAME = 1, SBG_SET_CHANGED = 2 };

/* Sets a block the way everything in the game does: what the old one kept goes, and water, leaves, plants and torches hear of it. Into air above
 * the ground a cube is made for it. `player`: a client's own player does it. `state` (or NULL) is written after the block. `before` gets the
 * old block when it changed. FAILED: out of the world, or its cube is not loaded. */
SBG_API int32_t sbg_world_set(sbg_world* world, int64_t x, int64_t y, int64_t z, int32_t block, int32_t player, const char* state, int32_t* before);
/* Nobody hears of it, only what the old block kept goes. 0 when its cube is not loaded. */
SBG_API int32_t sbg_world_set_raw(sbg_world* world, int64_t x, int64_t y, int64_t z, int32_t block);
/* Sets it for the simulation: as sbg_world_set, then `state` if there is one, and the host hears that it happened. 0 when it failed. */
SBG_API int32_t sbg_world_set_simulated(sbg_world* world, int64_t x, int64_t y, int64_t z, int32_t block);

/* The raw state: its number when the table has all of it, 0 for none, or SBG_STATE_TEXT: ask for the text. */
enum { SBG_STATE_TEXT = -3 };
SBG_API int32_t sbg_world_state_number(const sbg_world* world, int64_t x, int64_t y, int64_t z);
SBG_API int32_t sbg_world_state(const sbg_world* world, int64_t x, int64_t y, int64_t z, char* out, int32_t cap);
/* Writes a state; NULL or blanks: none. One without a ^ is the block's own and leaves the facing and anim of the cell, with one it is all of it. */
SBG_API int32_t sbg_world_state_set(sbg_world* world, int64_t x, int64_t y, int64_t z, const char* state);
/* Exactly this. */
SBG_API int32_t sbg_world_state_set_raw(sbg_world* world, int64_t x, int64_t y, int64_t z, const char* state);
/* SBG_NONE or north takes the facing away, NULL the anim. Fails for an anim that is none (sbg_state_storable). */
SBG_API int32_t sbg_world_facing_set(sbg_world* world, int64_t x, int64_t y, int64_t z, int32_t facing);
SBG_API int32_t sbg_world_anim_set(sbg_world* world, int64_t x, int64_t y, int64_t z, const char* anim);

/* Water as the rules have it: 0 a source, 1 .. 7 flowing, 8 falling, 9 .. 16 a river's surface and which way it runs (9 + the eighth of a turn from
 * +X). -1: no water, or not loaded. Plants in water stand in a source. */
enum { SBG_WATER_SOURCE = 0, SBG_WATER_LAST = 7, SBG_WATER_FALLING = 8, SBG_WATER_RIVER = 9 };
SBG_API int32_t sbg_world_water(const sbg_world* world, int64_t x, int64_t y, int64_t z);
SBG_API int32_t sbg_world_water_set(sbg_world* world, int64_t x, int64_t y, int64_t z, int32_t water); /* 0 when it is not loaded */
/* From and to what the voxel world stores for it. */
SBG_API int32_t sbg_water_of(int32_t stored);
SBG_API int32_t sbg_water_stored(int32_t water); /* SBG_ERROR for no water */
/* How high water of a level, 0 .. 8, stands in its cell. */
SBG_API float sbg_water_height(int32_t level);

/* Layers of snow, 1 .. 8; 1 where nothing is known of any. Setting: 0 takes them away, and then the host hears of a change. */
SBG_API int32_t sbg_world_snow(const sbg_world* world, int64_t x, int64_t y, int64_t z);
SBG_API int32_t sbg_world_snow_set(sbg_world* world, int64_t x, int64_t y, int64_t z, int32_t layers);

/* Torches about a cell that no longer holds them fall off; as sbg_torch_loose. Returns how many, and where. */
SBG_API int32_t sbg_world_drop_torches(sbg_world* world, int64_t x, int64_t y, int64_t z, int32_t gone, int64_t out[15]);
/* 1 when everything in the box is known: loaded, or air above the ground. */
SBG_API int32_t sbg_world_known(const sbg_world* world, int64_t x0, int64_t y0, int64_t z0, int64_t x1, int64_t y1, int64_t z1);

/* A cell's shape, its water or its snow is another one: what the physics kept of it is out of date. `physics` is a cp_world*. */
enum { SBG_TOUCHED_BLOCK = 0, SBG_TOUCHED_WATER = 1, SBG_TOUCHED_CELL = 2, SBG_TOUCHED_CUBE = 3 /* x y z are the cube's */ };
SBG_API void sbg_physics_touched(void* physics, int32_t what, int64_t x, int64_t y, int64_t z);
SBG_API void sbg_world_touched(sbg_world* world, int32_t what, int64_t x, int64_t y, int64_t z);

/* ---- What the engine is told about blocks ------------------------------------------------------------------------------------------------ */

/* 1 when the block stops the light of the sky. What is see-through by its file does not, whatever the player has set for leaves. */
SBG_API int32_t sbg_block_stops_sky(sbg_content* content, int32_t block);

/* How the blocks are drawn here: on a display by what was baked for them, else by their files alone. */
typedef struct sbg_looks {
    int32_t clear_leaves;  /* the player's setting: leaves are see-through */
    int32_t count;         /* of the two arrays, which are by block; what is missing counts as below */
    const int8_t* cube;    /* 1: a cube, 0: a model, -1: as its file says. NULL: all of them */
    const int8_t* relief;  /* 1: a cube that has a model too, for near by (CV_BLOCK_DETAIL). NULL: none */
} sbg_looks;
/* The flags of every block (CV_BLOCK_*), by number. Returns how many there are. */
SBG_API int32_t sbg_block_flags(sbg_content* content, const sbg_looks* looks, uint16_t* out, int32_t cap);
/* Tells a voxel world (cv_world*) of the layers, the blocks, the water, and which faces go unseen between neighbours. Again replaces all of it. */
SBG_API int32_t sbg_voxels_define(sbg_content* content, void* voxels, const sbg_looks* looks);

/* What the physics knows of blocks: the shape and the fluid of each cell. It fills the cache of one cp_world. */
enum { /* categories of shapes */
    SBG_BODY_SOLID = 1,        /* stops every body */
    SBG_BODY_PICK = 2,         /* something to aim at; sight ends there */
    SBG_BODY_DOOR_CELL = 4,    /* an animated block's cell: a block to creatures and drops; players and rays meet its model */
    SBG_BODY_PANEL = 8,        /* the model of a door, which the host keeps as a box: it stops players and rays */
    SBG_BODY_MODEL = 16,       /* the model of a torch: something to aim at */
    SBG_BODY_SCENE = 32,       /* a wall of a scene, no block */
    SBG_BODY_LEAVES = 64,      /* these two are in no mask of a body: for walks through a crown */
    SBG_BODY_LOG = 128,
    SBG_BODY_SHOT = 256        /* stops a shot though it stops no body: a bed, a campfire */
};
enum { /* what stops whom */
    SBG_STOPS_PLAYER = SBG_BODY_SOLID | SBG_BODY_PANEL,
    SBG_STOPS_MOB = SBG_BODY_SOLID | SBG_BODY_DOOR_CELL, /* drops too */
    SBG_STOPS_PICK = SBG_BODY_PICK | SBG_BODY_PANEL | SBG_BODY_MODEL,
    SBG_STOPS_SIGHT = SBG_STOPS_PICK | SBG_BODY_SCENE,
    SBG_STOPS_PROJECTILE = SBG_BODY_SOLID | SBG_BODY_SHOT | SBG_BODY_DOOR_CELL | SBG_BODY_PANEL | SBG_BODY_MODEL,
    SBG_STOPS_SHOT = SBG_BODY_SOLID | SBG_BODY_SHOT | SBG_BODY_PANEL | SBG_BODY_MODEL | SBG_BODY_SCENE /* aim and a creature's eye: through plants */
};
enum { SBG_FLUID_WATER = 1 };
typedef struct sbg_bodies sbg_bodies;
/* Over the cells of a world, or over somebody's own (`cells`, which are then lent to sbg_bodies_fill); one of the two. The world outlives it. */
SBG_API sbg_bodies* sbg_bodies_create(sbg_content* content, const sbg_world* world);
SBG_API void sbg_bodies_destroy(sbg_bodies* bodies);
/* The cp_fill_fn that fills from the world; its user is the sbg_bodies. */
SBG_API void* sbg_bodies_filler(void);
/* The cp_world it is for: shapes and fluids are defined in it as they come up. */
SBG_API void sbg_bodies_bind(sbg_bodies* bodies, void* physics);
SBG_API int32_t sbg_bodies_fill(sbg_bodies* bodies, const sbg_cells* cells, int64_t x0, int64_t y0, int64_t z0, int32_t sx, int32_t sy, int32_t sz,
                                uint16_t* shapes, uint16_t* fluids);

/* ---- Cubes: 32 blocks to each side ------------------------------------------------------------------------------------------------------- */

/* Every cube there is, 3 numbers each, bottom up, then along z, then along x. Returns how many there are. */
SBG_API int64_t sbg_world_cubes(const sbg_world* world, int64_t* out, int64_t cap);
SBG_API int32_t sbg_world_has_cube(const sbg_world* world, int64_t cx, int64_t cy, int64_t cz);
/* Makes the cube, full of air, where it is known that nothing else is there. 1 when it is there now. */
SBG_API int32_t sbg_world_need_cube(sbg_world* world, int64_t cx, int64_t cy, int64_t cz);
/* What the game keeps with a cube beside its blocks. One is asked of a world, or made by itself to read what was saved; either is the caller's
 * (sbg_cube_drop) and stays good when its cube goes. */
typedef struct sbg_cube sbg_cube;
SBG_API sbg_cube* sbg_cube_create(int64_t cx, int64_t cy, int64_t cz);
SBG_API sbg_cube* sbg_world_cube(const sbg_world* world, int64_t cx, int64_t cy, int64_t cz); /* NULL when it is not there */
SBG_API void sbg_cube_drop(sbg_cube* cube);
/* Its own data, bytes by name. Returns the size, SBG_NONE when there is none of that name. */
SBG_API int64_t sbg_cube_section(const sbg_cube* cube, const char* name, void* out, int64_t cap);
SBG_API int32_t sbg_cube_section_set(sbg_cube* cube, const char* name, const void* bytes, int64_t size); /* `size` < 0 takes it away */
/* All of it, as the voxel world has it (cv_cube_set_blob); then it is no longer dirty. Reading replaces everything; bytes that are none leave
 * nothing. */
SBG_API int64_t sbg_cube_bytes(sbg_cube* cube, void* out, int64_t cap);
SBG_API int32_t sbg_cube_bytes_set(sbg_cube* cube, const void* bytes, int64_t size);
/* Changed since it was last written down. */
SBG_API int32_t sbg_cube_dirty(const sbg_cube* cube);
SBG_API void sbg_cube_touch(sbg_cube* cube);
/* The raw state of a cell that is kept whole; `cell` is its number in the cube (CV_CELL_INDEX). */
SBG_API int32_t sbg_cube_text(const sbg_cube* cube, int32_t cell, char* out, int32_t cap);
SBG_API int32_t sbg_cube_text_set(sbg_cube* cube, int32_t cell, const char* raw);
typedef void (*sbg_text_visit_fn)(void* user, int32_t cell, const char* raw);
SBG_API int32_t sbg_cube_texts(const sbg_cube* cube, sbg_text_visit_fn visit, void* user);
typedef void (*sbg_cell_visit_fn)(void* user, int64_t x, int64_t y, int64_t z, const char* state);
/* Every cell of a cube that has a state, in the world it is from; `raw`: with facing and anim, else the blocks' own. */
SBG_API int32_t sbg_world_states(const sbg_world* world, const sbg_cube* cube, int32_t raw, sbg_cell_visit_fn visit, void* user);

/* The world for the rules of stonebreak/blocks.h that ask about cells; it stays as long as the world. */
SBG_API const struct sbg_cells* sbg_world_cells(sbg_world* world);

/* ---- What the world does by itself ------------------------------------------------------------------------------------------------------- */

/* One tick of the stream (cv_stream*): cubes come and go, and meshes are handed out. So many at most (cv_budget); 0 or less: as many as there are. */
SBG_API int32_t sbg_world_stream(sbg_world* world, void* stream, int32_t installs, int32_t meshes, int64_t mesh_bytes, int32_t unloads);
/* A cube goes and comes back with what was written down of it, or comes for the first time, as if a stream had said so: for tests and tools. */
SBG_API int32_t sbg_world_reload(sbg_world* world, int64_t cx, int64_t cy, int64_t cz);
/* All that is loaded goes and comes back in the order of sbg_world_cubes, and chance begins anew: for recordings, which must not depend on the
 * order in which land loads. */
SBG_API int32_t sbg_world_settle(sbg_world* world);
/* Writes what the game keeps of every cube into the voxel world, for a save. `closing`: the host is not asked any more. */
SBG_API int32_t sbg_world_flush(sbg_world* world, int32_t closing);

enum {
    SBG_SYSTEM_WATER = 0, SBG_SYSTEM_LEAVES = 1, SBG_SYSTEM_SAPLINGS = 2, SBG_SYSTEM_BUSHES = 3, SBG_SYSTEM_KELP = 4, SBG_SYSTEM_SOIL = 5,
    SBG_SYSTEM_WHEAT = 6, SBG_SYSTEMS = 7
};
/* So many seconds pass for water, leaves, plants and soil. */
SBG_API int32_t sbg_world_tick(sbg_world* world, float seconds);
/* So many of its ticks for one system alone. */
SBG_API int32_t sbg_world_advance(sbg_world* world, int32_t system, int32_t ticks);
/* What waits: cells of water, leaves about to fall, plants that grow, ground that is looked after. */
SBG_API int32_t sbg_world_waiting(const sbg_world* world, int32_t system);
/* The ticks a plant at a cell still needs, or -1. */
SBG_API int32_t sbg_world_remaining(const sbg_world* world, int32_t system, int64_t x, int64_t y, int64_t z);
/* Picks a ripe bush, which begins to bear again: 1; 0 when there is none. */
SBG_API int32_t sbg_world_pick_bush(sbg_world* world, int64_t x, int64_t y, int64_t z);
SBG_API int32_t sbg_bush_ticks(int32_t stage, float roll); /* how long a stage takes, by chance from 0 to 1; -1 for the last */

/* ---- What can grow where ----------------------------------------------------------------------------------------------------------------- */

SBG_API int32_t sbg_block_is_soil(sbg_content* content, int32_t block);    /* a sapling grows from it */
SBG_API int32_t sbg_block_is_sapling(sbg_content* content, int32_t block);
SBG_API int32_t sbg_block_is_washed_away(sbg_content* content, int32_t block); /* by water, which leaves its drop */
SBG_API int32_t sbg_world_can_root(const sbg_world* world, int32_t plant, int64_t x, int64_t y, int64_t z); /* seaweed or kelp */
SBG_API int32_t sbg_block_roots_on(sbg_content* content, int32_t plant, int32_t below);
SBG_API int32_t sbg_world_can_till(const sbg_world* world, int64_t x, int64_t y, int64_t z);
SBG_API int32_t sbg_world_till(sbg_world* world, int64_t x, int64_t y, int64_t z);
SBG_API int32_t sbg_world_can_sow(const sbg_world* world, int64_t x, int64_t y, int64_t z); /* wheat */

#ifdef __cplusplus
}
#endif
