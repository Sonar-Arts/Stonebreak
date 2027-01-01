/* What a block is in its cell (#479): the texts that hold a cell's state, the space a block takes, and what it drops.
 *
 * A cell's RAW STATE is a text or none: "<payload>^<key>=<value>,...". The payload is the block's own ("door:state=Open;facing=EAST"), what comes
 * after the ^ is the world's and any block can have it: `facing`, which way its front points (none: north, as it was made), and `anim`, the state
 * an animated block shows. Saves, packets and the mesher have these texts, so none of them may ever read differently.
 *
 * Boxes are 6 floats: min x y z, max x y z. Half and stalagmite cells are in blocks; "in the cell" is [0, 1]. */
#pragma once

#include "stonebreak/content.h"

#ifdef __cplusplus
extern "C" {
#endif

/* ---- Any cell's state ------------------------------------------------------------------------------------------------------------------- */

/* Text results; SBG_NONE is a state that is none. `raw` and `payload` may be NULL. */
SBG_API int32_t sbg_state_payload(const char* raw, char* out, int32_t cap);
SBG_API int32_t sbg_state_meta(const char* raw, char* out, int32_t cap);
/* With a ^ even without meta, so that writing it replaces the cell's meta too: "exactly this". */
SBG_API int32_t sbg_state_whole(const char* raw, char* out, int32_t cap);
SBG_API int32_t sbg_state_compose(const char* payload, const char* meta, char* out, int32_t cap);
SBG_API int32_t sbg_state_get(const char* raw, const char* key, char* out, int32_t cap);
/* `value` NULL takes the key away. */
SBG_API int32_t sbg_state_with(const char* raw, const char* key, const char* value, char* out, int32_t cap);
/* The stored facing, or SBG_NONE. */
SBG_API int32_t sbg_state_facing(const char* raw);
/* North is stored as no facing at all, like SBG_NONE. */
SBG_API int32_t sbg_state_with_facing(const char* raw, int32_t facing, char* out, int32_t cap);
/* 1 when `value` may be an anim: words of letters, digits and _.-, 32 bytes at most. */
SBG_API int32_t sbg_state_storable(const char* value);

/* The part of a state that chooses the mesh, which is what stamps are named after. What changes without changing the look (a furnace's
 * contents) is not in it. SBG_NONE: the block's own look. */
SBG_API int32_t sbg_state_mesh_key(const char* raw, char* out, int32_t cap);
SBG_API int32_t sbg_state_facing_key(const char* variant, int32_t facing, char* out, int32_t cap);

/* ---- Turned blocks: the spiked wall, and every one with SBG_FACES_PLACER ---------------------------------------------------------------- */

SBG_API int32_t sbg_block_turns(sbg_content* content, int32_t block, const char* raw);
/* The state of a facing; SBG_NONE for a block that does not turn, and for one that needs none for it. */
SBG_API int32_t sbg_block_facing_state(sbg_content* content, int32_t block, int32_t facing, char* out, int32_t cap);
/* The turns a mesh key asks for, or -1 when it is none of the block's facings. */
SBG_API int32_t sbg_block_turns_of_key(sbg_content* content, int32_t block, const char* key);
/* The facing of a block that somebody who looks along (x, z) places: its front to them, a corner wall's open quarter. */
SBG_API int32_t sbg_block_placed_facing(sbg_content* content, int32_t block, float look_x, float look_z);
/* The state an animated block shows that is no door and no torch: the anim, else its own state's, else the file's. */
SBG_API int32_t sbg_block_shown_state(sbg_content* content, int32_t block, const char* raw, char* out, int32_t cap);

/* ---- Doors ------------------------------------------------------------------------------------------------------------------------------- */

typedef struct sbg_door {
    int32_t open;
    int32_t facing; /* its front; the closed panel rests on that edge of the cell */
} sbg_door;

/* Of a payload; anything unreadable is closed and faces north. */
SBG_API void sbg_door_parse(const char* payload, sbg_door* out);
SBG_API int32_t sbg_door_state(const sbg_door* door, char* out, int32_t cap);
/* As it is placed: closed, its front to whoever places it. */
SBG_API void sbg_door_placed(double placer_x, double placer_z, int32_t x, int32_t z, sbg_door* out);
/* Where the origin of the model, which is a corner, goes in the cell: then its turn is one about the cell's middle. x and z. */
SBG_API void sbg_door_anchor(const sbg_door* door, float out[2]);
/* A box of the model in the world. */
SBG_API void sbg_door_box(const sbg_door* door, const float model[6], int32_t x, int32_t y, int32_t z, float out[6]);

/* ---- Torches ----------------------------------------------------------------------------------------------------------------------------- */

typedef struct sbg_torch {
    int32_t side;       /* on a wall, which it faces away from; else on the ground */
    int32_t facing;
    int32_t support[3]; /* the block that holds it, from its cell */
} sbg_torch;

SBG_API void sbg_torch_parse(const char* payload, sbg_torch* out);
SBG_API int32_t sbg_torch_state(const sbg_torch* torch, char* out, int32_t cap);
/* On the ground, or on a wall and facing `facing`. */
SBG_API void sbg_torch_make(int32_t side, int32_t facing, sbg_torch* out);
/* On the face of a block with this normal: 1, or 0 for one that holds none (from below). */
SBG_API int32_t sbg_torch_on(int32_t nx, int32_t ny, int32_t nz, sbg_torch* out);
/* What is aimed at, in the world; and where it glows. */
SBG_API void sbg_torch_box(const sbg_torch* torch, int32_t x, int32_t y, int32_t z, float out[6]);
SBG_API void sbg_torch_ember(const sbg_torch* torch, int64_t x, int64_t y, int64_t z, double out[3]);

/* ---- The spiked wall --------------------------------------------------------------------------------------------------------------------- */

SBG_API int32_t sbg_palisade_facing(const char* payload); /* which way it leans; north when nothing says so */
SBG_API int32_t sbg_palisade_state(int32_t facing, char* out, int32_t cap);
/* The facing of one that is placed. `around`: the facings of the walls about it, [(dx + 1) * 3 + dz + 1], SBG_NONE where there is none; the one in
 * the middle is not read. It leans the most stretches to them the way they do, and of equals the one nearest to the look. */
SBG_API int32_t sbg_palisade_beside(float look_x, float look_z, const int32_t around[9]);
/* Which way a stretch along (ax, az) leans in one with this facing: x and z. */
SBG_API void sbg_palisade_lean(int32_t facing, int32_t ax, int32_t az, int32_t out[2]);

/* ---- Plants and soil: a stage is a number, from 0; SBG_NONE is none --------------------------------------------------------------------- */

SBG_API int32_t sbg_wheat_stage(const char* payload);
SBG_API int32_t sbg_wheat_state(int32_t stage, char* out, int32_t cap);
SBG_API int32_t sbg_soil_moisture(const char* payload); /* dry, 0, when nothing says so */
SBG_API int32_t sbg_soil_state(int32_t moisture, char* out, int32_t cap);

typedef struct sbg_bush {
    int32_t stage;      /* 0 .. 6; 6 is ripe */
    int32_t ticks_left; /* in the stage; -1: it waits to be picked */
} sbg_bush;

SBG_API int32_t sbg_bush_parse(const char* payload, sbg_bush* out); /* 1, or 0 when it names no stage */
SBG_API int32_t sbg_bush_stage_named(const char* name);
/* With the time, or the stage alone. */
SBG_API int32_t sbg_bush_state(const sbg_bush* bush, int32_t with_time, char* out, int32_t cap);

/* ---- Two halves in one cell: slabs one above the other, walls side by side -------------------------------------------------------------- */

typedef struct sbg_half {
    int32_t axis; /* 0 x, 1 y (slabs), 2 z */
    int32_t low;  /* the block toward the axis' negative end; 0: empty */
    int32_t high;
} sbg_half;

/* What a cell with this block and raw state holds: 1, or 0 when it is no slab or straight wall. */
SBG_API int32_t sbg_half_of(sbg_content* content, int32_t block, const char* raw, sbg_half* out);
/* The raw state of the cell; its block is the low one, or the only one. */
SBG_API int32_t sbg_half_state(sbg_content* content, const sbg_half* half, char* out, int32_t cap);
/* With `block` in its empty half: 1, or 0 when that cannot be. */
SBG_API int32_t sbg_half_filled(sbg_content* content, const sbg_half* half, int32_t block, sbg_half* out);
/* What a break aimed at one half leaves: two of a kind come off together. */
SBG_API void sbg_half_broken(const sbg_half* half, int32_t high, sbg_half* out);
/* The space it takes, and the space such a break takes away; in the cell. */
SBG_API void sbg_half_box(const sbg_half* half, float out[6]);
SBG_API void sbg_half_break_box(const sbg_half* half, int32_t high, float out[6]);
/* A player's edit of one half, as packets have it: "half:<axis>:<low>,<high>><low>,<high>". 1, or 0 for what no player can do. */
SBG_API int32_t sbg_half_edit_parse(sbg_content* content, const char* text, sbg_half* before, sbg_half* after);
SBG_API int32_t sbg_half_edit_text(const sbg_half* before, const sbg_half* after, char* out, int32_t cap);

/* ---- The world a rule asks about: sbg_world_cells (stonebreak/world.h), or somebody's own --------------------------------------------------- */

typedef int32_t (*sbg_cell_block_fn)(void* user, int64_t x, int64_t y, int64_t z); /* a block's number; negative: nothing is there, not even air */
typedef int32_t (*sbg_cell_state_fn)(void* user, int64_t x, int64_t y, int64_t z, sbg_bytes* raw); /* 1, or 0 for no state */
typedef float (*sbg_cell_snow_fn)(void* user, int64_t x, int64_t y, int64_t z); /* the height of the snow */
typedef void (*sbg_cell_set_fn)(void* user, int64_t x, int64_t y, int64_t z, int32_t block, const char* payload);
typedef int32_t (*sbg_cell_water_fn)(void* user, int64_t x, int64_t y, int64_t z); /* the level, 0 .. 8 (falling), or -1 for no water */

typedef struct sbg_cells { /* a function a rule has no use for may be NULL */
    void* user;
    sbg_cell_block_fn block;
    sbg_cell_state_fn state;
    sbg_cell_snow_fn snow;
    sbg_cell_set_fn set;
    sbg_cell_water_fn water;
} sbg_cells;

/* Whether a torch in this state, in this cell, has a block that holds it. */
SBG_API int32_t sbg_torch_supported(sbg_content* content, const sbg_cells* cells, int64_t x, int64_t y, int64_t z, const sbg_torch* torch);
/* 1 when the block at the cell can hold one. */
SBG_API int32_t sbg_torch_holder(sbg_content* content, const sbg_cells* cells, int64_t x, int64_t y, int64_t z);
/* The torches that the block of a cell held and holds no more, 3 numbers each. `gone`: it holds nothing although it is solid (a door that opened).
 * Returns how many; there are 5 at most. */
SBG_API int32_t sbg_torch_loose(sbg_content* content, const sbg_cells* cells, int64_t x, int64_t y, int64_t z, int32_t gone, int64_t out[15]);

/* ---- Stalagmites: 1 to 3 cells of one block, standing or hanging ------------------------------------------------------------------------ */

enum { SBG_STALAGMITE_CELLS = 3 };

typedef struct sbg_stalagmite { /* the state of its anchor, the cell at the floor or the ceiling */
    int32_t size;
    int32_t hanging;
    int32_t facing;
} sbg_stalagmite;

SBG_API void sbg_stalagmite_parse(const char* payload, sbg_stalagmite* out);
SBG_API int32_t sbg_stalagmite_state(const sbg_stalagmite* stalagmite, char* out, int32_t cap);

/* The rules over the world's cells. min_y and max_y (not in it) are the world's. */
typedef struct sbg_stalagmite_world {
    const sbg_cells* cells;
    int32_t min_y;
    int32_t max_y;
} sbg_stalagmite_world;

/* The y of the anchor of the one a cell belongs to; -2147483648 when it belongs to none. */
SBG_API int32_t sbg_stalagmite_anchor(sbg_content* content, const sbg_stalagmite_world* world, int32_t x, int32_t y, int32_t z);
SBG_API int32_t sbg_stalagmite_place(sbg_content* content, const sbg_stalagmite_world* world, int32_t x, int32_t y, int32_t z,
                                     const sbg_stalagmite* stalagmite);
SBG_API int32_t sbg_stalagmite_can_grow(sbg_content* content, const sbg_stalagmite_world* world, int32_t x, int32_t y, int32_t z);
/* One size larger: the y of the new cell and of the anchor, and 1; or 0. */
SBG_API int32_t sbg_stalagmite_grow(sbg_content* content, const sbg_stalagmite_world* world, int32_t x, int32_t y, int32_t z, int32_t out[2]);
/* After the block of a cell broke: clears the rest of its stalagmite and all that stood on or hung from what went. The ys of the cells that
 * were cleared, and of the anchors of the whole ones that fell; both have room for `cap`. Returns the first number, *fallen_count the second. */
SBG_API int32_t sbg_stalagmite_break(sbg_content* content, const sbg_stalagmite_world* world, int32_t x, int32_t y, int32_t z, int32_t was_one,
                                     int32_t* removed, int32_t* fallen, int32_t cap, int32_t* fallen_count);
/* Its boxes about the middle of the anchor's cell, measured on the model. Returns how many; *out stays as long as the content. */
SBG_API int32_t sbg_stalagmite_boxes(sbg_content* content, const sbg_stalagmite* stalagmite, const float** out);

/* ---- Shapes ------------------------------------------------------------------------------------------------------------------------------ */

/* The steps of a stair, slab or wall: the upward faces of its model, in the unturned cell, 5 floats each: min x z, max x z, top. */
SBG_API int32_t sbg_block_steps(sbg_content* content, int32_t block, const float** out);
/* The highest one under a rectangle of the placed cell (clamped to it): 0 where there is none. */
SBG_API float sbg_block_step_height(sbg_content* content, int32_t block, int32_t facing, float min_x, float min_z, float max_x, float max_z);
/* They as solid boxes in the placed cell, one each. Writes at most `cap` boxes, returns how many there are. */
SBG_API int32_t sbg_block_step_boxes(sbg_content* content, int32_t block, int32_t facing, float* out, int32_t cap);

/* The box round the model of an animated block at the end of a state's clip, about the model's origin. */
SBG_API int32_t sbg_block_settled_box(sbg_content* content, int32_t block, const char* state, float out[6]);

/* A shape that depends on the neighbours (the file's "multipart"). Each thing it asks of a neighbour is an ATOM, one bit of the cell's MASK; a part
 * is there when (mask & care) == want. The engine's mesher gets the same atoms and parts. */
typedef struct sbg_atom {
    int32_t side; /* SBG_UP .. */
    int32_t test; /* SBG_TEST_* */
    const int32_t* blocks; /* of SBG_TEST_TAG: which have it, by number */
    int32_t block_count;
    int32_t reserved;
} sbg_atom;

typedef struct sbg_shape {
    int32_t block;
    int32_t atom_count;
    int32_t part_count;
    int32_t has_boxes;
    const sbg_atom* atoms;
    const sbg_part* parts;
    const int32_t* care;
    const int32_t* want;
} sbg_shape;

/* NULL for a block without one. */
SBG_API const sbg_shape* sbg_block_shape(sbg_content* content, int32_t block);
/* The mask, from the block next to the cell for each atom (negative: none), and where these are in a cell that is turned: 3 numbers for each. */
SBG_API int32_t sbg_shape_mask(sbg_content* content, const sbg_shape* shape, const int32_t* neighbours);
SBG_API int32_t sbg_shape_neighbours(sbg_content* content, const sbg_shape* shape, int32_t turns, int32_t* out);
/* The boxes of a mask in a turned cell. Returns how many; *out stays. */
SBG_API int32_t sbg_shape_boxes(sbg_content* content, const sbg_shape* shape, int32_t mask, int32_t turns, const float** out);

/* How high a block with SBG_SHAPED is under a rectangle of the world, above the floor of its cell; every other one has sbg_block.height
 * everywhere. An animated one counts as its whole cell: who can ask for its box does that. */
SBG_API float sbg_cell_height(sbg_content* content, const sbg_cells* cells, int64_t x, int64_t y, int64_t z, double min_x, double min_z, double max_x,
                              double max_z);
/* Of so many layers. */
SBG_API float sbg_snow_height(int32_t layers);

/* ---- Drops ------------------------------------------------------------------------------------------------------------------------------- */

typedef struct sbg_rolled {
    int32_t item; /* a block's number or an item's */
    int32_t count;
} sbg_rolled;

/* What the block's table gives for a tool (0: by hand). Returns how many, SBG_NONE for a block without a table; there may be more than `cap`, which
 * are lost. */
SBG_API int32_t sbg_block_roll(sbg_content* content, int32_t block, int32_t tool, const sbg_random* random, sbg_rolled* out, int32_t cap);
/* The same of a table. `tool` is an object id or NULL. */
SBG_API int32_t sbg_drops_roll(sbg_content* content, const sbg_drops* drops, const char* tool, const sbg_random* random, sbg_rolled* out, int32_t cap);
/* What a broken block leaves: its table, or the game's own rules for the few without. Two halves in a cell are two blocks. `layers`: of snow. */
SBG_API int32_t sbg_block_drops(sbg_content* content, int32_t block, const char* raw, int32_t tool, int32_t layers, const sbg_random* random,
                                sbg_rolled* out, int32_t cap);

#ifdef __cplusplus
}
#endif
