/* What creatures do with their heads (#481): what they see and hear of players, what they choose to do, and the ways they find on foot and in the air.
 *
 * A MIND belongs to one creature. It is put together once: how it turns and hops (sbg_mind_steer), how it walks (sbg_mind_walk), how it flies if it does
 * (sbg_mind_wings), and the list of its behaviours (sbg_mind_behave). A behaviour is a script's: here it is a number, its place in that list, and the
 * three facts that decide between them. Once a tick (sbg_mind_tick) the mind asks the script which of them can begin or go on, starts, stops and ticks
 * them, and then walks the way they asked for. Everything a behaviour may do is a function below; what it may know is in sbg_mind_state.
 *
 * SENSES are how a creature notices players that hide from it: a meter from 0 to 100 and four states. They are apart from the mind, because most
 * creatures have none: for those every player is in plain sight. sbg_entity_notice gives them to a creature, sbg_entity_mind the mind, and then
 * sbg_entity_think is its tick: first the senses, then the mind. An entity whose host has no `think` of its own does that by itself.
 *
 * PLAYERS are a list of rows that the server keeps (sbg_roster). It says what creatures can know of each of them, and leads what they do to them back to
 * the server. Whoever asks gets them as they are at that moment, also in the middle of a tick: one who was killed by the creature before is dead.
 *
 * NOISES are heard once by everybody who listens, each at its own next look around.
 *
 * ROUTES are searched between ticks (sbg_entities_tick does it after everybody lived), so there is one tick between a wish and a way.
 *
 * DIRECTIONS are along the ground, as (x, z). DISTANCES are in blocks, angles in degrees. A mind, its senses and everything else of a world are for the
 * thread that ticks it; sbg_mind_route and sbg_paths_load may be asked from any. */
#pragma once

#include "stonebreak/figures.h"
#include "stonebreak/living.h"

