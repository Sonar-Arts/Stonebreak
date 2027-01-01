/* Figures (#481): what a creature's or a player's body is, and how it is posed. Their files (.sbe, and the models of blocks, items and bare .omo
 * files as something to wear), the clips and sockets in them, bodies moved by an animation graph or by clips, and what they wear.
 *
 * A FIGURE is a file as it was loaded. It never changes, so any thread may read it, and it stays as long as anybody has it: a pointer a function
 * gives "to the caller" is given back with sbg_figure_drop. A reload makes a new one.
 *
 * A BODY belongs to one thread at a time. It holds on to the figure it is of. What it is posed into is the caller's memory: 16 floats a joint,
 * column by column, in model space. `skin` is what the graphics card skins with and what sockets hang on, `world` where each joint is.
 *
 * LOOKS are the variants a figure's file has, by name, whatever its case; one it does not have is the default one. */
#pragma once

#include "stonebreak/character.h"
#include "stonebreak/content.h"
#include "stonebreak/game.h"

#ifdef __cplusplus
extern "C" {
#endif

/* ---- Files -------------------------------------------------------------------------------------------------------------------------------- */

typedef struct sbg_figure {
    const char* id;          /* its object id; of a model alone, what its file is called */
    const void* file;        /* mct_file*, open for as long as the figure; NULL for a model alone */
    const void* model;       /* the .omo of its default look */
    int64_t model_size;
    int32_t has_character;
    int32_t reserved;
} sbg_figure;

SBG_API void sbg_figure_keep(const sbg_figure* figure);
SBG_API void sbg_figure_drop(const sbg_figure* figure);

/* The game's file at `path` ("/sbe/Mobs/SB_Cow.sbe"); waits while it loads. The caller's. */
SBG_API const sbg_figure* sbg_figure_at(sbg_content* content, const char* path);
/* One that is no asset of the game's, by the extension of its name: .sbe, .sbo or .omo. The caller's. */
SBG_API const sbg_figure* sbg_figure_read(sbg_content* content, const void* bytes, int64_t size, const char* name);

/* The mml_model of a look, for who draws it; it stays as long as the figure. */
SBG_API const void* sbg_figure_model(const sbg_figure* figure, const char* look);
/* A copy of the clip of a state, a cm_clip that is the caller's (cm_clip_destroy). NULL without an error when it has none. */
SBG_API void* sbg_figure_new_clip(const sbg_figure* figure, const char* state);

/* A host whose renderer can only draw models it has read itself reads them for the figures too, so that there is one of each. `read` answers
 * with an mml_model that stays until `release` gets it, or puts what is wrong into `error` and answers NULL. Both are called from any thread.
 * Before the first figure; without them the figures read their models themselves. */
typedef const void* (*sbg_model_read_fn)(void* user, const void* omo, int64_t size, const char* called, sbg_bytes* error);
typedef void (*sbg_model_release_fn)(void* user, const void* model);
SBG_API int32_t sbg_figure_models(sbg_content* content, sbg_model_read_fn read, sbg_model_release_fn release, void* user);

/* For assets of the host that are made from one: the number of their type in the registry, and the value, as sbg_content_sbo. */
SBG_API int32_t sbg_figure_type(const sbg_content* content);
SBG_API const sbg_figure* sbg_figure_value(sbg_content* content, int64_t asset, int32_t staged);

/* THE CATALOG: every creature and vehicle, by object id. It is an asset too, whose id is SBG_FIGURES. */
#define SBG_FIGURES "figures"
SBG_API int32_t sbg_figure_catalog_type(const sbg_content* content);
/* The paths of its files, a line each, as a text result. */
SBG_API int32_t sbg_figure_catalog_value(sbg_content* content, int64_t asset, int32_t staged, char* out, int32_t cap);
/* Takes the catalog as it is loaded now, waiting for it; until the first time there is nobody in it. Returns how many it has. What was made of the
 * figures before is forgotten (sbg_figures_forget). */
SBG_API int32_t sbg_figures_take(sbg_content* content);
/* The one with an object id; the caller's. NULL without an error when there is none. */
SBG_API const sbg_figure* sbg_figure_of(sbg_content* content, const char* id);
/* 1 when files were reloaded since the last sbg_figures_forget. */
SBG_API int32_t sbg_figures_changed(const sbg_content* content);
/* After a reload: what was made of figures is made again when it is asked for next. Bodies there are keep what they have. */
SBG_API int32_t sbg_figures_forget(sbg_content* content);
/* Moves on whenever an id may have another figure than before. */
SBG_API int32_t sbg_figures_version(const sbg_content* content);

/* ---- Measures ------------------------------------------------------------------------------------------------------------------------------ */

/* Of a character, over its feet, in blocks. */
typedef struct sbg_measures {
    float eyes;
    float height;
    float hips;
    float width;             /* from shoulder to shoulder */
} sbg_measures;

/* Fails when the figure has no character, or one that does not fit its skeleton. */
SBG_API int32_t sbg_figure_measures(const sbg_figure* figure, sbg_measures* out);
#define SBG_PLAYER_FIGURE "/sbe/Mobs/SB_Player.sbe"
/* The player's. Loads the file the first time. */
SBG_API int32_t sbg_player_measures(sbg_content* content, sbg_measures* out);

/* The box round what is drawn at rest, in model space: low x, y, z, high x, y, z. */
SBG_API int32_t sbg_figure_box(const sbg_figure* figure, const char* look, float out[6]);
/* The same of one in the catalog; SBG_NONE when it is not there. */
SBG_API int32_t sbg_figure_box_of(sbg_content* content, const char* id, const char* look, float out[6]);

/* Its sockets on the rig of a look's model, a cr_sockets that is the caller's (cr_sockets_destroy) and that the figure has to outlive: the model's own
 * and the character's, which win over the model's of the same name. */
SBG_API void* sbg_figure_new_sockets(const sbg_figure* figure, const char* look);
/* How many joints a look has: a pose of it takes 16 floats for each. */
SBG_API int32_t sbg_figure_joints(const sbg_figure* figure, const char* look);

/* ---- What a creature does, and which clip shows it ------------------------------------------------------------------------------------------- */

enum { /* in this order in saves of numbers and on the wire: new ones come at the end */
    SBG_MOB_IDLE = 0, SBG_MOB_WANDERING = 1, SBG_MOB_GRAZING = 2, SBG_MOB_WING_FLAP = 3, SBG_MOB_FLYING = 4, SBG_MOB_SWIMMING = 5, SBG_MOB_STAB = 6,
    SBG_MOB_SMASH = 7, SBG_MOB_DRAW_BOW = 8, SBG_MOB_RELEASE_BOW = 9, SBG_MOB_PEEK = 10, SBG_MOB_JERK_BACK = 11, SBG_MOB_WOOSH = 12, SBG_MOB_CAST = 13,
    SBG_MOB_SCRATCH = 14, SBG_MOB_DISSOLVE = 15, SBG_MOB_GLIDING = 16, SBG_MOB_SWOOP = 17, SBG_MOB_CARRY = 18, SBG_MOB_PECK = 19, SBG_MOB_THREAT = 20,
    SBG_MOB_SLEEPING = 21, SBG_MOB_BEHAVIOURS = 22
};

/* The state whose clip a creature of a type (SBG_COW .., living.h) shows; its file may have none of that name, and then it is at rest. It stays for
 * good. NULL for a number that is none. */
SBG_API const char* sbg_mob_clip(int32_t type, int32_t behaviour);
/* And back, for a copy of it that only has to look the same. SBG_MOB_IDLE for NULL and for what is no clip. */
SBG_API int32_t sbg_mob_behaviour(int32_t type, const char* clip);

/* ---- Creatures' bodies ------------------------------------------------------------------------------------------------------------------------ */

/* A body, of any of the three kinds. */
typedef struct sbg_body sbg_body;
/* It lets go of everything now; the handle stays good for sbg_body_destroy, and every other call with it fails. */
SBG_API void sbg_body_close(sbg_body* body);
SBG_API void sbg_body_destroy(sbg_body* body);

/* What every creature of a type under an animation graph shares. Its character names the graph; the clips in the graph's slots are those of `clips_of`
 * (an object id in the catalog, or the player's), turned into this body's, or its own for NULL. Its own clips that do not loop are played over them
 * while it does what they are for. */
typedef struct sbg_mob_graph sbg_mob_graph;
typedef struct sbg_mob_ride {
    const char* clips_of;
    float walk;              /* its walking and its running pace, as multiples of its move speed */
    float run;
    int32_t reserved;
} sbg_mob_ride;
/* The caller's (sbg_mob_graph_drop). NULL when it cannot be made. Takes a while: how far its feet go is measured. */
SBG_API const sbg_mob_graph* sbg_mob_graph_make(sbg_content* content, const sbg_figure* figure, int32_t type, const sbg_mob_ride* ride);
SBG_API void sbg_mob_graph_drop(const sbg_mob_graph* graph);
typedef struct sbg_mob_graph_view {
    float walk_point;        /* the graph's speed of its walk, and of its run */
    float run_point;
    float walk_natural;      /* how fast these clips carry the body at rate 1, in model units a second */
    float run_natural;
    int32_t montages;        /* 1 << SBG_MOB_* for each that is played over the rest */
} sbg_mob_graph_view;
SBG_API int32_t sbg_mob_graph_get(const sbg_mob_graph* graph, sbg_mob_graph_view* out);

SBG_API sbg_body* sbg_mob_body_create(const sbg_mob_graph* graph);
typedef struct sbg_mob_step {
    float seconds;
    float ground_speed;      /* blocks a second */
    float move_speed;        /* its base speed, which the paces are multiples of */
    float body_scale;        /* blocks for a model unit */
    int32_t behaviour;       /* SBG_MOB_*, SBG_NONE for nothing */
    int32_t in_water;
} sbg_mob_step;
SBG_API int32_t sbg_mob_body_update(sbg_body* body, const sbg_mob_step* step, float* skin, float* world);
/* What the graph was told last: its speed, and the rate of its walk. */
SBG_API int32_t sbg_mob_body_gait(const sbg_body* body, float out[2]);

/* A body that shows one clip after the other. At a change the pose it was in and the way it was moving fade into the new clip, in `fade_seconds`. */
SBG_API sbg_body* sbg_clip_body_create(const sbg_figure* figure, const char* look, float fade_seconds);
/* To `clip_time` of the clip of `state`; NULL, or a state without a clip, is at rest. */
SBG_API int32_t sbg_clip_body_update(sbg_body* body, float seconds, const char* state, float clip_time, float* skin, float* world);

/* ---- Players' bodies -------------------------------------------------------------------------------------------------------------------------- */

enum { /* what is sent of a player's state, in 16 bits */
    SBG_STATE_SPRINTING = 1 << 0, SBG_STATE_STEALTHED = 1 << 1, SBG_STATE_SWIMMING = 1 << 2, SBG_STATE_AIRBORNE = 1 << 3, SBG_STATE_ON_GROUND = 1 << 4,
    SBG_STATE_ATTACKING = 1 << 5, SBG_STATE_TOUCHES_WATER = 1 << 6, SBG_STATE_MINING = 1 << 7, SBG_STATE_FLYING = 1 << 8, SBG_STATE_DODGING = 1 << 9,
    SBG_STATE_LIFESTEAL = 1 << 10, SBG_STATE_DODGE_NOISE = 1 << 11, SBG_STATE_DRAWING_BOW = 1 << 12,
    SBG_STATE_ACTION_SHIFT = 13, /* two bits, SBG_ACTION_* */
    SBG_STATE_SWING = 1 << 15    /* flips with every swing */
};
enum { SBG_ACTION_SWING = 0, SBG_ACTION_USE = 1, SBG_ACTION_PLACE = 2, SBG_ACTION_EAT = 3 };

enum { /* what the left arm does over everything else; on the wire: new ones come at the end */
    SBG_GESTURE_NONE = 0, SBG_GESTURE_GUST = 1, SBG_GESTURE_KINETIC = 2, SBG_GESTURE_ROT = 3, SBG_GESTURE_SPARK = 4, SBG_GESTURE_EMBER = 5,
    SBG_GESTURE_EMBER_HOLD = 6, SBG_GESTURE_LIGHT = 7, SBG_GESTURE_SPLASH = 8, SBG_GESTURE_SPLASH_HOLD = 9, SBG_GESTURE_ELECTRICITY_HOLD = 10,
    SBG_GESTURE_WIND_HOLD = 11, SBG_GESTURE_KINETIC_HOLD = 12, SBG_GESTURE_LUMINOSITY_HOLD = 13, SBG_GESTURE_BLIGHT_HOLD = 14, SBG_GESTURES = 15
};
enum { SBG_HAND_PALM = 0, SBG_HAND_INDEX_TIP = 1 };
enum { SBG_CONE_FLAME = 0, SBG_CONE_SPRAY = 1, SBG_CONE_ARCS = 2, SBG_CONE_GALE = 3, SBG_CONE_FORCE = 4, SBG_CONE_RAYS = 5, SBG_CONE_MIASMA = 6 };

typedef struct sbg_gesture {
    const char* clip;        /* of the body, or NULL */
    const char* view_clip;   /* as its owner sees it */
    float release;           /* seconds until the spell leaves the hand, or takes hold */
    float seconds;           /* all of it; one cycle when it loops */
    int32_t hand;            /* where it leaves from, SBG_HAND_* */
    float reach;             /* where it gathers until then: 0 the palm .. 1 the tip of the index finger */
    float shows;             /* ... from this second on */
    int32_t loops;           /* as long as it is asked for */
    int32_t cone;            /* SBG_CONE_* it throws, or SBG_NONE */
    float lands;             /* the second in which a rune from above is in the hand; 0: it gathers there */
} sbg_gesture;
/* In SBG_GESTURE_LIGHT the rune climbs the arm, from the shoulder to the tip of the finger. */
#define SBG_LIGHT_CLIMBS_FROM 0.25f
#define SBG_LIGHT_CLIMBS_UNTIL 1.05f
SBG_API const sbg_gesture* sbg_gesture_get(int32_t gesture);
SBG_API int32_t sbg_gesture_hold_of(int32_t cone);

/* What one is posed by. The same inputs give the same pose, for every copy of a player. */
typedef struct sbg_pose_inputs {
    float speed;             /* over the ground, blocks a second */
    float head_yaw;          /* degrees, from where the body faces; the graph limits them */
    float head_pitch;
    float bow_draw;          /* 0 .. 1 */
    float first_person;      /* 1 while its owner sees it from its own eyes; that view only, never the body */
    float gait_rate;         /* 1 as it was made */
    int32_t grounded;
    int32_t in_water;
    int32_t seated;
    int32_t sleeping;
    int32_t flying;
    int32_t crouched;
    int32_t attacking;
    int32_t swing_parity;    /* a flip is another swing, though `attacking` stays */
    int32_t action;          /* SBG_ACTION_* */
    int32_t held_kind;       /* SBG_HELD_* */
    int32_t gesture;         /* SBG_GESTURE_* */
} sbg_pose_inputs;
/* Sets what follows from SBG_STATE_*; the rest stays as it is. */
SBG_API void sbg_pose_of_state(int32_t state, float speed, int32_t seated, float head_yaw, float head_pitch, sbg_pose_inputs* out);

/* What all of them share; it stays the same one until figures are forgotten. The caller's (sbg_player_graph_drop). */
typedef struct sbg_player_graph sbg_player_graph;
SBG_API const sbg_player_graph* sbg_player_graph_of(sbg_content* content);
SBG_API void sbg_player_graph_drop(const sbg_player_graph* graph);
enum {
    SBG_PLAYER_CLIPS_STEP = 1,   /* clips say when a foot lands, not the walk's phase */
    SBG_PLAYER_FIRST_PERSON = 2  /* it has everything its owner sees of it */
};
SBG_API int32_t sbg_player_graph_has(const sbg_player_graph* graph);

/* A swing punches for so long at most, however long the weapon's lasts: one press shows the right jab and lets go before the left one of the loop is
 * seen (0.46 s). */
#define SBG_PUNCH_SECONDS 0.25f
/* One held attack is a row of swings with a frame between them, in which a loop must not fall back to its first jab. This covers a frame down to 12 a
 * second, and is short enough for a single press. */
#define SBG_PUNCH_HOLD_SECONDS 0.08f
/* A swing begun within this goes on with the other fist. */
#define SBG_COMBO_SECONDS 1.2f

/* `bare`: without clips, the graph over the rest pose. */
SBG_API sbg_body* sbg_player_body_create(const sbg_player_graph* graph, int32_t bare);
enum { SBG_BODY_POSED = 1, SBG_BODY_STEPPED = 2 };
/* Every `interval`th call poses, and writes; the others only gather time, and miss nothing. Answers SBG_BODY_*: posed or not, and a foot landed. */
SBG_API int32_t sbg_player_body_update(sbg_body* body, float seconds, const sbg_pose_inputs* inputs, int32_t interval, float* skin, float* world);
/* For a body so far from the camera, squared blocks. */
SBG_API int32_t sbg_body_interval(double distance_squared);
/* What the clips said should happen in the last pose, in order: the figure's own sound and FX events. Good until the next one; NULL after the last. */
SBG_API const char* sbg_body_event(const sbg_body* body, int32_t index);

/* Of bodies under a graph. */
SBG_API int32_t sbg_body_morphs(const sbg_body* body, float* out, int32_t cap); /* returns how many channels there are */
enum { SBG_VIEW_BODY = 0, SBG_VIEW_FIRST_PERSON = 1 };
SBG_API int32_t sbg_body_view(const sbg_body* body, int32_t view, const float* base, float* skin, float* world);
/* To look at: the state a machine of the graph is in, a montage slot, and a node's influence, time and progress. */
SBG_API int32_t sbg_body_state(const sbg_body* body, int32_t node);
typedef struct sbg_body_montage {
    int32_t montage;         /* -1: the slot is free */
    int32_t section;
    float time;
    float weight;
    int32_t ending;
} sbg_body_montage;
SBG_API int32_t sbg_body_montage_get(const sbg_body* body, int32_t slot, sbg_body_montage* out);
SBG_API int32_t sbg_body_node(const sbg_body* body, int32_t node, float out[3]); /* 1 when it was evaluated, 0 when not */

/* Which way a body faces: where it goes, and while it stands where its player looks. Yaws are a model's: 0 is its front, -Z. */
typedef struct sbg_turn {
    float yaw;
    int32_t known;           /* 0 before the first time */
} sbg_turn;
SBG_API void sbg_turn_update(sbg_turn* turn, float seconds, float vx, float vz, float look_yaw);
SBG_API float sbg_turn_head(float yaw, float look_yaw); /* of the look from there, in (-180, 180] */
SBG_API float sbg_yaw_toward(float dx, float dz);

/* ---- A body through its owner's eyes ---------------------------------------------------------------------------------------------------------- */

/* A matrix is 16 floats by columns. What is known of it beside them (the bits of Matrix4fc.properties; -1: nothing) decides how it is inverted, and so
 * its last bits. */
typedef struct sbg_matrix {
    float at[16];
    int32_t known;
} sbg_matrix;

#define SBG_FIRST_PERSON_LENS 70.0f /* degrees: the arms keep their size whatever the world's lens is */
typedef struct sbg_first_person sbg_first_person;
SBG_API sbg_first_person* sbg_first_person_create(const sbg_player_graph* graph);
SBG_API void sbg_first_person_destroy(sbg_first_person* view);
typedef struct sbg_first_person_view {
    float projection[16];    /* of the drawn arms */
    float pull[16];          /* toward the eye, where no wall is */
    float eyes[3];           /* at rest, in model space: what the clips were made around */
} sbg_first_person_view;
/* The body at the camera: where its arms really are, from where things leave its hands, and as they are drawn. */
SBG_API int32_t sbg_first_person_update(sbg_first_person* view, const sbg_body* body, const sbg_matrix* camera, const float projection[16], float* true_skin,
                                        float* true_world, float* drawn_skin, float* drawn_world);
/* Only as it is drawn, for a body that is placed by `base`. */
SBG_API int32_t sbg_first_person_compose(sbg_first_person* view, const sbg_body* body, const sbg_matrix* base, const float camera[16],
                                         const float projection[16], float* skin, float* world);
SBG_API int32_t sbg_first_person_get(const sbg_first_person* view, sbg_first_person_view* out);
/* Where a camera sits, of a body in a pose, without what walking shakes. */
SBG_API int32_t sbg_first_person_camera(sbg_first_person* view, const float* skin, const float* world, const sbg_matrix* base, float seconds, float out[3]);
/* Projects what is near the true hands to where they are drawn. */
SBG_API int32_t sbg_first_person_to_drawn(const sbg_first_person* view, const sbg_matrix* camera, float out[16]);
SBG_API int32_t sbg_first_person_shown(const sbg_first_person* view, float* out, int32_t cap); /* 1 for a joint that is drawn; returns how many there are */

/* ---- What a body wears ------------------------------------------------------------------------------------------------------------------------ */

enum { SBG_SHOWS_NOTHING = 0, SBG_SHOWS_FIGURE = 1, SBG_SHOWS_ITEM = 2 };

typedef struct sbg_mount_point {
    const char* name;
    float at[16];            /* in the item's space */
} sbg_mount_point;
/* Something on a socket: item = socket * offset * attach^-1. */
typedef struct sbg_mount {
    const char* name;        /* one of each, whatever the case: a slot of a look, a socket, "held" */
    const char* socket;
    const char* look;        /* of the figure, or the state of the item; or NULL */
    const sbg_figure* figure;
    const float* offset;     /* on the socket, or NULL */
    const float* attach;     /* where the item is held or worn, in its space, or NULL: its origin */
    const sbg_mount_point* points; /* of the item, by name: a torch's flame */
    int64_t number;          /* given by sbg_worn_hang; another one is another mount */
    int32_t point_count;
    int32_t shows;           /* SBG_SHOWS_*; NOTHING is for what is drawn by somebody else */
    int32_t item;
    int32_t reserved;
} sbg_mount;
/* A skinned model that moves with the wearer's own bones. */
typedef struct sbg_garment {
    const char* name;
    const sbg_figure* figure;
    const char* look;
    const char* const* hides; /* vertex groups of the body it covers, which are not drawn while it is worn */
    int64_t number;
    int32_t hide_count;
    int32_t reserved;
} sbg_garment;
/* All of it at one time, in the order it was put on. It never changes. */
typedef struct sbg_outfit {
    const sbg_mount* mounts;
    const sbg_garment* garments;
    const char* const* hidden; /* what the garments hide, each once */
    int32_t mount_count;
    int32_t garment_count;
    int32_t hidden_count;
    int32_t version;
    int32_t garments_version; /* the version in which garments changed last */
    int32_t reserved;
} sbg_outfit;

/* One body's. Any thread may change it; one at a time resolves it. */
typedef struct sbg_worn sbg_worn;
SBG_API sbg_worn* sbg_worn_create(void);
SBG_API void sbg_worn_destroy(sbg_worn* worn);
SBG_API int32_t sbg_worn_version(const sbg_worn* worn); /* moves on with every change */
SBG_API const sbg_outfit* sbg_worn_now(const sbg_worn* worn); /* the caller's (sbg_outfit_drop) */
SBG_API void sbg_outfit_drop(const sbg_outfit* outfit);

/* Takes the place of the one of its name. Returns its number. */
SBG_API int64_t sbg_worn_hang(sbg_worn* worn, const sbg_mount* mount);
SBG_API int64_t sbg_worn_put_on(sbg_worn* worn, const sbg_garment* garment);
/* 1 when there was one, 0 when not. */
SBG_API int32_t sbg_worn_unhang(sbg_worn* worn, const char* name);
SBG_API int32_t sbg_worn_take_off(sbg_worn* worn, const char* name);
SBG_API int32_t sbg_worn_clear(sbg_worn* worn);

/* The figure at a path, by its own point "mount" if it has one. What had the name is gone, also when `path` or `socket` is NULL or it does not load. */
SBG_API int32_t sbg_worn_wear(sbg_worn* worn, sbg_content* content, const char* name, const char* socket, const char* path, const char* look);
SBG_API int32_t sbg_worn_dress(sbg_worn* worn, sbg_content* content, const char* name, const char* path, const char* look, const char* const* hides,
                               int32_t hide_count);
/* A whole look that misses nothing (sbg_look_fill): every slot of the catalogue. What else hangs there stays. */
SBG_API int32_t sbg_worn_look(sbg_worn* worn, sbg_content* content, const sbg_cosmetics* cosmetics, const sbg_look_row* rows, int32_t count);
/* After a reload: what is made of a file that changed is the new one from now on. */
SBG_API int32_t sbg_worn_renew(sbg_worn* worn, sbg_content* content);
/* The vertex group of the skin under a garment, a text result; SBG_NONE for no name. */
SBG_API int32_t sbg_covered_group(const char* garment, char* out, int32_t cap);
/* Where the default socket point of a figure is: 1 and the matrix, or 0 when it is worn by its origin. */
SBG_API int32_t sbg_figure_mount_point(const sbg_figure* figure, const char* look, float out[16]);

typedef struct sbg_hung {
    const float* frames;     /* 16 floats for each mount; only where `valid` is */
    const float* points;     /* and for each point, mount by mount */
    const uint8_t* valid;
    const int32_t* first_point; /* of each mount, and one more: how many there are */
    int32_t mounts;
    int32_t point_count;
} sbg_hung;
/* Where everything of `outfit` is on a body posed into `skin`, by its sockets (cr_sockets, the same ones until it changes). `pre` is the base of the body
 * when the pose lacks it, `root` that of sockets on no joint; NULL as in cenda/socket.h. What `out` points to stays until the next call. */
SBG_API int32_t sbg_worn_resolve(sbg_worn* worn, const sbg_outfit* outfit, const void* sockets, const float* skin, int32_t joints, const float* pre,
                                 const float* root, sbg_hung* out);

#ifdef __cplusplus
}
#endif
