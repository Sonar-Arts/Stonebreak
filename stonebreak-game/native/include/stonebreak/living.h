/* Who and what is in a world besides its blocks (#481): creatures, players' figures, drops, projectiles, boats. This header has what they all share:
 * their kinds, where one is and what state it is in, harm and lasting effects, the list of them in a world and its tick, and how they are kept
 * with the cubes they stand in.
 *
 * WHO DOES WHAT. An entity's values (sbg_entity_state) and the rules that are the same for all of them are here. What one species does is its host's:
 * scripts. So a tick goes through the entities in order and asks the host of each to live (sbg_entity_host.update), which for a creature leads back
 * here (sbg_living_update) for what every creature does, and that asks the host again for the two things a species may do its own way: how it is
 * slowed (slow) and what it wants (think).
 *
 * IDS. A host gives each entity it makes a number (`who`), and gets that number in every call. It may hold on to an sbg_entity too, until it drops it
 * (sbg_entity_drop); a world holds its own, so an entity is good as long as anybody has it.
 *
 * VALUES ARE READ WHERE THEY ARE. sbg_entity_values is the entity's own memory, which stays where it is as long as the entity does; a host may read
 * and write it, in the thread that ticks the world. What is written there counts at once.
 *
 * THREADS. A list may be asked and added to from any thread; everything else is for the one that ticks it. */
#pragma once

#include "stonebreak/content.h"
#include "stonebreak/game.h"
#include "stonebreak/saves.h"
#include "stonebreak/world.h"

