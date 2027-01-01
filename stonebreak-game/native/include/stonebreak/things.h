/* What lies, flies and goes off in a world (#481): drops, arrows, bolts, areas of a spell, caltrops, bobbers, orbs of light. All of them are entities
 * (stonebreak/living.h) whose tick is here: how they move, what they meet and whom they pass by, how long they last. Ordinary damage is done here.
 *
 * WHAT A SPELL DOES to whom it reaches is its script's (sbg_thing_host: meets, pierced, landed, pulsed, ended). A script gets numbers and plain values
 * and answers with a number; all that one strike of an area reaches comes in one call. What is seen and heard is the host's too (showed).
 *
 * A THING IS MADE by its own function, from the description every entity has and what its kind needs besides. Its values of its own can be read where
 * they are (sbg_drop_values and so on), like sbg_entity_values. NULL for an entity of another kind. */
#pragma once

#include "stonebreak/living.h"

#ifdef __cplusplus
extern "C" {
#endif

/* ---- Who made them ------------------------------------------------------------------------------------------------------------------------ */

typedef struct sbg_around {
    sbg_entities* all;            /* the list of its world */
    sbg_entity* const* some;      /* or, where there is no such list, those a caller names; they are read at once */
    int32_t count;                /* ... SBG_NONE: nobody can be asked */
    int32_t here;                 /* it is simulated in the world on this machine's screen: what it does counts as its player's, and is shown at once */
    int32_t local;                /* in a world without a roster: whether the player on this machine can be hit, and where he stands */
    int32_t reserved;
    double feet[3];
} sbg_around;

typedef struct sbg_in_area {
    int64_t who;
    double distance;              /* from the middle to the nearest part of its model */
} sbg_in_area;

enum { /* sbg_thing_host.showed */
    SBG_SHOWED_FLIGHT = 0,        /* it flew on */
    SBG_SHOWED_BURST = 1,         /* it struck something, or its time was up */
    SBG_SHOWED_GLOW = 2           /* an orb moved, in a world that is simulated where it is drawn */
};
enum { SBG_STRIKE_ARRIVAL = 0, SBG_STRIKE_PULSE = 1 }; /* sbg_thing_host.pulsed */
enum { SBG_SEES_NOTHING = 0, SBG_SEES = 1, SBG_SEES_AND_HOLDS = 2 }; /* sbg_thing_host.sees */

/* Each returns SBG_ERROR when it failed: then the call that led to it ends there and fails as well. Any may call back in. A function that a kind has
 * no use for may be NULL. */
typedef struct sbg_thing_host {
    void* user;
    int32_t (*around)(void* user, int64_t who, sbg_around* out); /* `out` comes empty: nobody */
    /* A cell of a world that is not in C++: the block's number, SBG_NONE for nothing, not even air. */
    int32_t (*block)(void* user, int64_t who, int64_t x, int64_t y, int64_t z);
    int32_t (*showed)(void* user, int64_t who, int32_t what, float seconds);

    /* A drop: how many of it a player near by takes now. */
    int32_t (*take)(void* user, int64_t who, int32_t count);

    /* A creature's shot: whether that one is none of its targets. */
    int32_t (*spares)(void* user, int64_t who, int64_t creature);
    /* ... and it hit the player on this machine, in a world whose players are in no roster (stonebreak/minds.h: others are hit through that). */
    int32_t (*hit_local)(void* user, int64_t who, float amount);
    /* A shot of player `owner` (-1: nobody) cost `victim` so much health: credit. `here` as in sbg_around. */
    int32_t (*dealt)(void* user, int64_t victim, int32_t owner, const sbg_blow* blow, float cost, int32_t killed, int32_t here);

    /* Whoever steers it: the eye, and the way it looks; SBG_SEES*. Orbs, and areas that are held. */
    int32_t (*sees)(void* user, int64_t who, double eye[3], float look[3]);

    /* A spell's bolt: a creature is in its way. 1: it can strike that one, 0: it flies on through. */
    int32_t (*meets)(void* user, int64_t who, int64_t creature);
    /* ... it goes through that one, after `flown` blocks. */
    int32_t (*pierced)(void* user, int64_t who, int64_t creature, float flown);
    /* ... it is over where it is now: in `creature` (SBG_NONE: in nobody), and with everybody in its radius if it has one. `count` is SBG_NONE when
     * nobody can be asked. */
    int32_t (*landed)(void* user, int64_t who, int64_t creature, float flown, const sbg_in_area* in, int32_t count);
    /* A spell's area strikes (SBG_STRIKE_*) everybody in it; and it is over. */
    int32_t (*pulsed)(void* user, int64_t who, int32_t strike, const sbg_in_area* in, int32_t count);
    int32_t (*ended)(void* user, int64_t who);
} sbg_thing_host;

/* ---- Drops ------------------------------------------------------------------------------------------------------------------------------- */

typedef struct sbg_drop_state {
    int32_t item;             /* a block's number or an item's */
    int32_t count;
    float left;               /* seconds until it is gone */
    float wait;               /* seconds until somebody can pick it up */
    float phase;              /* the angle its hovering begins at, radians */
} sbg_drop_state;

/* One block, for SBG_BLOCK_DROP, or for SBG_ITEM_DROP a stack; of desc->type. `stack->state` is copied. It jumps up a little. */
SBG_API sbg_entity* sbg_drop_create(const sbg_entity_desc* desc, const sbg_thing_host* host, sbg_content* content, const sbg_stack* stack);
SBG_API sbg_drop_state* sbg_drop_values(sbg_entity* drop);

typedef struct sbg_falling { /* a drop to be made */
    int32_t item;
    int32_t count;
    int32_t block;            /* 1: one of a block, 0: a stack of an item */
    float vx, vy, vz;
    double x, y, z;
} sbg_falling;

/* Where something that comes out of a cell begins, and how fast. With `near` (who broke it): in the open cell of this one and its neighbours that is
 * nearest to there, and toward it; else, or when all are closed, anywhere about `at`, upward. `physics` is a cp_world*. */
SBG_API int32_t sbg_drop_thrown(void* physics, const double at[3], const double near[3], const sbg_random* random, sbg_falling* out);
/* All that a broken block leaves, in the order it is thrown: sbg_block_drops, each of both halves of a cell. Returns how many; what is over `cap` is
 * lost. */
SBG_API int32_t sbg_drops_broken(sbg_content* content, void* physics, const double at[3], int32_t block, const char* raw, int32_t tool, int32_t layers,
                                 const double near[3], const sbg_random* random, sbg_falling* out, int32_t cap);
/* The cell a drop can be in nearest to `near` (NULL: the first): of this one and its neighbours, or, for one inside of a block, of its neighbours,
 * above only if nothing else is open. Its middle; 0 when there is none. */
SBG_API int32_t sbg_drop_cell(void* physics, const int64_t cell[3], int32_t inside, const double near[3], double out[3]);

/* ---- What flies ---------------------------------------------------------------------------------------------------------------------------- */

typedef struct sbg_flight_state {
    float dir_x, dir_y, dir_z;    /* a bolt's way, of length 1 */
    float head_x, head_y, head_z; /* the way it is seen to fly */
    int32_t has_heading;
    int32_t spent;                /* it struck something, and is only there to be seen */
    float since;                  /* ... for so long */
    float flown;                  /* blocks; spells' bolts only */
} sbg_flight_state;
SBG_API sbg_flight_state* sbg_flight_values(sbg_entity* shot);
/* It is where it is now: the way it came gives its heading. 1 when it moved. For copies that are moved from elsewhere; once for each picture. */
SBG_API int32_t sbg_flight_seen(sbg_entity* shot);

#define SBG_ARROW_FASTEST 45.0f /* a full draw, blocks a second */
SBG_API sbg_entity* sbg_arrow_create(const sbg_entity_desc* desc, const sbg_thing_host* host, const float velocity[3]);
/* A creature's: it flies through that one and whoever it spares, and does `dice` to others. */
SBG_API int32_t sbg_arrow_fired_by(sbg_entity* arrow, sbg_entity* shooter, const sbg_dice* dice);

typedef struct sbg_bolt_desc {
    float direction[3];
    float speed;              /* blocks a second */
    float seconds;            /* it flies so long */
    sbg_dice dice;
    int32_t through_leaves;
    /* One that is after players, and hurts nobody else */
    int32_t at_players;
    int32_t victim;           /* the player it bends to; -1: the nearest */
    float bends_seconds;      /* for so long */
    float bends_degrees;      /* a second */
    float reach;              /* it hits within so much of a body */
    float burn_seconds;
    float burn_per_second;
} sbg_bolt_desc;
/* A ball of fire. */
SBG_API sbg_entity* sbg_bolt_create(const sbg_entity_desc* desc, const sbg_thing_host* host, sbg_content* content, const sbg_bolt_desc* bolt);
/* It bursts where it is; nothing when it did already. */
SBG_API int32_t sbg_bolt_burst(sbg_entity* bolt);
/* Turns `way` to `goal`, both of length 1, by at most so much. */
SBG_API void sbg_turn_toward(float way[3], const float goal[3], float radians);

typedef struct sbg_rune_bolt_desc {
    float direction[3];
    float speed;
    float range;              /* blocks */
    float radius;             /* of what it does where it lands; 0: only to whom it strikes */
    int32_t pierces;          /* it goes through so many */
} sbg_rune_bolt_desc;
SBG_API sbg_entity* sbg_rune_bolt_create(const sbg_entity_desc* desc, const sbg_thing_host* host, sbg_content* content, const sbg_rune_bolt_desc* bolt);

/* Does a shot's or a spell's damage: what it cost goes to `dealt`, and is returned in `cost`. `weapon`: SBG_BLOW_*. */
SBG_API int32_t sbg_thing_deal(const sbg_thing_host* host, int32_t owner, sbg_entity* victim, const sbg_hit* hit, int32_t saved, int32_t source, int32_t weapon,
                               int32_t here, float* cost);

/* ---- Areas ---------------------------------------------------------------------------------------------------------------------------------- */

typedef struct sbg_zone_desc {
    float radius;
    float lingers;            /* seconds after it struck, or was let go */
    float interval;           /* seconds between its pulses */
    int32_t arrives;          /* it strikes at once */
    int32_t pulses;           /* ... and again and again while it is there */
    int32_t held;             /* it goes where somebody looks, as long as that one holds it */
    float held_least;         /* at least for so many seconds */
    float crawl;              /* blocks a second along the ground, */
    float sink;               /* and down to it */
} sbg_zone_desc;
SBG_API sbg_entity* sbg_zone_create(const sbg_entity_desc* desc, const sbg_thing_host* host, sbg_content* content, const sbg_zone_desc* zone);

/* Lies there until the first creature steps on it, which is caught flat-footed. */
SBG_API sbg_entity* sbg_caltrops_create(const sbg_entity_desc* desc, const sbg_thing_host* host, float seconds, float reach, float effect_seconds);

/* Whether a place is in something solid. */
typedef int32_t (*sbg_solid_fn)(void* user, double x, double y, double z);
#define SBG_CRAWL_HOVER 0.05 /* an area lies so far above its ground */
#define SBG_CRAWL_DROP 3     /* and goes down so many blocks at once */
/* Moves an area for `seconds` to where `eye` looks: down until there is ground, then along it, up a block and down SBG_CRAWL_DROP. */
SBG_API int32_t sbg_crawl(double at[3], double seconds, const double eye[3], const float look[3], float crawl, float sink, sbg_solid_fn solid, void* user);

/* ---- The orb of light -------------------------------------------------------------------------------------------------------------------------- */

typedef struct sbg_orb_state {
    float left;               /* seconds of light */
    int32_t relit;            /* how often it was */
    int32_t out;              /* it was put out */
    float since;              /* ... so long ago */
} sbg_orb_state;
#define SBG_ORB_SIZE 0.4f

SBG_API sbg_entity* sbg_orb_create(const sbg_entity_desc* desc, const sbg_thing_host* host, sbg_content* content, float seconds);
SBG_API sbg_orb_state* sbg_orb_values(sbg_entity* orb);
/* It has `seconds` again; and it bursts. 0 when it is out or gone. */
SBG_API int32_t sbg_orb_relight(sbg_entity* orb, float seconds);
SBG_API int32_t sbg_orb_put_out(sbg_entity* orb);
/* Puts out the first orb between two places, never one of player `shooter` (-1: a creature). 1 when there was one. `all`, or `count` of `some`. */
SBG_API int32_t sbg_orbs_shot(sbg_entities* all, sbg_entity* const* some, int32_t count, const double from[3], const double to[3], float margin, int32_t shooter);

/* How it floats beside somebody's view: to a place ahead, to the right and up, on a spring. The orb has one; so does the picture of one's own. */
typedef struct sbg_follow sbg_follow;
#define SBG_FOLLOW_AHEAD 1.5
#define SBG_FOLLOW_RIGHT 0.7
#define SBG_FOLLOW_UP 0.42
SBG_API sbg_follow* sbg_follow_create(const double at[3]);
SBG_API void sbg_follow_destroy(sbg_follow* follow);
/* `solid` NULL: nothing is in its way. */
SBG_API int32_t sbg_follow_step(sbg_follow* follow, float seconds, const double eye[3], const float look[3], sbg_solid_fn solid, void* user);
SBG_API int32_t sbg_follow_spot(sbg_follow* follow, const double eye[3], const float look[3], sbg_solid_fn solid, void* user, double out[3]);
SBG_API void sbg_follow_at(const sbg_follow* follow, double out[3]);

/* ---- Fishing ------------------------------------------------------------------------------------------------------------------------------------ */

typedef struct sbg_bobber_state {
    int32_t settled;          /* it came down */
    int32_t floats;           /* ... in water */
    int32_t bites;            /* a fish has it */
    float bite_after;         /* seconds in the water until one does */
    float waited;
    float bitten;             /* ... and since then */
} sbg_bobber_state;
SBG_API sbg_entity* sbg_bobber_create(const sbg_entity_desc* desc, const sbg_thing_host* host, sbg_content* content, const float direction[3]);
SBG_API sbg_bobber_state* sbg_bobber_values(sbg_entity* bobber);
/* How far from its place it is drawn. */
SBG_API float sbg_bobber_offset(const sbg_entity* bobber);
/* What is on the hook, and how fast it flies to the angler. SBG_NONE when no fish bites. `random` NULL: the bobber's own. */
SBG_API int32_t sbg_bobber_catch(sbg_entity* bobber, sbg_content* content, const double angler[3], const sbg_random* random, float velocity[3]);

/* ---- Figures that are moved from elsewhere ---------------------------------------------------------------------------------------------------- */

/* Goes as its owner went from one place to another, turned by `degrees`, and looks where `yaw` and that turn point. */
SBG_API int32_t sbg_decoy_follow(sbg_entity* decoy, const double from[3], const double to[3], float degrees, float yaw);

typedef struct sbg_pace {     /* how a figure moved since it was last asked */
    double x, y, z;           /* where it was; the caller sets that first */
    float vx, vy, vz;
    float speed;              /* along the ground */
} sbg_pace;
SBG_API void sbg_pace_of(const sbg_entity* entity, float seconds, sbg_pace* pace);

#ifdef __cplusplus
}
#endif