#ifdef __cplusplus
extern "C" {
#endif

#define SBG_NOBODY (-1)                 /* no player in particular: whoever is nearest */
#define SBG_FAR 3.4028235e38f           /* FLT_MAX: the distance to nobody */

/* ---- Noises ------------------------------------------------------------------------------------------------------------------------------ */

/* How loud something is, 0 .. 10. What a player does all the time is asked anew at each look around: */
#define SBG_LOUD_STEALTH 1.0f
#define SBG_LOUD_WALK 2.0f
#define SBG_LOUD_DODGE 3.0f
#define SBG_LOUD_SPRINT 4.0f
/* and these are made once: */
#define SBG_LOUD_DROP 2.0f
#define SBG_LOUD_PLACE 4.0f
#define SBG_LOUD_MELEE 5.0f
#define SBG_LOUD_SHOT 6.0f
#define SBG_LOUD_BREAK 8.0f
#define SBG_LOUD_DEATH 10.0f
#define SBG_LOUD_STEALTH_KILL 2.0f      /* who never knew that it was hunted only slumps down */
#define SBG_LOUD_BLOCKS 2.5f            /* blocks that a loudness of 1 carries to ears that hear a sprint ten blocks off */
#define SBG_LOUD_EARS 10.0f
#define SBG_LOUD_STILL 0.5f             /* slower than this a player stands still, which makes no noise */

/* How far it carries to ears with this range, and how much of it is heard at a distance: 1 at its source, 0 from there on. */
SBG_API float sbg_loud_reach(float loudness, float ears);
SBG_API float sbg_loud_strength(float loudness, float distance, float ears);
/* Of how a player moves. */
SBG_API float sbg_loud_movement(int32_t stealthed, float stealth_loudness, int32_t sprinting, float speed, int32_t dodging);
/* Of somebody who died; `unaware`: he never knew that he was hunted. */
SBG_API float sbg_loud_death(int32_t unaware);
/* What points of the Stealth skill make of a player's loudness and of how fast he is noticed: 1 without any. */
SBG_API float sbg_stealth_factor(float points);

#define SBG_NOISE_NANOS 1000000000 /* so long one can still be heard: longer than anybody takes to look around again */
typedef struct sbg_noises sbg_noises;
typedef struct sbg_noise {
    int64_t number;    /* in the order they were made, from 1 */
    int64_t time;
    int64_t source;    /* the `who` of the entity that made it and does not hear it, 0 for anybody else */
    double x, y, z;
    float loudness;
    int32_t reserved;
} sbg_noise;
/* Those of a world; NULL for a place without one. They are the place's. */
SBG_API sbg_noises* sbg_place_noises(sbg_place* place);
/* Others, by the `nanos` of `clock`; nothing else of it is used. */
SBG_API sbg_noises* sbg_noises_create(const sbg_place_host* clock);
SBG_API void sbg_noises_destroy(sbg_noises* noises);
/* Silent ones (0, or no number) are none. */
SBG_API int32_t sbg_noise_make(sbg_noises* noises, double x, double y, double z, float loudness, int64_t source);
SBG_API int64_t sbg_noises_latest(const sbg_noises* noises);
/* Those after a number that can still be heard, the oldest first. Returns how many there are. */
SBG_API int32_t sbg_noises_since(sbg_noises* noises, int64_t number, sbg_noise* out, int32_t cap);

/* ---- Players, as creatures know them ------------------------------------------------------------------------------------------------------ */

typedef struct sbg_roster sbg_roster;

enum {
    SBG_SEEN_TARGET = 1,     /* creatures take him for somebody to flee from, follow and hit. Without it he only watches, and can just be noticed */
    SBG_SEEN_STEALTHED = 2,
    SBG_SEEN_SPRINTING = 4
};
typedef struct sbg_seen {
    double x, y, z;          /* his feet */
    float yaw, pitch;        /* of his camera: 0 is +X, 90 is +Z; up is positive */
    float loudness;          /* of how he moves, his skill included */
    float stealth;           /* points of his Stealth skill */
    int32_t id;
    int32_t flags;           /* SBG_SEEN_* */
} sbg_seen;

#define SBG_SEEN_CHEST 1.1f  /* over his feet: what is aimed at, and looked at */
#define SBG_HURT_REACH 6.0f  /* no blow reaches farther, whatever a behaviour asks for */

/* What is done to a player is the server's to do. Each may be NULL: then it does nothing and answers 0. `captor` and `owner` as in living.h. */
typedef struct sbg_roster_host {
    void* user;
    const int64_t* changes;  /* moves on whenever a row would be another one now; NULL: they stay until the next sbg_roster_set */
    int32_t (*fill)(void* user, sbg_roster* roster); /* ... and then this calls sbg_roster_set */

    int32_t (*hurt)(void* user, int32_t id, const double from[3], float amount, float knockback); /* 1 when he was there to take it */
    int32_t (*hit)(void* user, int32_t id, const sbg_blow* blow, int32_t owner); /* by a projectile that is in him: 1 when it is spent */
    int32_t (*ignite)(void* user, int32_t id, float seconds, float per_second);
    int32_t (*in_water)(void* user, int32_t id);
    int32_t (*can_seize)(void* user, int32_t id);                     /* whether he could be carried off now */
    int32_t (*seize)(void* user, int32_t id, int64_t captor);
    int32_t (*holds)(void* user, int32_t id, int64_t captor);
    int32_t (*release)(void* user, int32_t id, int64_t captor);
    int32_t (*saves)(void* user, int32_t id, int32_t dc);             /* his saving throw with dexterity */

    /* For one who has no rows and is asked instead: tests. All of them or none. */
    int32_t (*nearest)(void* user, const double from[3], sbg_seen* out);                          /* 1, or 0: nobody */
    int32_t (*within)(void* user, const double from[3], float radius, sbg_seen* out, int32_t cap); /* how many */
    int32_t (*find)(void* user, int32_t id, const double from[3], double out[3]);
    int32_t (*sees)(void* user, int32_t id, const double from[3], const double eye[3], int32_t through_leaves);
    int32_t (*hit_at)(void* user, const double at[3], float margin, const sbg_blow* blow, int32_t owner);
    int32_t (*ignite_at)(void* user, const double at[3], float margin, float seconds, float per_second);
} sbg_roster_host;

SBG_API sbg_roster* sbg_roster_create(const sbg_roster_host* host);
SBG_API void sbg_roster_destroy(sbg_roster* roster); /* whoever watches it goes on to do so */
/* All who stand in the world alive, in an order that stays the same: of two as near the first counts. */
SBG_API int32_t sbg_roster_set(sbg_roster* roster, const sbg_seen* all, int32_t count);
/* The players of a world; NULL: nobody. */
SBG_API int32_t sbg_place_roster(sbg_place* place, sbg_roster* roster);
/* Those of a place as somebody else may use them, until sbg_roster_destroy; NULL when it has none. */
SBG_API sbg_roster* sbg_roster_of(sbg_place* place);

/* The nearest target: 1, or 0 when there is none. */
SBG_API int32_t sbg_roster_nearest(sbg_roster* roster, const double from[3], sbg_seen* out);
/* All within a distance, targets or not. */
SBG_API int32_t sbg_roster_within(sbg_roster* roster, const double from[3], float radius, sbg_seen* out, int32_t cap);
/* One of them; SBG_NOBODY: the nearest to `from`. */
SBG_API int32_t sbg_roster_find(sbg_roster* roster, int32_t id, const double from[3], sbg_seen* out);
/* 1 when nothing solid is between an eye and his chest. */
SBG_API int32_t sbg_roster_sees(sbg_roster* roster, sbg_place* place, int32_t id, const double from[3], const double eye[3], int32_t through_leaves);
/* The way he looks, of length 1. */
SBG_API void sbg_seen_look(const sbg_seen* seen, float out[3]);

/* A blow from a place at him: 1 when he was there to take it. */
SBG_API int32_t sbg_roster_hurt(sbg_roster* roster, int32_t id, const double from[3], float amount, float knockback);
/* A projectile is at a point: whoever it is in, grown by `margin`, takes the blow. Nobody's own shot hits himself; `owner` is SBG_NOBODY for a
 * creature's. Of the blow only amount, crit and saved count. 1 when it is spent. */
SBG_API int32_t sbg_roster_hit_at(sbg_roster* roster, const double at[3], float margin, const sbg_blow* blow, int32_t owner);
SBG_API int32_t sbg_roster_ignite_at(sbg_roster* roster, const double at[3], float margin, float seconds, float per_second);
/* As the host has it. */
SBG_API int32_t sbg_roster_in_water(sbg_roster* roster, int32_t id);
SBG_API int32_t sbg_roster_can_seize(sbg_roster* roster, int32_t id);
SBG_API int32_t sbg_roster_seize(sbg_roster* roster, int32_t id, int64_t captor);
SBG_API int32_t sbg_roster_holds(sbg_roster* roster, int32_t id, int64_t captor);
SBG_API int32_t sbg_roster_release(sbg_roster* roster, int32_t id, int64_t captor);
SBG_API int32_t sbg_roster_saves(sbg_roster* roster, int32_t id, int32_t dc);

/* ---- What is around ------------------------------------------------------------------------------------------------------------------------ */

/* 1 when nothing one cannot see through is between two points. Plants are not in the way, and leaves are not when one looks through them. */
SBG_API int32_t sbg_around_clear(sbg_place* place, const double eye[3], const double point[3], int32_t through_leaves);
/* The sky's light there, 0 .. 1: daylight, and at most 0.1 of it under cover. */
SBG_API float sbg_around_light(sbg_place* place, double x, double y, double z);
/* The top of the ground near a height (5 up, 10 down), of the water near it (1 up, 3 down), of the highest block near it (32 both ways): or
 * minus infinity. */
SBG_API double sbg_around_ground(sbg_place* place, double x, double z, double y);
SBG_API double sbg_around_water(sbg_place* place, double x, double y, double z);
SBG_API double sbg_around_peak(sbg_place* place, double x, double z, double y);
/* ... of all columns so far around a point; the point's own height when there is none. */
SBG_API double sbg_around_cover(sbg_place* place, double x, double y, double z, int32_t around);
/* 1 when nothing solid is in the cube so far around a point. */
SBG_API int32_t sbg_around_free(sbg_place* place, double x, double y, double z, float around);

/* ---- Routes ------------------------------------------------------------------------------------------------------------------------------- */

typedef struct sbg_walk { /* how somebody walks */
    float height;
    int32_t around;          /* columns to each side that have to be free as well */
    float step;              /* up, without a jump */
    float climb;             /* up at most, with one */
    float climb_out;         /* out of water */
    float fall;              /* down at most, on purpose */
    int32_t swims;
    float wade_cost;         /* times as far as on dry land: standing in water, */
    float swim_cost;         /* and over more of it */
    float step_cost;         /* blocks more: */
    float jump_cost;
    float fall_cost;         /* for each block down */
} sbg_walk;
/* Of a creature, by its body and its jump. `at_home`: it goes through water as gladly as over land. */
SBG_API int32_t sbg_entity_walk(const sbg_entity* entity, int32_t at_home, sbg_walk* out);

typedef struct sbg_paths sbg_paths;
#define SBG_PATHS_MOST 64          /* so many questions wait; more are refused, and asked again later */
#define SBG_PATHS_BUDGET 24000     /* cells that are looked at in one tick, but for a search that has begun */

/* Those of a world: begun when somebody asks first (`start`), NULL while nobody did, and after sbg_place_paths_end. Each answer is to be destroyed. */
SBG_API sbg_paths* sbg_place_paths(sbg_place* place, int32_t start);
SBG_API void sbg_place_paths_end(sbg_place* place);
/* Others, over a cp_world which has to stay as long as they do; routes stay within min_y .. max_y. */
SBG_API sbg_paths* sbg_paths_create(void* physics, int64_t min_y, int64_t max_y);
SBG_API void sbg_paths_destroy(sbg_paths* paths); /* lets go of it */
SBG_API void sbg_paths_end(sbg_paths* paths);     /* whoever waits waits for nothing; then the cp_world may go */
SBG_API int32_t sbg_paths_ended(const sbg_paths* paths);
/* Searches what was asked for. */
SBG_API int32_t sbg_paths_step(sbg_paths* paths);

typedef struct sbg_paths_load {
    int64_t asked, refused, done, failed, partial;
    int64_t nanos;
    int32_t waiting;
    int32_t reserved;
} sbg_paths_load;
SBG_API void sbg_paths_load_get(const sbg_paths* paths, sbg_paths_load* out);

enum { SBG_CELL_UNKNOWN = 1, SBG_CELL_SOLID = 2, SBG_CELL_LIQUID = 4 }; /* 0: open */
/* What a cell is to those who walk, and how high in it one stands or swims (`top` may be NULL). */
SBG_API int32_t sbg_paths_cell(sbg_paths* paths, int64_t x, int64_t y, int64_t z, float* top);

typedef struct sbg_way {
    double feet[3];
    double goal[3];
    float within;            /* it is there when it is so near */
    int32_t down, up;        /* both ends are put on ground so far below or above them */
    int32_t most;            /* cells it looks at */
    float most_cost;
    float haste;             /* 1: the best way; more: a way, sooner */
    int32_t tall;            /* 1: the goal may be far above or below */
    sbg_walk walk;
} sbg_way;
enum { /* how a search ended */
    SBG_WAY_NONE = -1,       /* there was none yet */
    SBG_WAY_FOUND = 0,
    SBG_WAY_TOO_FAR = 1,     /* as near as it got before it had looked at too much */
    SBG_WAY_NO_FURTHER = 2,  /* as near as one can get: there is no way there */
    SBG_WAY_BLOCKED = 3      /* not one step */
};
typedef struct sbg_way_found {
    int32_t how;
    int32_t points;
    int32_t looked_at;
    float cost;
} sbg_way_found;
/* A question's number, 0 when it is refused. */
SBG_API int64_t sbg_way_ask(sbg_paths* paths, const sbg_way* way);
/* 1 when it is answered, 0 while it waits. `xyz` gets so many points of it (x, y, z each) as there is room for. */
SBG_API int32_t sbg_way_answer(sbg_paths* paths, int64_t question, sbg_way_found* out, double* xyz, int32_t cap);
SBG_API int32_t sbg_way_forget(sbg_paths* paths, int64_t question);

typedef struct sbg_reached {
    int64_t x, y, z;         /* the cell its feet are in */
    int32_t from;            /* which of these it was reached from, -1: the first */
    float cost;
    double y_feet;
} sbg_reached;
/* Every cell somebody gets to from there by the same steps, the cheapest first: at most `most`, within `radius` columns. At once. How many there are. */
SBG_API int32_t sbg_paths_reach(sbg_paths* paths, const double feet[3], int32_t down, int32_t up, int32_t radius, int32_t most, float most_cost,
                                const sbg_walk* walk, sbg_reached* out, int32_t cap);

/* ---- Senses -------------------------------------------------------------------------------------------------------------------------------- */

typedef struct sbg_sharpness { /* how one kind of creature notices players */
    float sight;             /* as far as it sees in daylight */
    float cone;              /* the whole width of what it sees well */
    float aside;             /* how well beside that, to SBG_SIDE_LIMIT; nothing behind */
    float night;             /* the least light it sees by: 1, darkness is nothing to it */
    float night_sight;       /* times as far in the dark */
    float ears;              /* as far as it hears a sprint */
    float suspicious_at;     /* of the meter */
    float alarmed_at;
    float sight_gain;        /* a second, of somebody right in front of it */
    float ear_gain;
    float noise_gain;        /* for a noise right beside it */
    float calm;              /* a second, when there is nothing */
    float shout;             /* others of its kind so near hear that it found somebody; 0: it is alone */
    float memory;            /* seconds it searches */
    float eager[4];          /* times as fast, by SBG_UNAWARE .. SBG_SEARCHING */
} sbg_sharpness;
#define SBG_SIDE_LIMIT 110.0f
#define SBG_METER_MOST 100.0f
SBG_API void sbg_sharpness_plain(sbg_sharpness* out);
/* Reads mobs/perception-profiles.json: one for each type it names, `named` says which (SBG_ENTITY_TYPES of both). Fails on anything it does not know. */
SBG_API int32_t sbg_sharpness_read(const void* json, int64_t size, sbg_sharpness* out, int32_t* named);

enum { SBG_UNAWARE = 0, SBG_SUSPICIOUS = 1, SBG_ALERTED = 2, SBG_SEARCHING = 3 }; /* on the wire */

#define SBG_LOOKS_A_SECOND 5.0f
#define SBG_LOST_SECONDS 1.0f        /* alerted, and nothing of him for so long: it searches */
#define SBG_STEALTH_SIGHT 0.6f       /* so well one who hides is seen */
#define SBG_SHOUT_SECONDS 8.0f       /* between two shouts */

typedef struct sbg_senses sbg_senses;
typedef struct sbg_senses_host { /* any may be NULL */
    void* user;
    int32_t (*changed)(void* user, int32_t from, int32_t to, int32_t by_shout); /* its state; after it shouted */
    float (*light)(void* user, double x, double y, double z);                   /* instead of sbg_around_light */
    int32_t (*shout)(void* user, const double at[3], int32_t player, float range); /* instead of being heard by its own kind */
} sbg_senses_host;
typedef struct sbg_senses_state {
    int32_t state;           /* SBG_UNAWARE .. */
    int32_t player;          /* whom it is after, SBG_NOBODY: nobody */
    int32_t known;           /* it knows a place to look at: */
    float meter;
    double x, y, z;
    /* the last look around: */
    float rate;              /* of the meter, a second */
    float vision;
    float hearing;
    float light;             /* at that player */
    float range;             /* as far as it saw him by that light */
    float memory;            /* seconds of searching that are left */
    float meter_then;        /* after it; a blow or a shout has moved the meter on since */
    int32_t reserved;
} sbg_senses_state;

/* `roster` and `noises` may be NULL: those of its world. */
SBG_API sbg_senses* sbg_senses_create(sbg_entity* entity, const sbg_sharpness* sharpness, const sbg_senses_host* host, sbg_roster* roster,
                                      sbg_noises* noises);
SBG_API void sbg_senses_destroy(sbg_senses* senses); /* lets go: an entity that has them keeps them */
SBG_API const sbg_senses_state* sbg_senses_values(const sbg_senses* senses);
/* 1 when it does not know that it is hunted: whoever kills it then does so without a noise. */
SBG_API int32_t sbg_senses_unaware(const sbg_senses* senses);
SBG_API int32_t sbg_senses_tick(sbg_senses* senses, float seconds);
/* A player hit it, from there (NULL: nobody knows). Blows do that by themselves (sbg_living_hit). */
SBG_API int32_t sbg_senses_attacked(sbg_senses* senses, const double from[3]);
/* One of its kind saw that player there. */
SBG_API int32_t sbg_senses_told(sbg_senses* senses, const double at[3], int32_t player);
/* A copy on a client: the server's word. Nobody is told. */
SBG_API void sbg_senses_show(sbg_senses* senses, int32_t state);
/* The entity notices players with them; NULL: it has none. */
SBG_API int32_t sbg_entity_notice(sbg_entity* entity, sbg_senses* senses);

/* ---- A mind ------------------------------------------------------------------------------------------------------------------------------- */

typedef struct sbg_mind sbg_mind;

enum { SBG_USES_LEGS = 1, SBG_USES_EYES = 2 }; /* no two behaviours use the same at a time */
typedef struct sbg_behaviour {
    int32_t urgency;         /* 0 is the most urgent. One takes what it uses from those that are less urgent */
    float weight;            /* of those as urgent as each other, how often it is chosen */
    int32_t uses;            /* SBG_USES_* */
    int32_t reserved;
} sbg_behaviour;

/* What a mind asks of a script: `which` is the behaviour's place in the list. Each returns SBG_ERROR when it failed, and the tick ends there. */
typedef struct sbg_mind_host {
    void* user;
    int32_t (*can_begin)(void* user, int32_t which);           /* 1 or 0; only while it does not go on */
    int32_t (*goes_on)(void* user, int32_t which);             /* 1 or 0; before anything begins */
    int32_t (*begin)(void* user, int32_t which);
    int32_t (*tick)(void* user, int32_t which, float seconds);
    int32_t (*end)(void* user, int32_t which);                 /* it is done, or something more urgent came */
    int32_t (*shows)(void* user, int32_t which);               /* the SBG_MOB_* it looks like, after everything else; of the most urgent one only */
    int32_t (*hurt)(void* user, int32_t which, float damage);  /* each of them hears of it, the most urgent first */
    int32_t (*chance)(void* user, float* out);                 /* 0 <= n < 1; NULL: the entity's own */
} sbg_mind_host;

enum { /* where it is with the way it walks */
    SBG_WALK_IDLE = 0, SBG_WALK_SEARCHING = 1, SBG_WALK_FOLLOWING = 2, SBG_WALK_ARRIVED = 3, SBG_WALK_NO_WAY = 4, SBG_WALK_STUCK = 5
};

/* All to be read, and `prefers` to be written. */
typedef struct sbg_mind_state {
    int32_t prefers;         /* the player it is set on, whoever is nearer; SBG_NOBODY: the one its senses are after, else the nearest */
    float seconds;           /* of the tick that is going on */
    int32_t walk;            /* SBG_WALK_* */
    int32_t walk_point;      /* of its route, the one it walks to */
    int32_t walk_goal_set;
    int32_t way;             /* SBG_WAY_*, how the last search ended; it stays when the route has been walked */
    double walk_goal[3];
    int32_t attacker_known;  /* who did the harm that `hurt` tells of stood at */
    int32_t air_follows;     /* it flies along a route, not just that way */
    double attacker[3];
    int32_t air_point;
    int32_t air_goal_set;
    double air_goal[3];
    double cruise;           /* the height it flies at when nothing is in the way */
} sbg_mind_state;

/* `entity` stays as long as its mind is used; NULL: it can only choose (sbg_mind_choose). `roster` may be NULL: the players of its world. */
SBG_API sbg_mind* sbg_mind_create(sbg_entity* entity, sbg_roster* roster);
SBG_API void sbg_mind_destroy(sbg_mind* mind); /* lets go: an entity that has it keeps it */
SBG_API sbg_mind_state* sbg_mind_values(sbg_mind* mind);
SBG_API int32_t sbg_mind_watch(sbg_mind* mind, sbg_roster* roster); /* other players than before */

/* Putting it together. First how it turns on its feet, a second, and how fast and how long a hop carries it on (0: it just jumps). */
SBG_API int32_t sbg_mind_steer(sbg_mind* mind, float turn, float hop_speed, float hop_seconds);
/* Then how it walks. */
SBG_API int32_t sbg_mind_walk(sbg_mind* mind, const sbg_walk* walk);
typedef struct sbg_wings {
    float climb, sink;       /* blocks a second, at most */
    float turn;              /* degrees a second */
    float ahead;             /* it looks for land so far ahead, */
    float clearance;         /* and flies so high over it */
    float half_span;         /* so far to each side too; 0: it is as wide as a column */
    int32_t banks;           /* it only flies where it faces, and comes round in an arc */
} sbg_wings;
SBG_API int32_t sbg_mind_wings(sbg_mind* mind, const sbg_wings* wings);
/* And what it does. The host stays as long as the mind. Once. */
SBG_API int32_t sbg_mind_behave(sbg_mind* mind, const sbg_mind_host* host, const sbg_behaviour* all, int32_t count);
/* The entity thinks with it; NULL: no more. */
SBG_API int32_t sbg_entity_mind(sbg_entity* entity, sbg_mind* mind);

/* The tick of a creature: its senses, then its mind, as far as it has them. */
SBG_API int32_t sbg_entity_think(sbg_entity* entity, float seconds);
/* It chooses, does what it chose, walks, and shows it. */
SBG_API int32_t sbg_mind_tick(sbg_mind* mind, float seconds);
/* Parts of it: only the choice and the behaviours' ticks; and only the walk. */
SBG_API int32_t sbg_mind_choose(sbg_mind* mind, float seconds);
SBG_API int32_t sbg_mind_walk_on(sbg_mind* mind, float seconds);
/* It was hurt, by whoever did it last (sbg_living_attacker). */
SBG_API int32_t sbg_mind_hurt(sbg_mind* mind, float damage);
/* Everything it does ends. */
SBG_API int32_t sbg_mind_stop(sbg_mind* mind);

/* The most urgent of what it does, or SBG_NONE; whether it does something; all of it, in the order they began. */
SBG_API int32_t sbg_mind_leader(const sbg_mind* mind);
SBG_API int32_t sbg_mind_does(const sbg_mind* mind, int32_t which);
SBG_API int32_t sbg_mind_doing(const sbg_mind* mind, int32_t* out, int32_t cap);
/* 1 for what is done once and then held (SBG_MOB_*), and begins anew each time. */
SBG_API int32_t sbg_mob_once(int32_t behaviour);

/* ---- What a behaviour can do */

/* The player it is after, or the nearest one: 1, or 0 when there is nobody. */
SBG_API int32_t sbg_mind_target(sbg_mind* mind, double out[3]);
SBG_API int32_t sbg_mind_nearest(sbg_mind* mind, sbg_seen* out);
/* 1 when it knows that there is somebody to fight: always without senses. */
SBG_API int32_t sbg_mind_alerted(const sbg_mind* mind);
SBG_API int32_t sbg_mind_sees_target(sbg_mind* mind, const double eye[3], int32_t through_leaves);
SBG_API int32_t sbg_mind_hurt_target(sbg_mind* mind, float amount, float knockback);
/* Who did harm, for `hurt` (NULL: nobody knows). */
SBG_API int32_t sbg_mind_blame(sbg_mind* mind, const double at[3]);
/* The nearest living entity of these types (1 << SBG_COW ..) within `range`, looked for four times a second within `scan`: 1 and where it is now, or 0. A
 * creature has one such fear. */
SBG_API int32_t sbg_mind_threat(sbg_mind* mind, int32_t types, float scan, float range, double out[3]);

/* Turns where it stands, so many degrees a second (0: not at all); returns how many are left. SBG_FAR for no point. */
SBG_API float sbg_mind_face(sbg_mind* mind, const double* point, float turn);
SBG_API int32_t sbg_mind_turn(sbg_mind* mind, float x, float z, float turn, float seconds);
SBG_API float sbg_mind_turn_left(const sbg_mind* mind, float x, float z);
/* One tick of going that way, without a route (of length 1); `hops`: over what is in the way. */
SBG_API int32_t sbg_mind_go(sbg_mind* mind, float x, float z, float speed, float seconds, int32_t hops);
SBG_API int32_t sbg_mind_halt(sbg_mind* mind);
/* Up: a jump, or a stroke in water. 1 when it did. */
SBG_API int32_t sbg_mind_rise(sbg_mind* mind);
SBG_API int32_t sbg_mind_rest(sbg_mind* mind, float seconds); /* time passes for that; sbg_mind_walk_on does it */

/* Walk there; every tick if it moves. `speed`: times its own. And do not. */
SBG_API int32_t sbg_mind_go_to(sbg_mind* mind, const double goal[3], float near, float speed);
SBG_API int32_t sbg_mind_stay(sbg_mind* mind);
/* Nearer to something to fight, up to a distance, and there it only faces it. Returns whether it is there, which is `holding` the next time. */
SBG_API int32_t sbg_mind_close_in(sbg_mind* mind, const double* point, float distance, float speed, int32_t holding);
/* The points of its route, on foot or in the air, where they are in the world. How many; `complete`: it leads all the way. Any thread. */
SBG_API int32_t sbg_mind_route(const sbg_mind* mind, int32_t air, double* xyz, int32_t cap, int32_t* complete);

/* Whether what it walks to is out of reach, by how its routes end. One for each goal, all zeros at first, once a tick on the way. */
typedef struct sbg_reach {
    int32_t ends;            /* of routes that did not get there, one after the other, none of them nearer */
    int32_t at_end;
    float nearest;           /* at the best of them, 0 before the first */
} sbg_reach;
SBG_API int32_t sbg_reach_lost(sbg_reach* reach, const sbg_mind* mind, float distance);

/* ---- In the air (sbg_mind_wings) */

/* One tick of a body that flies by itself, as fast as it says: along what it runs into, which it remembers (sbg_entity_state.blocked_*). */
SBG_API int32_t sbg_entity_glide(sbg_entity* entity, float seconds);
/* A new flight, and its end: detours and the route are forgotten. */
SBG_API int32_t sbg_fly_begin(sbg_mind* mind);
SBG_API int32_t sbg_fly_end(sbg_mind* mind);
SBG_API int32_t sbg_fly_cruise(sbg_mind* mind, double height);
SBG_API int32_t sbg_fly_load(sbg_mind* mind, float hangs); /* it carries something that hangs so far under it */
/* One tick: to a point; to a far one by a route; and to a near one without, over and round what is in the way. */
SBG_API int32_t sbg_fly_to(sbg_mind* mind, const double point[3], float speed, float seconds);
SBG_API int32_t sbg_fly_along(sbg_mind* mind, const double goal[3], float speed, float seconds);
SBG_API int32_t sbg_fly_straight(sbg_mind* mind, const double point[3], float speed, float seconds);
/* Only the route: the point to fly at next. */
SBG_API int32_t sbg_fly_way(sbg_mind* mind, const double goal[3], float seconds, double out[3]);
/* Turns that way as fast as it does in the air; and banks: `direction` becomes the one it can fly in now, shorter the more it still has to turn. */
SBG_API int32_t sbg_fly_face(sbg_mind* mind, float x, float z, float seconds);
SBG_API int32_t sbg_fly_bank(sbg_mind* mind, float direction[2], float turn, float seconds);
/* After each move: away from what it was pressed against. */
SBG_API int32_t sbg_fly_free(sbg_mind* mind, float seconds);

/* ---- How a player looks around ------------------------------------------------------------------------------------------------------------- */

#define SBG_GAZE_VIEW 60.0f   /* degrees from the middle: on his screen, */
#define SBG_GAZE_FOCUS 22.0f  /* and what he looks at */
/* Whether a point is so near the middle of his view, and not farther than `most`. */
SBG_API int32_t sbg_gaze_within(const double eye[3], const float look[3], const double point[3], float degrees, float most);
/* Along the ground: 0 straight ahead, 180 behind him. */
SBG_API float sbg_gaze_angle(const double eye[3], const float look[3], const double point[3]);

/* What he did with himself in the last seconds, to one who watches him. All zeros: nothing is known. */
typedef struct sbg_habits {
    float turning;           /* degrees a second */
    float speed;             /* blocks a second */
    float vx, vz;
    float turned_away;       /* seconds he has had his back to it */
    int32_t seen;
    float yaw;
    int32_t reserved;
    double x, z;
} sbg_habits;
SBG_API void sbg_habits_watch(sbg_habits* habits, const float look[3], const double player[3], const double watcher[3], float seconds);
SBG_API int32_t sbg_habits_moving(const sbg_habits* habits);
/* Where he will be if he goes on like that. */
SBG_API void sbg_habits_predict(const sbg_habits* habits, const double player[3], float seconds, double out[3]);

/* How hard he hunts it with his eyes, and where he saw it last. All zeros: not at all. */
typedef struct sbg_hunt {
    float level;             /* 0 .. 1 */
    int32_t seen;
    double x, y, z;
} sbg_hunt;
#define SBG_HUNTED_AT 0.4f    /* from here on it had better keep away */
/* `look` may be NULL: nobody knows. */
SBG_API void sbg_hunt_watch(sbg_hunt* hunt, int32_t in_view, int32_t watched, const double stalker[3], const double eye[3], const float* look,
                            float seconds);

#ifdef __cplusplus
}
#endif