#ifdef __cplusplus
extern "C" {
#endif

/* ---- Kinds ------------------------------------------------------------------------------------------------------------------------------- */

enum { /* in this order on the wire: new ones come at the end */
    SBG_COW = 0, SBG_SHEEP = 1, SBG_CHICKEN = 2, SBG_GOOSE = 3, SBG_GOBLIN = 4, SBG_VESTIGE = 5, SBG_BLOCK_DROP = 6, SBG_ITEM_DROP = 7,
    SBG_REMOTE_PLAYER = 8, SBG_ILLUSION_DECOY = 9, SBG_FIRE_BOLT = 10, SBG_ARROW = 11, SBG_RUNE_BOLT = 12, SBG_VESTIGE_ORB = 13, SBG_RUNE_ZONE = 14,
    SBG_CALTROP_CLUSTER = 15, SBG_BOBBER = 16, SBG_DINGHY = 17, SBG_LIGHT_ORB = 18, SBG_DIRE_VULTURE = 19, SBG_DIRE_VULTURE_CHICK = 20, SBG_BASS = 21,
    SBG_ENTITY_TYPES = 22
};

enum { SBG_DAMAGE_TYPES = 6 }; /* SBG_SLASHING .. SBG_UNTYPED */

/* Who or what did harm; on the wire too. */
enum {
    SBG_BY_UNKNOWN = 0, SBG_BY_PLAYER = 1, SBG_BY_SURROUNDINGS = 2, SBG_BY_FALL = 3, SBG_BY_DROWNING = 4, SBG_BY_FIRE = 5, SBG_BY_EXPLOSION = 6,
    SBG_BY_ARROW = 7, SBG_BY_BLEED = 8,
    SBG_BY_ARCANE = 9, /* a player's spell */
    SBG_BY_MOB = 10,   /* one creature to another: nobody is credited, nobody takes notice */
    SBG_SOURCES = 11
};

typedef struct sbg_entity_type {
    const char* id;         /* COW */
    const char* name;       /* Cow */
    const char* model;      /* the id of its model, or NULL */
    float max_health;
    float move_speed;
    float height;
    float width;
    float length;
    float leg_height;       /* from the ground to the bottom of the body */
    int32_t living;
    int32_t replicated;     /* clients are told of it */
    int32_t glossary;       /* it has a page there, and /spawn knows it */
    int32_t has_attributes; /* then the six below are its own */
    int32_t strength;
    int32_t dexterity;
    int32_t constitution;
    int32_t intelligence;
    int32_t wisdom;
    int32_t charisma;
    float taken[SBG_DAMAGE_TYPES]; /* of each type of damage: below 1 it resists, above 1 it is weak */
    int32_t weakness;              /* SBG_BY_*, or SBG_NONE */
    const char* weakness_text;     /* or NULL */
    const char* armor_text;
    const char* resistance_text;
    const char* const* looks;      /* its variants' names */
    int32_t look_count;
    const char* const* abilities;
    int32_t ability_count;
} sbg_entity_type;
/* NULL for a number that is none. It stays for good. */
SBG_API const sbg_entity_type* sbg_entity_type_get(int32_t type);

/* ---- Where they are ---------------------------------------------------------------------------------------------------------------------- */

/* The world around entities. One without a world is for figures in menus and for tests: nothing stops them there. */
typedef struct sbg_place sbg_place;

typedef struct sbg_place_host {
    void* user;
    void* (*physics)(void* user); /* the cp_world, its doors and torches as they are now; NULL when there is none */
    int64_t (*nanos)(void* user); /* the clock of play */
    void* (*ground)(void* user);  /* the same cp_world without a look at its doors: for routes and feet. Only asked for a place without a sbg_world */
    float (*daylight)(void* user); /* 0 the darkest night .. 1; NULL: it is always day */
} sbg_place_host;

enum {
    SBG_PLACE_SHOWN = 1,   /* what a client sees: nobody thinks or is moved here, but for what is only seen or heard */
    SBG_PLACE_SCENE = 2    /* simulated where it is drawn: a menu's world */
};
/* `world` may be NULL. It has to outlive the place, and the place its entities' last call. */
SBG_API sbg_place* sbg_place_create(const sbg_world* world, int32_t flags, const sbg_place_host* host);
SBG_API void sbg_place_destroy(sbg_place* place);

/* ---- An entity --------------------------------------------------------------------------------------------------------------------------- */

typedef struct sbg_entity sbg_entity;

typedef struct sbg_entity_state {
    double x, y, z;           /* a creature's position is the bottom of its body, its legs are under that */
    float vx, vy, vz;
    float pitch, yaw, roll;   /* degrees; the model's front is -Z at 0 */
    float scale_x, scale_y, scale_z;
    float health, max_health;
    float submersion;         /* how much of it is under water, 0 .. 1, as of its last step */
    float age;
    float width, height, length, leg_height;
    /* creatures */
    float move_speed;
    float jump_velocity;
    float max_step_up;        /* it walks up so much without a jump */
    float glide_sink;         /* it sinks so fast with nothing under it; 0: it falls */
    float max_glide_drop;
    float damage_factor;      /* of all harm, beside everything else: 0 for what cannot be hurt */
    float lift;               /* its model is drawn so high over its place */
    float hit_yaw;            /* ... and turned so */
    /* the animation it plays, and since when */
    int32_t clip;             /* -1 before the first */
    int32_t clip_once;        /* it plays through and holds */
    float clip_state_time;    /* since the clip changed */
    float clip_total_time;
    int32_t type;             /* SBG_COW .. */
    int32_t alive;
    int32_t on_ground;
    int32_t in_water;
    int32_t moving;
    int32_t riding;           /* something carries it: sbg_vehicle_sit (stonebreak/vehicles.h) says so; it is only read here */
    int32_t seat;             /* -1 for none */
    int32_t shadow;           /* a client's copy of a server's entity */
    int32_t called;           /* by a command: it does not go because there are too many */
    int32_t network;          /* its number on the wire, -1 for none */
    int32_t owner;            /* the player who shot or cast it, -1 for none */
    int32_t effect_bits;      /* a shadow: the lasting effects the server says it has (1 << SBG_EFFECT_*) */
    int32_t player;           /* a player's figure: whose, -1 for none */
    uint64_t handle;          /* in the list it is in; 0: in none. Not to be written */
    int64_t chance;           /* its own java.util.Random: that one's seed as it keeps it */
    int32_t blocked_across;   /* in its last sbg_entity_glide (stonebreak/minds.h) a wall stopped it, */
    int32_t blocked_up;       /* ... and floor or ceiling */
} sbg_entity_state;

enum { SBG_AS_CREATURE = 1, SBG_AS_WATER_ANIMAL = 2 }; /* sbg_entity_desc.as */

enum { /* what sbg_entity_host.update answers */
    SBG_LIVED = 0,        /* the world moves it now */
    SBG_LIVED_MOVED = 1   /* it moved itself */
};
enum { SBG_KIND_MELEE = 0, SBG_KIND_ABILITY = 1, SBG_KIND_OTHER = 2 }; /* a hit, for a server that checks it; the host's own numbers are fine */

typedef struct sbg_blow {
    float amount;          /* as rolled */
    int32_t crit;
    int32_t saved;         /* a saving throw halved it */
    int32_t source;        /* SBG_BY_* */
    int32_t damage_type;
    int32_t weapon;        /* an item, or SBG_BLOW_* */
    int32_t kind;          /* SBG_KIND_* */
    int32_t from_known;    /* then the next three say where the attacker stands */
    double from_x, from_y, from_z;
    int32_t local_credit;  /* the player at this machine did it */
    float dealt;           /* out: what it came to */
} sbg_blow;
/* A weapon is safe to be hit by again for half a second; these stand for hits without one. */
enum { SBG_BLOW_NO_WEAPON = -1, SBG_BLOW_TICK = -2, SBG_BLOW_JUMP = -3 };

/* A place to sit in an entity (stonebreak/vehicles.h). */
typedef struct sbg_seat {
    double x, y, z;
    float yaw;       /* where who sits there looks, as an entity's */
    int32_t reserved;
} sbg_seat;
enum { SBG_FOLLOW_NOW = 0, SBG_FOLLOW_AGAIN = 1 };

/* What entities ask of whoever made them and tell them. Each returns SBG_ERROR when it failed: then the call that led to it ends there and fails as
 * well. Any may call back in here. */
/* What an entity keeps in its save beside its values, by name; names are the save's. */
typedef struct sbg_kept sbg_kept;
SBG_API void sbg_kept_text(sbg_kept* to, const char* name, const char* text); /* NULL: nothing */
SBG_API void sbg_kept_whole(sbg_kept* to, const char* name, int32_t value);
SBG_API void sbg_kept_real(sbg_kept* to, const char* name, float value);
SBG_API void sbg_kept_flag(sbg_kept* to, const char* name, int32_t value);

typedef struct sbg_entity_host {
    void* user;
    int32_t (*update)(void* user, int64_t who, float seconds);      /* it lives for one tick; answers SBG_LIVED* */
    int32_t (*shown)(void* user, int64_t who, float seconds);       /* a shadow: where it is now and how it looks */
    int32_t (*played)(void* user, int64_t who, float seconds);      /* in a scene, after its tick: how it looks */
    int32_t (*slow)(void* user, int64_t who, float seconds);        /* a creature: sbg_entity_slow, unless it has a way of its own */
    int32_t (*think)(void* user, int64_t who, float seconds);       /* ... decides what it does; NULL: sbg_entity_think (stonebreak/minds.h) */
    int32_t (*stepped)(void* user, int64_t who);                    /* ... may be heard walking: only in a shown place */
    int32_t (*died)(void* user, int64_t who);                       /* at once, in the middle of the blow */
    int32_t (*struck)(void* user, int64_t who, const sbg_blow* blow); /* numbers, sounds, credit; before the next */
    int32_t (*hurt)(void* user, int64_t who, const sbg_blow* blow); /* it knows where its attacker is now */
    /* A shadow is never changed here: the server has to do it. `hit` answers whether it was sent. */
    int32_t (*send_hit)(void* user, int64_t who, const sbg_blow* blow);
    int32_t (*send_effect)(void* user, int64_t who, int32_t effect, float seconds, float strength);
    int32_t (*send_push)(void* user, int64_t who, float x, float y, float z, float across, float up);
    /* A lasting effect of player `player` did harm to it. */
    int32_t (*credit)(void* user, int64_t who, int32_t player, float dealt, int32_t killed, int32_t source);
    int32_t (*keep)(void* user, int64_t who, sbg_kept* to); /* it is saved, with what it keeps besides; SBG_NONE: it is not */
    /* SEATS. The next three may be NULL for entities that have nothing to do with them. */
    int32_t (*seat)(void* user, int64_t who, int32_t seat, sbg_seat* out); /* a vehicle of a script's (sbg_vehicle_make): where that seat is now */
    int32_t (*sat)(void* user, int64_t who, int64_t vehicle, int32_t seat); /* it took this seat, by the rules there: a creature stops what it did */
    /* A shadow is needed before its turn. NOW: where the server has it at this moment. AGAIN: it was moved here; from where it is it follows the server again. */
    int32_t (*follow)(void* user, int64_t who, int32_t how);
} sbg_entity_host;

typedef struct sbg_entity_desc {
    const sbg_entity_host* host; /* stays as long as the entity */
    sbg_place* place;
    int64_t who;
    int64_t chance;              /* the seed of its own java.util.Random */
    double x, y, z;
    int32_t type;
    int32_t as;                  /* SBG_AS_*: a creature gets its type's health, speed and size, anything else 10 health and a cube of 1 */
} sbg_entity_desc;
SBG_API sbg_entity* sbg_entity_create(const sbg_entity_desc* desc);
SBG_API void sbg_entity_drop(sbg_entity* entity); /* the maker lets go of it */
SBG_API sbg_entity_state* sbg_entity_values(sbg_entity* entity);

/* What scripts keep with it (stonebreak/saves.h, sbg_blob_*): a text that is saved with it as it is. A text result; empty or NULL: nothing. */
SBG_API int32_t sbg_entity_blobs(const sbg_entity* entity, char* out, int32_t cap);
SBG_API int32_t sbg_entity_blobs_set(sbg_entity* entity, const char* blobs);

/* The tick of an entity whose kind is C++ altogether, as its list does it: answers SBG_LIVED*. */
SBG_API int32_t sbg_entity_tick(sbg_entity* entity, float seconds);

/* The time to show its animation at, and another animation, which begins at 0. */
SBG_API float sbg_entity_clip_time(const sbg_entity* entity);
SBG_API void sbg_entity_clip_set(sbg_entity* entity, int32_t clip, int32_t once);

/* A second's part of age, air and ground, which slow it. */
SBG_API int32_t sbg_entity_slow(sbg_entity* entity, float seconds);
/* One step of the physics: water or gravity, the move, friction; and one without all that, for what flies. `blocked` gets whether a wall, and whether
 * floor or ceiling stopped it. */
SBG_API int32_t sbg_entity_step(sbg_entity* entity, float seconds);
SBG_API int32_t sbg_entity_fly(sbg_entity* entity, float seconds, int32_t blocked[2]);
/* 1 when its body at that place would be in something solid. */
SBG_API int32_t sbg_entity_blocked(sbg_entity* entity, double x, double y, double z);
/* minX minY minZ maxX maxY maxZ: the body that walks and is pushed. */
SBG_API void sbg_entity_box(const sbg_entity* entity, double out[6]);
/* 1 when the two overlap; and pushes them apart. */
SBG_API int32_t sbg_entity_touches(const sbg_entity* a, const sbg_entity* b);
SBG_API int32_t sbg_entity_part(sbg_entity* a, sbg_entity* b);
/* What water does to a body: its speed up or down after a while so deep in it, and how much of its speed along the ground is left to it. */
SBG_API float sbg_water_rise(float speed, float submersion, float seconds);
SBG_API float sbg_water_slows(float submersion);
/* How much of it is under water now. */
SBG_API float sbg_entity_submersion(sbg_entity* entity);

/* Moves it out of blocks to where there is room for it: near by, else above, else it stays. */
SBG_API int32_t sbg_entity_make_room(sbg_entity* entity, const sbg_cells* cells);

/* Plain harm, without any rule: `died` is called when it was the last. */
SBG_API int32_t sbg_entity_wound(sbg_entity* entity, float amount);

/* ---- Creatures --------------------------------------------------------------------------------------------------------------------------- */

/* One tick of a creature: what it is safe from, age and friction (slow), lasting effects, what it thinks unless it is stunned or sits somewhere,
 * its animation's clock. */
SBG_API int32_t sbg_living_update(sbg_entity* entity, float seconds);

/* A blow: 1 when it counted, 0 when it is dead, safe from that weapon just now, or a shadow nobody can send it for. */
SBG_API int32_t sbg_living_hit(sbg_entity* entity, sbg_blow* blow);
/* Where its last attacker stood: 1, or 0 when that is not known. And pushed away from there, if it is. */
SBG_API int32_t sbg_living_attacker(const sbg_entity* entity, double out[3]);
SBG_API int32_t sbg_living_recoil(sbg_entity* entity);
/* Pushed along (x, z), however long that is; never faster than 8 across. */
SBG_API int32_t sbg_living_push(sbg_entity* entity, float x, float y, float z, float across, float up);

/* Off the ground; and up through the water it is in. How high the one and the other take it. */
SBG_API void sbg_living_jump(sbg_entity* entity);
SBG_API void sbg_living_swim_up(sbg_entity* entity);
SBG_API float sbg_living_jump_height(const sbg_entity* entity);
SBG_API float sbg_living_stroke_height(const sbg_entity* entity);

/* Panic: for so long, or as long as before if that is longer. */
SBG_API void sbg_living_bewilder(sbg_entity* entity, float seconds);
SBG_API int32_t sbg_living_bewildered(const sbg_entity* entity);
/* The creature it has to attack next, NULL for none; forgotten when the panic ends. Its `who`, or SBG_NONE. */
SBG_API void sbg_living_turn_on(sbg_entity* entity, sbg_entity* victim);
SBG_API int64_t sbg_living_victim(const sbg_entity* entity);

enum { /* on the wire, by their numbers */
    SBG_EFFECT_BURNING = 0, SBG_EFFECT_STUNNED = 1, SBG_EFFECT_ARMOR_BREAK = 2, SBG_EFFECT_BLEED = 3, SBG_EFFECT_ROOT = 4, SBG_EFFECT_EXPOSED = 5,
    SBG_EFFECT_CRIPPLE = 6, SBG_EFFECT_AMPLIFIED = 7, SBG_EFFECT_SPELLMARKED = 8, SBG_EFFECT_SHAKEN = 9, SBG_EFFECT_REVEALED = 10,
    SBG_EFFECT_FLAT_FOOTED = 11, SBG_EFFECT_VEILED = 12, SBG_EFFECT_SMOKESCREEN = 13, SBG_EFFECT_EYES_DARK = 14, SBG_EFFECT_BLIGHTED = 15,
    SBG_EFFECT_SOAKED = 16, SBG_EFFECTS = 17
};
/* A lasting effect begins, or goes on. `player` gets the credit for what harm it does, -1 for nobody. */
SBG_API int32_t sbg_living_affect(sbg_entity* entity, int32_t effect, float seconds, float strength, int32_t player);
SBG_API void sbg_living_cure(sbg_entity* entity, int32_t effect);
SBG_API int32_t sbg_living_effects(const sbg_entity* entity); /* 1 << SBG_EFFECT_* of each */
SBG_API float sbg_living_strength(const sbg_entity* entity, int32_t effect); /* 0 without it */
SBG_API int32_t sbg_living_effects_pass(sbg_entity* entity, float seconds);
/* What harm from a source is multiplied by, and its speed. */
SBG_API float sbg_living_harm_factor(const sbg_entity* entity, int32_t source);
SBG_API float sbg_living_speed_factor(const sbg_entity* entity);

/* ---- All of them in a world --------------------------------------------------------------------------------------------------------------- */

typedef struct sbg_entities sbg_entities;

typedef struct sbg_entities_host {
    void* user;
    int32_t (*joined)(void* user, int64_t who);
    int32_t (*left)(void* user, int64_t who);
    int32_t (*moved)(void* user, float seconds);  /* all of them have lived; before who sits is carried, they are pushed apart and the dead go. May be NULL */
    int32_t (*aimed)(void* user);                 /* a ray is about to be tried: lift, hit_yaw and leg_height have to be right */
    /* Makes one that was saved, by what its type kept besides; its values are set afterwards, and it is added. NULL: it does not come back.
     * SBG_NONE: nobody here knows what it is. Then what was saved stays with its cube and is saved again as it is. */
    int32_t (*restore)(void* user, const sbg_saved_entity* saved, sbg_entity** made);
    /* The animals a column begins with, once. SBG_NONE: nobody here knows any; it is asked again when the column comes back. */
    int32_t (*settle)(void* user, int64_t cx, int64_t cz);
    /* It is not in the list any more without having `left`: it was taken back before it joined, or the world goes. What is kept for it can go. In any
     * thread, and it may not call back in here. NULL: nobody asks. */
    int32_t (*let_go)(void* user, int64_t who);
} sbg_entities_host;

/* `place` outlives it. */
SBG_API sbg_entities* sbg_entities_create(sbg_place* place, const sbg_entities_host* host);
/* Lets go of everybody. */
SBG_API void sbg_entities_destroy(sbg_entities* all);

/* It joins at the next tick; nothing when it is in already. */
SBG_API int32_t sbg_entities_add(sbg_entities* all, sbg_entity* entity);
/* It leaves at the end of the tick, and at once when it had not joined. */
SBG_API int32_t sbg_entities_remove(sbg_entities* all, sbg_entity* entity);
enum { SBG_ENTITY_OUT = 0, SBG_ENTITY_COMING = 1, SBG_ENTITY_IN = 2, SBG_ENTITY_LEAVING = 3 };
SBG_API int32_t sbg_entities_state(const sbg_entities* all, const sbg_entity* entity);

/* Whose machine this is: a client's own player, -1 for none. His figure is not among those here. */
SBG_API void sbg_entities_me(sbg_entities* all, int32_t player);
/* So many seconds pass for everybody. */
SBG_API int32_t sbg_entities_tick(sbg_entities* all, float seconds);
/* The world is going away: who was coming does not come, and the dead go; the host hears of nobody. */
SBG_API int32_t sbg_entities_end(sbg_entities* all);
/* 1 when enough around it is known to let it live. */
SBG_API int32_t sbg_entities_awake(const sbg_entities* all, const sbg_entity* entity);

/* Moves on when somebody joined or left. */
SBG_API int64_t sbg_entities_version(const sbg_entities* all);
/* The numbers of those in the world, in the order they joined; then, when asked for, of those to come. Returns how many there are. */
SBG_API int32_t sbg_entities_all(const sbg_entities* all, int32_t coming, int64_t* out, int32_t cap);
/* Of those who live, in the same order: of a type (-1: any), creatures only, within a distance of a place (negative: anywhere). */
SBG_API int32_t sbg_entities_find(sbg_entities* all, int32_t type, int32_t creatures, double x, double y, double z, double within, int64_t* out, int32_t cap);
/* The nearest one: its number, or SBG_NONE. */
SBG_API int64_t sbg_entities_nearest(sbg_entities* all, int32_t type, double x, double y, double z);
/* In a cube, shadows and players' figures not counted, they are removed. */
SBG_API int32_t sbg_entities_clear_cube(sbg_entities* all, int64_t cx, int64_t cy, int64_t cz);

typedef struct sbg_crossing {
    int64_t who;
    float at;         /* in lengths of the direction */
    int32_t reserved;
} sbg_crossing;
/* The living creatures whose model, grown by `margin`, a ray enters up to `most` lengths of its direction, the nearest first. */
SBG_API int32_t sbg_entities_cross(sbg_entities* all, const double from[3], const double direction[3], float most, float margin, sbg_crossing* out, int32_t cap);
/* The box around a creature's model where it stands now, as rays find it: without a model it is the body's. */
SBG_API int32_t sbg_entity_hit_box(const sbg_entity* entity, double out[6]);
/* The same of creatures that are in no list. `who` is a place in `all` then. */
SBG_API int32_t sbg_living_cross(sbg_entity* const* all, int32_t count, const double from[3], const double direction[3], float most, float margin,
                                 sbg_crossing* out, int32_t cap);
/* The bounds of its model at rest (minX minY minZ maxX maxY maxZ, unscaled); NULL: it has none. */
SBG_API void sbg_entity_model_box(sbg_entity* entity, const float box[6]);

/* THEY ARE KEPT WITH THE CUBES they stand in: the host passes on what its world tells of cubes (SBG_CUBE_INSTALLED, _PENDING, _SAVING, _STAYS, SBG_COLUMN_READY; and
 * _GONE, if it ever answers SBG_NONE to `restore`). */
SBG_API int32_t sbg_entities_cube(sbg_entities* all, int32_t what, sbg_cube* cube, int64_t cx, int64_t cy, int64_t cz);
/* Who belongs to a cube now, the ones to come too. */
SBG_API int32_t sbg_entities_of_cube(sbg_entities* all, int64_t cx, int64_t cy, int64_t cz, int64_t* out, int32_t cap);

#ifdef __cplusplus
}
#endif
