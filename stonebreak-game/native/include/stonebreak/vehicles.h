/* Who sits where (#481): the seats of anything that carries others, the dinghy, and the player of this machine in a seat.
 *
 * A VEHICLE is an entity with seats. The dinghy is one from the start (sbg_boat_create). A script's creature becomes one with sbg_vehicle_make; where
 * its seats are it says when somebody sits in one (sbg_entity_host.seat), everything else is here. One that holds its riders against their will is a
 * captor: they hang from the seat instead of sitting on it, and nobody gets in or out by himself.
 *
 * THE TICK of a list of entities carries everybody to his seat after all of them have moved (sbg_entities_tick). On a server a creature that bumps into
 * a boat climbs in before that; on a client whoever the server names takes his seat (sbg_vehicle_name_set).
 *
 * PLAYERS on a server are no entities: a boat knows them by their numbers. A client shows the others as figures (sbg_entity_state.player); its own player
 * is a sbg_rider.
 *
 * THREADS. Everything is for the thread that ticks the world. */
#pragma once

#include "stonebreak/living.h"

#ifdef __cplusplus
extern "C" {
#endif

#define SBG_SIT_DROP 0.28f       /* a player who sits has his feet so far under the seat: on the dinghy's floor */
#define SBG_CAPTIVE_RANGE 32.0   /* farther from his captor than this something else has moved a player away: he is free */

/* ---- Seats -------------------------------------------------------------------------------------------------------------------------------- */

/* Gives an entity `count` seats. Once, before anybody sits in it. */
SBG_API int32_t sbg_vehicle_make(sbg_entity* entity, int32_t count, int32_t captor);

/* Seats an entity, whoever was there; NULL or a seat below 0: it stands up where it is. It holds on to its vehicle until then. */
SBG_API int32_t sbg_vehicle_sit(sbg_entity* rider, sbg_entity* vehicle, int32_t seat);
/* The `who` of what carries it, or SBG_NONE. */
SBG_API int64_t sbg_vehicle_of(const sbg_entity* rider);
/* Where a seat is now: what sits on it touches that point. */
SBG_API int32_t sbg_vehicle_seat(const sbg_entity* vehicle, int32_t seat, sbg_seat* out);
/* How far over the seat a player's feet are, in this vehicle. */
SBG_API float sbg_vehicle_player_offset(const sbg_entity* vehicle);
/* 1 when a player at that place is not held by this captor any more (SBG_CAPTIVE_RANGE). */
SBG_API int32_t sbg_vehicle_beyond(const sbg_entity* captor, double x, double y, double z);

/* Who the server says is in a seat: "p7" a player, "e31" an entity by its number on the wire, anything else nobody. A client's own copy only. */
SBG_API int32_t sbg_vehicle_name_set(sbg_entity* vehicle, int32_t seat, const char* name);
SBG_API int32_t sbg_vehicle_name(const sbg_entity* vehicle, int32_t seat, char* out, int32_t cap);
enum { SBG_SEAT_EMPTY = 0, SBG_SEAT_PLAYER = 1, SBG_SEAT_ENTITY = 2 };
SBG_API int32_t sbg_seat_name_write(int32_t kind, int32_t number, char* out, int32_t cap);
/* The number in a name of that kind, or -1. */
SBG_API int32_t sbg_seat_name_read(const char* name, int32_t kind);

/* What the tick does about seats, for entities in no list: of a server, and of a client whose own player is `me`. */
SBG_API int32_t sbg_vehicles_serve(sbg_entity* const* all, int32_t count);
SBG_API int32_t sbg_vehicles_follow(sbg_entity* const* all, int32_t count, int32_t me);

/* ---- Oars --------------------------------------------------------------------------------------------------------------------------------- */

/* How hard an oar pulls is -1 .. 1, less than 0 backs water. The boat turns away from the oar that pulls harder. */
SBG_API float sbg_oar(float pull); /* within its limits; what is no number is 0 */
/* SBG_KEY_FORWARD .. _RIGHT (stonebreak/player.h) to left and right. */
SBG_API void sbg_oars_of_keys(int32_t keys, float out[2]);
SBG_API float sbg_oars_thrust(float left, float right);
SBG_API float sbg_oars_turn(float left, float right); /* to the right */
/* On the wire: in half steps. */
SBG_API int32_t sbg_oar_steps(float pull);
SBG_API float sbg_oar_of_steps(int32_t steps);

/* Both oars as they are seen to row; zeros: at rest. Left is 0, right is 1. */
typedef struct sbg_stroke {
    float phase[2];   /* radians: 0 at the bow, the blade in the water until pi */
    float amount[2];  /* 0 .. 1 of the whole swing: it fades in and out */
} sbg_stroke;
SBG_API void sbg_stroke_step(sbg_stroke* stroke, float left, float right, float seconds);
/* Degrees about x, y and z from how the model has the oar: 1, or 0 when it rests. */
SBG_API int32_t sbg_stroke_turn(const sbg_stroke* stroke, int32_t oar, float out[3]);

/* ---- The dinghy --------------------------------------------------------------------------------------------------------------------------- */

enum { SBG_BOAT_ROWER = 0, SBG_BOAT_STERN = 1, SBG_BOAT_SEATS = 2 };
#define SBG_BOAT_HITS 3             /* so many break it */
#define SBG_BOAT_MOST_POWER 2.0f

typedef struct sbg_boat {
    float left, right;        /* its oars */
    float speed;              /* on a server: along the water, blocks a second, whoever moves it */
    float since_hit;
    int32_t hits;
    int32_t player[SBG_BOAT_SEATS]; /* on a server: who sits there, -1 for no player */
    int32_t rowed_here;       /* a client's copy which its own player moves */
    sbg_stroke stroke;
} sbg_boat;

/* `yaw`: degrees, its bow is -Z at 0. The description's type is SBG_DINGHY's in any case. */
SBG_API sbg_entity* sbg_boat_create(const sbg_entity_desc* desc, float yaw);
/* In the entity, as sbg_entity_values. NULL when it is no boat. */
SBG_API sbg_boat* sbg_boat_values(sbg_entity* boat);

/* One step with these oars: water carries it and its current takes it along, land stops it. Its tick does that when no player has the oars. */
SBG_API int32_t sbg_boat_row(sbg_entity* boat, float left, float right, float power, float seconds);
/* How hard somebody of that strength rows: 1 at 10. */
SBG_API float sbg_boat_power(int32_t strength);
/* Where the player who rows it says it is. */
SBG_API int32_t sbg_boat_moved(sbg_entity* boat, double x, double y, double z, float yaw, float left, float right);
/* A client's copy, once a frame: its oars. */
SBG_API int32_t sbg_boat_show(sbg_entity* boat, float seconds);

/* A player gets in, at the oars if they are free: his seat, SBG_NONE when it is full. */
SBG_API int32_t sbg_boat_board(sbg_entity* boat, int32_t player);
SBG_API int32_t sbg_boat_leave(sbg_entity* boat, int32_t player);
/* A creature gets in, which only sits in the stern: 1, or 0 when there is no room or it sits somewhere. */
SBG_API int32_t sbg_boat_take(sbg_entity* boat, sbg_entity* creature);
SBG_API int32_t sbg_boat_empty(sbg_entity* boat); /* all get out */
SBG_API int32_t sbg_boat_free(const sbg_entity* boat, int32_t seat);
SBG_API int32_t sbg_boat_seat_of(const sbg_entity* boat, int32_t player); /* or SBG_NONE */

/* Somebody hits it: 1 when that broke it. Two hits within a quarter of a second are one. */
SBG_API int32_t sbg_boat_hit(sbg_entity* boat);
SBG_API int32_t sbg_boat_hits_set(sbg_entity* boat, int32_t hits); /* from a save; that does not break it */

/* "2,1;p7;e31": its oars and who sits in it, as clients are told. */
SBG_API int32_t sbg_boat_text(const sbg_entity* boat, char* out, int32_t cap);
SBG_API int32_t sbg_boat_read(sbg_entity* boat, const char* text);

/* How far along a ray its hull is, in lengths of the direction; FLT_MAX when it misses. */
SBG_API float sbg_boat_cross(const sbg_entity* boat, const double from[3], const float direction[3]);
/* The nearest boat nearer than `most`: its `who`, and how far; or SBG_NONE. */
SBG_API int64_t sbg_boats_cross(sbg_entities* all, const double from[3], const float direction[3], float most, float* at);
/* Where a boat comes to that is put on this block: 1, or 0 when there is no room. On water it floats. */
SBG_API int32_t sbg_boats_spot(sbg_entities* all, int64_t x, int64_t y, int64_t z, double out[3]);

/* ---- The player of this machine ------------------------------------------------------------------------------------------------------------ */

/* A client asks the server for a seat and sits down when that names him. At the oars he moves the boat himself and reports it. A captor asks nobody. */
typedef struct sbg_rider sbg_rider;
SBG_API sbg_rider* sbg_rider_create(void);
SBG_API void sbg_rider_destroy(sbg_rider* rider);

enum { /* what has to be done about the player and told the server, in this order */
    SBG_RIDER_SEIZED = 1,    /* a captor has him from now on */
    SBG_RIDER_DROPPED = 2,   /* it let him go: he falls from where he is */
    SBG_RIDER_ASKS = 4,      /* for a seat in `vehicle` */
    SBG_RIDER_LEAVES = 8,    /* tell the server that he got out of `vehicle` */
    SBG_RIDER_STANDS = 16,   /* he stands at `at` now, beside the boat */
    SBG_RIDER_WAITS = 32,    /* he stays where he is: his boat of before has to come first */
    SBG_RIDER_SITS = 64,     /* his feet are at `at`: in a boat, on its floor */
    SBG_RIDER_HANGS = 128,   /* ... or under a captor */
    SBG_RIDER_REPORTS = 256  /* tell the server where the boat is that he rows */
};
typedef struct sbg_riding {
    double at[3];
    double boat[3];
    float boat_yaw;
    int32_t left, right; /* the oars' steps */
    int32_t vehicle;     /* its number on the wire */
    int32_t did;         /* SBG_RIDER_*; any of SBG_RIDER_CARRIED: he does not move himself */
    int32_t reserved;
} sbg_riding;
enum { SBG_RIDER_CARRIED = SBG_RIDER_WAITS | SBG_RIDER_SITS | SBG_RIDER_HANGS };

typedef struct sbg_rider_now {
    int32_t me;        /* his number, -1 for none */
    int32_t dead;
    int32_t strength;
} sbg_rider_now;
/* Once a frame, before he moves by himself. `all` may be NULL. */
SBG_API int32_t sbg_rider_step(sbg_rider* rider, sbg_entities* all, const sbg_rider_now* now, float seconds, sbg_riding* out);
/* The same among entities in no list. */
SBG_API int32_t sbg_rider_step_among(sbg_rider* rider, sbg_entity* const* all, int32_t count, const sbg_rider_now* now, float seconds, sbg_riding* out);

SBG_API void sbg_rider_keys(sbg_rider* rider, int32_t keys); /* SBG_KEY_FORWARD .. _RIGHT, until the next */
/* He wants into that boat: its number to ask the server with, or SBG_NONE when he cannot now. */
SBG_API int32_t sbg_rider_ask(sbg_rider* rider, sbg_entity* boat);
/* He gets out of his boat: SBG_RIDER_LEAVES and _STANDS, or nothing when he is in none. */
SBG_API int32_t sbg_rider_leave(sbg_rider* rider, sbg_riding* out);
/* He was saved in a boat which was there; NULL: he was not. */
SBG_API void sbg_rider_resume(sbg_rider* rider, const double at[3]);
/* He is out of a captor's hold before the server says so: he died, or was moved there. 1 when that freed him: then it is as SBG_RIDER_DROPPED. */
SBG_API int32_t sbg_rider_escape(sbg_rider* rider);
SBG_API int32_t sbg_rider_moved(sbg_rider* rider, double x, double y, double z);

/* The `who` of his boat, and of what holds him; SBG_NONE. */
SBG_API int64_t sbg_rider_boat(const sbg_rider* rider);
SBG_API int64_t sbg_rider_captor(const sbg_rider* rider);
SBG_API int32_t sbg_rider_seat(const sbg_rider* rider);

#ifdef __cplusplus
}
#endif
