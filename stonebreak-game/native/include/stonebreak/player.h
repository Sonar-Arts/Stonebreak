/* The player's own body (#481): how it moves, looks, aims, breaks and places blocks, falls and sleeps.
 *
 * VALUES. A body, a camera, what a ray met and a break in progress are plain structs which belong to whoever has the player; all zeros is a new one
 * (a camera: sbg_camera_reset). They may be read and written between calls, and what is written there counts at once.
 *
 * THE WORLD comes with each call that needs it: `cells` are the blocks (stonebreak/blocks.h; sbg_world_cells for a world's) and `physics` is its
 * cp_world*, in which the caller has the boxes of doors and torches up to date. Without one (NULL) nothing is in the way.
 *
 * TIME is the caller's: `dt` is the frame in seconds, `time` the seconds since the game began.
 *
 * THREADS. A call is for the thread that owns the world. */
#pragma once

#include "stonebreak/blocks.h"
#include "stonebreak/content.h"
#include "stonebreak/world.h"

#ifdef __cplusplus
extern "C" {
#endif

/* ---- Numbers ----------------------------------------------------------------------------------------------------------------------------- */

#define SBG_PLAYER_HEIGHT 1.8f /* of the box that collides; its eyes are its figure's */
#define SBG_PLAYER_WIDTH 0.6f
#define SBG_PLAYER_STEP 0.5f         /* what it climbs without a jump, */
#define SBG_PLAYER_PARTIAL_STEP 1.0f /* and of snow */

#define SBG_MOVE_SPEED 20.0f /* accelerations: the friction below makes speeds of them */
#define SBG_SWIM_SPEED 13.0f
#define SBG_FLY_SPEED 50.0f
#define SBG_FLY_VERTICAL_SPEED 15.0f
#define SBG_SPRINT_FACTOR 1.5f
#define SBG_JUMP_SPEED 8.5f
#define SBG_GRAVITY 35.0f

#define SBG_WATER_GRAVITY 4.0f
#define SBG_WATER_BUOYANCY 25.0f /* while the jump key is held */
#define SBG_WATER_JUMP_BOOST 5.0f
#define SBG_WATER_SINK 20.0f
#define SBG_WATER_DRIFT_SPEED 0.8f /* up, without a key */
#define SBG_WATER_DRIFT 3.0f
#define SBG_WATER_DRAG 6.5f /* along; more than on the ground (5) and in the air (2.5) */
#define SBG_WATER_VERTICAL_DRAG 1.6f
#define SBG_WATER_BOB_DEPTH 0.3f /* it bobs when less of it than this is under */
#define SBG_WATER_BOB_SPEED 2.2f
#define SBG_WATER_BOB 0.35f
#define SBG_CURRENT_LIMIT 3.0f /* in a current this strong there is the least control left: */
#define SBG_LEAST_SWIM_CONTROL 0.35f

#define SBG_WATER_EXIT_SECONDS 0.5f /* after it left the water nothing of its rise stays */
#define SBG_JUMP_GRACE_SECONDS 0.2f /* after a jump its rise is its own */
#define SBG_DOUBLE_TAP_SECONDS 0.3f

#define SBG_REACH 5.0f
#define SBG_AIM_DISTANCE 64.0f /* a shot into the open sky goes where the crosshair is this far out */
#define SBG_FREE_FALL 4.0f     /* blocks without harm; then a quarter of a heart for each */
#define SBG_CACTUS_SECONDS 0.5f
#define SBG_CACTUS_DAMAGE 0.5f
#define SBG_BREAK_SOUND_SECONDS 0.25f
#define SBG_NIGHT_GRACE_SECONDS 3.0f /* in which the new day may come after it got up */

/* ---- The camera -------------------------------------------------------------------------------------------------------------------------- */

typedef struct sbg_view {
    double x, y, z;
    float front[3];
    float up[3];
    float right[3];
    int32_t reserved;
} sbg_view;

typedef struct sbg_camera {
    sbg_view own;     /* the player's */
    sbg_view scene;   /* somebody else's shot; it counts while `cinematic` is 1, and then the player's stays as it is */
    float yaw;        /* degrees: 0 is +X, 90 is +Z */
    float pitch;      /* up is positive */
    float shake[3];   /* yaw pitch roll: of the picture, not of the aim */
    int32_t cinematic;
} sbg_camera;

/* Looks along -Z again, without a shake. Where it is, and a shot, stay. */
SBG_API void sbg_camera_reset(sbg_camera* camera);
/* By the mouse, in degrees; not during a shot. */
SBG_API void sbg_camera_turn(sbg_camera* camera, float yaw, float pitch);
SBG_API void sbg_camera_look(sbg_camera* camera, float yaw, float pitch);
/* What is no number counts as 0. */
SBG_API void sbg_camera_shake(sbg_camera* camera, float yaw, float pitch, float roll);
/* A shot from a point at a target, rolled by degrees. Two points in one place keep the last direction. */
SBG_API void sbg_camera_shoot(sbg_camera* camera, const double eye[3], const double target[3], float roll);
/* The view matrix, by columns, for an eye in the space that is drawn in. `shaken`: with the shake, which a shot never has. */
SBG_API void sbg_camera_matrix(const sbg_camera* camera, const float eye[3], int32_t shaken, float out[16]);

/* ---- Keys -------------------------------------------------------------------------------------------------------------------------------- */

enum {
    SBG_KEY_FORWARD = 1, SBG_KEY_BACKWARD = 2, SBG_KEY_LEFT = 4, SBG_KEY_RIGHT = 8, SBG_KEY_JUMP = 16,
    SBG_KEY_FAST = 32,   /* as it is pressed; flying goes by it */
    SBG_KEY_DOWN = 64,
    SBG_KEY_SPRINT = 128 /* it does sprint: it may, and can */
};

/* Where the keys lead to on the level: of length 1, or 0 when nothing is held or they cancel out. */
SBG_API void sbg_camera_heading(const sbg_camera* camera, int32_t keys, float out[3]);

/* ---- The body ---------------------------------------------------------------------------------------------------------------------------- */

typedef struct sbg_player {
    double x, y, z; /* the middle of its feet */
    double fall_from; /* the height a fall is measured from */
    float vx, vy, vz; /* blocks a second */
    int32_t on_ground;
    int32_t falling;

    int32_t in_water;      /* any of it */
    int32_t was_in_water;  /* ... in the frame before */
    int32_t entered_water; /* in this frame */
    float splash;          /* how fast it fell in, then */
    float since_water;     /* seconds since it came out, as long as they matter */
    float submersion;      /* 0 .. 1 of its height */
    float current;         /* how strong the current it is in */

    int32_t can_fly;
    int32_t flying;
    float tapped_at; /* the jump key, for a double tap */
    int32_t jump_held;
    float jumped_at;
    int32_t can_double_jump;
    int32_t double_jumped;

    int32_t spectating; /* through everything */
    int32_t could_fly;  /* before that */
    int32_t was_flying;

    float travelled;     /* along the ground, in the last move */
    uint32_t contacts;   /* CP_CONTACT_* of it */
    float cactus_time;
    int32_t reserved;
} sbg_player;

enum { /* what a frame does to the body, in this order */
    SBG_STEP_WATER = 1,   /* looks what it is in: in_water .. submersion */
    SBG_STEP_SETTLE = 2,  /* takes the rise away that is no jump's */
    SBG_STEP_CURRENT = 4,
    SBG_STEP_GRAVITY = 8,
    SBG_STEP_MOVE = 16,   /* through the world: along walls, up steps, onto ledges in a jump */
    SBG_STEP_SLOW = 32,
    SBG_STEP_ALL = 63
};
/* `content` is needed where there are cells. */
SBG_API int32_t sbg_player_step(sbg_player* player, sbg_content* content, const sbg_cells* cells, void* physics, int32_t parts, float dt, float time);
/* What the keys do to its speed. `factor` is what slows or speeds it up. */
SBG_API void sbg_player_press(sbg_player* player, const sbg_camera* camera, int32_t keys, float factor, float dt, float time);

/* Parts of that by themselves. The jump key is held or not: a jump, a second one in the air, a stroke in water. */
SBG_API void sbg_player_jump(sbg_player* player, int32_t held, int32_t flying, float dt, float time);
/* The jump key was pressed: the second of two in a short time begins or ends a flight, and then it is 1. */
SBG_API int32_t sbg_player_tap(sbg_player* player, float time);

/* Whether it may fly; when it does and may not any more it stops, and keeps no more speed than a walk has. */
SBG_API void sbg_player_let_fly(sbg_player* player, int32_t may);
SBG_API void sbg_player_climb(sbg_player* player, int32_t down, int32_t fast); /* in a flight */
SBG_API void sbg_player_spectate(sbg_player* player, int32_t on); /* 1 begins, 0 ends; flying is then what it was */
/* To another place: at rest, in no fall. */
SBG_API void sbg_player_put(sbg_player* player, double x, double y, double z);

enum { SBG_FORGET_WATER = 1, SBG_FORGET_FLIGHT = 2, SBG_FORGET_JUMP = 4, SBG_FORGET_MOTION = 8 /* stands still in the air, in no fall */ };
SBG_API void sbg_player_forget(sbg_player* player, int32_t what);

/* 1 when its eyes, so high over its feet, are in water. */
SBG_API int32_t sbg_player_eyes_wet(const sbg_player* player, sbg_content* content, const sbg_cells* cells, float eye_height);
/* 1 when something solid is where it is. */
SBG_API int32_t sbg_player_stuck(const sbg_player* player, void* physics);
/* Along the ground. */
SBG_API float sbg_player_speed(const sbg_player* player);
/* Puts the camera at its eyes, or behind them and as near as the land wants it. `drop`: how much lower the eyes are (in a boat). */
SBG_API int32_t sbg_player_see(const sbg_player* player, sbg_camera* camera, void* physics, float eye_height, float drop, int32_t from_behind);

/* After each frame: the harm of a landing, 0 for none. `safe`: falls do not count (a flight, somebody carries it). `spared`: nothing counts now. */
SBG_API float sbg_player_land(sbg_player* player, int32_t safe, int32_t spared);
/* So much longer beside a cactus or not: 1 when it stings. */
SBG_API int32_t sbg_player_sting(sbg_player* player, sbg_content* content, const sbg_cells* cells, float dt);
/* 1 when a body with this box (min x y z, max x y z) touches a cactus. */
SBG_API int32_t sbg_touches_cactus(sbg_content* content, const sbg_cells* cells, const double box[6]);

/* A night slept through: in bed, and then up on a later day. */
typedef struct sbg_night {
    int64_t day;  /* it lay down on, + 1; 0: it did not */
    float since;  /* seconds since it got up */
    int32_t up;
} sbg_night;
/* Once a frame. 1 when it slept through, once. The new day may come a little after it got up. */
SBG_API int32_t sbg_night_step(sbg_night* night, int32_t asleep, int64_t today, float dt);

/* ---- Rays -------------------------------------------------------------------------------------------------------------------------------- */

enum { /* what a ray stops at */
    SBG_RAY_PICK = 0,   /* blocks to aim at; a door and a torch by their models */
    SBG_RAY_BUCKET = 1, /* these, and water */
    SBG_RAY_SIGHT = 2,  /* what one cannot see through; leaves too */
    SBG_RAY_SHOT = 3    /* the same, without the plants a shot goes through */
};

typedef struct sbg_ray_hit {
    int32_t kind;      /* CP_HIT_*; 0: nothing */
    int32_t face;      /* CP_FACE_*, of what was hit; -1: it began inside */
    int32_t aimed;     /* 1: `block` is the block that is aimed at, for a model the one it belongs to */
    int32_t block[3];
    int64_t cell[3];
    double distance;
    double at[3];
} sbg_ray_hit;

/* 1 when it hit anything. */
SBG_API int32_t sbg_ray_cast(void* physics, const double from[3], const float direction[3], float most, int32_t what, sbg_ray_hit* out);
/* How far it goes, FLT_MAX when nothing stops it. `through_leaves`: leaves do not, up to 64 of them. Only then `content` and `cells` are needed. */
SBG_API float sbg_ray_length(sbg_content* content, const sbg_cells* cells, void* physics, const double from[3], const float direction[3], float most,
                             int32_t what, int32_t through_leaves);
/* The cell in front of the face that was hit: 1, or 0 when it hit no face of a block. */
SBG_API int32_t sbg_ray_beside(const sbg_ray_hit* hit, int32_t out[3]);
/* Where something has to fly from a point so that it gets to what the crosshair is on. */
SBG_API void sbg_ray_aim(const sbg_camera* camera, void* physics, const double from[3], float out[3]);
/* Where a shot begins that comes out of `tip` (NULL: the eye): at the eye when something is between them. */
SBG_API void sbg_ray_muzzle(void* physics, const double eye[3], const double* tip, double out[3]);

/* The number by which the box of a door or a torch in a cp_world says whose it is: never 0, which is a box of no block. x to 16 million, y to 2000, z
 * to 33 million from the middle; and back. */
SBG_API int64_t sbg_box_owner(int32_t x, int32_t y, int32_t z);
SBG_API void sbg_box_block(int64_t owner, int32_t out[3]);

/* ---- Breaking ---------------------------------------------------------------------------------------------------------------------------- */

typedef struct sbg_break {
    int32_t active;
    int32_t at[3];
    int32_t high; /* of two different halves in the cell the high one */
    int32_t block;
    float progress; /* 0 .. 1 */
    float time;
    float sound_time;
    int32_t held;
} sbg_break;

enum {
    SBG_BREAK_BEGAN = 1,  /* of this cell, and it takes a while */
    SBG_BREAK_STRIKE = 2, /* the arm swings at it */
    SBG_BREAK_SOUND = 4,
    SBG_BREAK_DONE = 8    /* `block` is broken; then clear it */
};
/* The button is held: once a frame while it is. `hit` is what the player aims at with SBG_RAY_PICK, NULL: nothing. Returns SBG_BREAK_*. */
SBG_API int32_t sbg_break_hold(sbg_break* now, sbg_content* content, const sbg_cells* cells, const sbg_ray_hit* hit);
/* Once a frame, before that; `tool` is what is in the hand (0: nothing). A break that nobody holds any more, or that is not aimed at, is off. */
SBG_API int32_t sbg_break_step(sbg_break* now, sbg_content* content, const sbg_cells* cells, const sbg_ray_hit* hit, int32_t tool, float dt);

/* ---- Placing ----------------------------------------------------------------------------------------------------------------------------- */

typedef struct sbg_placer {
    double feet[3];
    double eye[3];
    float look[3];
    int32_t on_ground;
} sbg_placer;

enum { /* what a click does */
    SBG_PLACE_NOTHING = 0,
    SBG_PLACE_BLOCK = 1,
    SBG_PLACE_HALF = 2,   /* fills the open half of a cell */
    SBG_PLACE_LAYER = 3,  /* one more of snow */
    SBG_PLACE_SNOW = 4,   /* on a cell that is full of it: a block, without a swing */
    SBG_PLACE_SOURCE = 5  /* flowing water becomes a source: the block goes and comes again */
};
typedef struct sbg_placement {
    int32_t what;
    int32_t at[3];
    int32_t block;  /* some items put down another one than they are: a torch, a berry, seeds */
    int32_t layers; /* of SBG_PLACE_LAYER: that there are then */
} sbg_placement;

/* What a click with this item (or block) in the hand on what `hit` says does (SBG_RAY_PICK). `state` gets the text the block is placed with, "" for none; 160 bytes are
 * always enough, and it fails when `cap` is not. Returns `what`. */
SBG_API int32_t sbg_player_place(const sbg_world* world, const sbg_placer* placer, const sbg_ray_hit* hit, int32_t item, sbg_placement* out, char* state,
                          int32_t cap);
/* A bucket (SBG_RAY_BUCKET): what the full one does, BLOCK or SOURCE; and 1 when the empty one takes the water that is aimed at. */
SBG_API int32_t sbg_place_water(const sbg_world* world, const sbg_placer* placer, const sbg_ray_hit* hit, sbg_placement* out);
SBG_API int32_t sbg_place_scoop(const sbg_world* world, const sbg_ray_hit* hit);
/* Whether the block may be there: there is room, it grows there, it does not stand in the player, and something is beside it. */
SBG_API int32_t sbg_place_fits(const sbg_world* world, const sbg_placer* placer, const int32_t at[3], int32_t block);
SBG_API int32_t sbg_block_is_bush_ground(sbg_content* content, int32_t block); /* a blueberry bush grows on it */

/* What a server makes of it: the block is in its cell already, in the place of `before`. */
typedef struct sbg_settled {
    int32_t refused;   /* it cannot be there after all */
    int32_t has_state; /* `state` is its own state */
    int32_t facing;    /* to be set, or SBG_NONE */
    int32_t told;      /* clients have to hear of the state */
} sbg_settled;
/* `proposed` is what the client says (or NULL): it knows how its player stood. Else it goes by where the server has the player. The state is a text
 * result. */
SBG_API int32_t sbg_place_settle(sbg_content* content, const sbg_cells* cells, const int32_t at[3], int32_t block, int32_t before, const char* proposed,
                                 double placer_x, double placer_z, float placer_yaw, sbg_settled* out, char* state, int32_t cap);

#ifdef __cplusplus
}
#endif
