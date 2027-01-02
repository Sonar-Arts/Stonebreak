/* Blocks that hold items (#480): furnaces, campfires, chests, meat racks, and the recipes of what smelts and burns.
 *
 * What such a block holds is in its state (stonebreak/blocks.h) in the world, which saves it and sends it to clients. While its cube is loaded there is
 * also a HOLDER for it here, and that is what changes: a tick, a player's click, a server's correction. sbg_containers has those of one world.
 * A holder stays good for whoever has it when its block is gone, and one can be made without any world.
 *
 * THREADS. Everything here may be called from any thread. Nothing is locked while the host or the world is called. */
#pragma once

#include "stonebreak/items.h"
#include "stonebreak/world.h"

#ifdef __cplusplus
extern "C" {
#endif

/* ---- Dictionaries: items that count as the same in a recipe, by names such as "stonebreak:wooden_planks" --------------------------------- */

typedef void (*sbg_member_fn)(void* user, const char* dictionary, int32_t item);
/* Every member of every dictionary, as the files of blocks and then items say it, in their order. An item comes once in each. */
SBG_API int32_t sbg_dictionaries(sbg_content* content, sbg_member_fn member, void* user);

/* ---- What smelts, and what burns --------------------------------------------------------------------------------------------------------- */

enum { SBG_SMELT_TICKS = 200 }; /* for one item in a furnace */
#define SBG_COOK_SECONDS 8.0f   /* for one on a campfire, which needs no fuel */

typedef struct sbg_smelt {
    const char* id;
    const char* dictionary; /* NULL: one item only */
    const int32_t* inputs;  /* the items that will do; the first stands for all of them in a picture */
    int32_t input_count;
    int32_t output;
    int32_t output_count;
    int32_t reserved;
} sbg_smelt;

typedef struct sbg_smelter sbg_smelter;

/* Empty. Fill it before others use it. */
SBG_API sbg_smelter* sbg_smelter_create(sbg_content* content);
SBG_API void sbg_smelter_destroy(sbg_smelter* smelter); /* the containers that were given it keep what they need */
/* The recipes and fuels of the files. Writes how many recipes and fuels those name. */
SBG_API int32_t sbg_smelter_load(sbg_smelter* smelter, int32_t counts[2]);
/* 1, or 0 when there is one of that id already. */
SBG_API int32_t sbg_smelter_add(sbg_smelter* smelter, const sbg_smelt* recipe);
SBG_API int32_t sbg_smelter_count(const sbg_smelter* smelter);
SBG_API const sbg_smelt* sbg_smelter_recipe(const sbg_smelter* smelter, int32_t index); /* NULL for none; stays as long as the smelter */
SBG_API int32_t sbg_smelter_find(const sbg_smelter* smelter, int32_t item); /* the first recipe for an item, or SBG_NONE */
/* How many ticks one of an item burns. Less than one is refused, with a word in the log. */
SBG_API int32_t sbg_smelter_burns(sbg_smelter* smelter, int32_t item, int32_t ticks);
SBG_API int32_t sbg_smelter_burn_ticks(const sbg_smelter* smelter, int32_t item); /* 0: it is no fuel */

/* ---- Holders ------------------------------------------------------------------------------------------------------------------------------ */

enum {
    SBG_FURNACE = 0,      /* slots: what smelts, fuel, what came of it */
    SBG_CHEST = 1,
    SBG_MEAT_RACK = 2,    /* takes food only */
    SBG_CAMPFIRE = 3,     /* no slots, but four spots */
    SBG_OLD_WORKBENCH = 4, /* the grid workbenches had once, in old worlds; no world has holders of it */
    SBG_HOLDERS = 5
};
enum { SBG_FURNACE_SLOTS = 3, SBG_CHEST_SLOTS = 27, SBG_RACK_SLOTS = 3, SBG_FIRE_SPOTS = 4 };

typedef struct sbg_holder sbg_holder;

/* By itself, empty. Whoever gets a holder from this or from sbg_containers_get gives it back with sbg_holder_drop. */
SBG_API sbg_holder* sbg_holder_create(sbg_content* content, int32_t kind, int32_t x, int32_t y, int32_t z);
SBG_API void sbg_holder_drop(sbg_holder* holder);

/* The block's state as it should be now. */
SBG_API int32_t sbg_holder_state(const sbg_holder* holder, char* out, int32_t cap);
/* Becomes what a state says; what is missing or unreadable in it is empty. */
SBG_API int32_t sbg_holder_read(sbg_holder* holder, const char* state);

/* Its slots, to read at any time and from any thread; only the calls below and the world change them. Returns how many. */
SBG_API int32_t sbg_holder_slots(const sbg_holder* holder, const sbg_slot** out);
SBG_API int32_t sbg_holder_slot_state(const sbg_holder* holder, int32_t slot, char* out, int32_t cap);
SBG_API int32_t sbg_holder_set(sbg_holder* holder, int32_t slot, const sbg_stack* stack);
/* Puts in as much as fits: onto stacks of the same first, then into empty slots. Returns how many are left over. Without `apply` it only says so. */
SBG_API int32_t sbg_holder_fill(sbg_holder* holder, const sbg_stack* from, int32_t apply);
SBG_API int32_t sbg_holder_accepts(sbg_content* content, int32_t kind, int32_t item);
SBG_API int32_t sbg_holder_last(const sbg_holder* holder); /* the last slot that is not empty, or SBG_NONE */

/* A client shows a click at once and sends it with a number. What the server says of the block carries the last number it had seen then: with an older
 * one it does not know of the click yet, so the slots stay as they are and only a furnace's progress is taken. */
#define SBG_NO_ACK INT32_MIN /* the server did not say: as the newest there was */
SBG_API void sbg_holder_sent(sbg_holder* holder, int32_t number);
SBG_API int32_t sbg_holder_echo(sbg_holder* holder, const char* state, int32_t ack);
/* What the slots were before the first correction since this was last asked; SBG_NONE when there was none. Asking forgets it. */
SBG_API int32_t sbg_holder_corrected(sbg_holder* holder, char* out, int32_t cap);

typedef void (*sbg_holder_changed_fn)(void* user);
/* Calls `changed` (NULL: nobody) whenever a furnace's progress or slots changed by a tick or a correction. One for each holder. */
SBG_API void sbg_holder_watch(sbg_holder* holder, sbg_holder_changed_fn changed, void* user);

/* What a furnace shows, to read at any time. */
typedef struct sbg_furnace {
    int32_t burning;    /* ticks the fire still has; over 0: it is lit */
    int32_t burn_total; /* ... and had when its fuel was lit */
    int32_t cooked;     /* of SBG_SMELT_TICKS */
    int32_t cooking;    /* it gets on */
    float progress;     /* the same two as parts of the whole */
    float fuel;
} sbg_furnace;
SBG_API const sbg_furnace* sbg_holder_furnace(const sbg_holder* holder); /* NULL for the others */

typedef struct sbg_fire_spot {
    int32_t item; /* 0: free */
    float seconds;
} sbg_fire_spot;
SBG_API const sbg_fire_spot* sbg_holder_fire(const sbg_holder* holder); /* SBG_FIRE_SPOTS of them; NULL for the others */

/* ---- The holders of a world ---------------------------------------------------------------------------------------------------------------- */

typedef struct sbg_containers sbg_containers;

enum { /* goblins camp at fires, and their camps are kept in the fire's cube: sbg_containers_host.camps */
    SBG_CAMPS_COME = 0,   /* the cube is there, and its fires are known */
    SBG_CAMPS_LEAVE = 1,  /* it will go: freeze them into it */
    SBG_CAMPS_SAVE = 2    /* write them into it as they are */
};

/* Any of them may be NULL. */
typedef struct sbg_containers_host {
    void* user;
    /* What a block holds is another state now, and those who see it have to be told. */
    void (*changed)(void* user, int32_t kind, int32_t x, int32_t y, int32_t z, const char* state);
    /* A stack falls out at a place; `near` is that of whoever broke the block, or NULL. */
    void (*drop)(void* user, double x, double y, double z, const sbg_stack* stack, const double near[3]);
    void (*camps)(void* user, int32_t what, int64_t cx, int64_t cy, int64_t cz);
    /* The fire is out: broken, or something else is there. With `old`: an old world had a camp in the fire's own state, and this is it. NULL: such a camp
     * stays in the state. */
    void (*camp)(void* user, int32_t x, int32_t y, int32_t z, const char* old);
} sbg_containers_host;

/* `world` may be NULL: then nothing is written anywhere. `smelter` may be NULL: then nothing smelts. `host` is copied. */
SBG_API sbg_containers* sbg_containers_create(sbg_content* content, sbg_world* world, const sbg_smelter* smelter, const sbg_containers_host* host);
/* From now on they come and go with the world's cubes. The world has one of these, which must not go before sbg_world_close. */
SBG_API int32_t sbg_containers_attach(sbg_containers* containers);
/* Touches neither the world nor the host again. */
SBG_API void sbg_containers_close(sbg_containers* containers);
SBG_API void sbg_containers_destroy(sbg_containers* containers);

/* A tick of the world: furnaces, then fires, bottom up, then along z, then along x. */
SBG_API int32_t sbg_containers_tick(sbg_containers* containers, float seconds);
/* A cube comes, goes or is saved (SBG_CUBE_INSTALLED, LEAVING, STAYS, GONE, SAVING), for a world they are not attached to. */
SBG_API int32_t sbg_containers_cube(sbg_containers* containers, int32_t what, int64_t cx, int64_t cy, int64_t cz);
/* Every camp goes into its cube, and every fire into the world, as before their cubes leave: before the last save. */
SBG_API int32_t sbg_containers_freeze(sbg_containers* containers);

typedef struct sbg_held_at {
    const sbg_holder* holder; /* not yours: to compare */
    int32_t x, y, z;
    int32_t reserved;
} sbg_held_at;
/* One number for each kind but the old workbench, which changes whenever a holder comes or goes. To read at any time. */
SBG_API const int64_t* sbg_containers_versions(const sbg_containers* containers);
/* All of a kind, in the order of a tick. Returns how many there are. */
SBG_API int32_t sbg_containers_list(const sbg_containers* containers, int32_t kind, sbg_held_at* out, int32_t cap);
/* The one at a place, or NULL. With `make` there is one afterwards (not for fires). */
SBG_API sbg_holder* sbg_containers_get(sbg_containers* containers, int32_t kind, int32_t x, int32_t y, int32_t z, int32_t make);

/* The block was placed, or is gone: what it held falls out. */
SBG_API int32_t sbg_containers_placed(sbg_containers* containers, int32_t kind, int32_t x, int32_t y, int32_t z);
SBG_API int32_t sbg_containers_broken(sbg_containers* containers, int32_t kind, int32_t x, int32_t y, int32_t z, const double near[3]);
/* Somebody changed what a furnace, a chest or a rack holds: writes it into the world, and the host hears of it if it is another state. */
SBG_API int32_t sbg_containers_persist(sbg_containers* containers, int32_t kind, int32_t x, int32_t y, int32_t z);
/* sbg_holder_echo, for the block at a place. */
SBG_API int32_t sbg_containers_echo(sbg_containers* containers, int32_t kind, int32_t x, int32_t y, int32_t z, const char* state, int32_t ack);
/* Puts one of an item on a fire: 1, or 0 when there is no fire, it is full, or the item does not cook. */
SBG_API int32_t sbg_containers_cook(sbg_containers* containers, int32_t x, int32_t y, int32_t z, int32_t item);

/* A player looks into a chest or no longer does; its lid is up while anybody does. */
SBG_API int32_t sbg_chest_view(sbg_containers* containers, int32_t x, int32_t y, int32_t z, int32_t player, int32_t open);
SBG_API int32_t sbg_chest_leave(sbg_containers* containers, int32_t player); /* every one of them */
SBG_API int32_t sbg_chest_viewers(const sbg_containers* containers, int32_t x, int32_t y, int32_t z);

#ifdef __cplusplus
}
#endif
