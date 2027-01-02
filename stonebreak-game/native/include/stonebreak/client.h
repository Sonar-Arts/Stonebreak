/* A client's land (#482): takes in what the server sends of cubes and blocks, and says what the client has to send for it. One for a session, over
 * the client's world (sbg_world) and its stream, which gets every cube from here.
 *
 * Cubes wait in a queue and are put into the world a few at a time. A change of a block whose cube is still on its way waits for it: before it, it
 * would be lost. What to send comes as plain numbers; who calls makes packets of them.
 *
 * THREADS. All of it belongs to the thread that owns the world, but sbg_client_land_heard with SBG_CUBE_PREDICTED, which any thread may say. */
#pragma once

#include "stonebreak/world.h"

#ifdef __cplusplus
extern "C" {
#endif

typedef struct sbg_client_land sbg_client_land;

enum { SBG_CLIENT_LAND_MOST = 1024 }; /* cubes in one packet */

enum { /* sbg_client_land_packet.kind */
    SBG_CLIENT_LAND_REQUEST = 0,  /* the client wants these cubes */
    SBG_CLIENT_LAND_UNLOADED = 1, /* ... and has let go of these */
    SBG_CLIENT_LAND_ACK = 2,
    SBG_CLIENT_LAND_HASHES = 3    /* checksums of cubes it has, for the server to compare */
};

typedef struct sbg_client_land_packet {
    int32_t kind;
    int32_t count;
    const int64_t* cubes;    /* count x (cx, cy, cz) */
    const int32_t* hashes;   /* one for each, or NULL */
    int32_t processed;       /* SBG_CLIENT_LAND_ACK: so many cubes since the last one that was sent */
    int32_t processed_kib;
    float per_tick;          /* ... and so many the client can take in a tick of the server */
    int32_t reserved;
} sbg_client_land_packet;

typedef struct sbg_client_land_host {
    void* user;
    int64_t (*nanos)(void* user);                                /* NULL: a clock of its own. Only work and waiting are measured */
    int32_t (*send)(void* user, const sbg_client_land_packet* packet);  /* 1; 0: it could not be sent; SBG_ERROR: give up */
    /* The world has this state now, as the server said: for whoever shows what a furnace or a chest holds. */
    int32_t (*state)(void* user, int64_t x, int64_t y, int64_t z, const char* state, int32_t ack);
} sbg_client_land_host;

SBG_API sbg_client_land* sbg_client_land_create(const sbg_client_land_host* host);
SBG_API void sbg_client_land_destroy(sbg_client_land* land);
/* The world that everything goes into from now on; NULL: none. What was known of the one before is forgotten, what waits in the queue is not. */
SBG_API int32_t sbg_client_land_bind(sbg_client_land* land, sbg_world* world);
SBG_API int32_t sbg_client_land_reset(sbg_client_land* land); /* the session is over: as new, without a world */

/* ---- From the server, in the order it came. Everything is copied. */
SBG_API int32_t sbg_client_land_column(sbg_client_land* land, int64_t cx, int64_t cz, const void* bytes, int64_t size);
/* `states`: a text with its zero for each cell, one after the other. */
SBG_API int32_t sbg_client_land_cube(sbg_client_land* land, int64_t cx, int64_t cy, int64_t cz, const void* bytes, int64_t size, const int32_t* cells,
                                     const char* states, int32_t count);
/* Names of the numbers from `first` on (sbg_states), one after the other with a zero after each. */
SBG_API int32_t sbg_client_land_names(sbg_client_land* land, int32_t first, const char* names, int32_t count);

/* Changes go into `world` at once, or into the bound one as soon as their cube is there. NULL: there is none yet, and they are lost unless they
 * wait for a cube. */
SBG_API int32_t sbg_client_land_block(sbg_client_land* land, sbg_world* world, int64_t x, int64_t y, int64_t z, int32_t block);
SBG_API int32_t sbg_client_land_state(sbg_client_land* land, sbg_world* world, int64_t x, int64_t y, int64_t z, const char* state, int32_t ack);
enum { /* what the numbers of a section are */
    SBG_CLIENT_LAND_BLOCKS = 0,
    SBG_CLIENT_LAND_SNOW = 1,  /* layers; 0: none are counted */
    SBG_CLIENT_LAND_WATER = 2
};
/* Of a section of 16 x 16 x 16 blocks: (place << 16 | number), place = x << 8 | y << 4 | z within it. */
SBG_API int32_t sbg_client_land_section(sbg_client_land* land, sbg_world* world, int32_t what, int64_t sx, int64_t sy, int64_t sz, const int32_t* packed, int32_t count);

/* ---- From the bound world: what its host heard (sbg_world_host.cube). Others than INSTALLED, GONE and PREDICTED mean nothing here. */
SBG_API int32_t sbg_client_land_heard(sbg_client_land* land, int32_t what, int64_t cx, int64_t cy, int64_t cz);

/* ---- By itself. */
/* Every frame: puts cubes into the world for so many nanoseconds. */
SBG_API int32_t sbg_client_land_pump(sbg_client_land* land, int64_t budget);
/* Where somebody looks from and how far along the ground, in blocks: the centres the stream has. */
typedef struct sbg_viewer {
    int64_t x, z;
    int32_t radius;
    int32_t reserved;
} sbg_viewer;
/* 20 times a second: says what is to be sent. `stream`: the world's cv_stream*, or NULL. */
SBG_API int32_t sbg_client_land_tick(sbg_client_land* land, void* stream, const sbg_viewer* viewers, int32_t count);
/* Checksums of the next `most` cubes of a world, of all when that is negative. Returns how many went out. */
SBG_API int32_t sbg_client_land_audit(sbg_client_land* land, sbg_world* world, int32_t most);

typedef struct sbg_client_land_values {
    int64_t installed;         /* cubes, in this session */
    int64_t records_recovered; /* of columns whose cubes had come without */
    int32_t queued;            /* columns and cubes */
    int32_t records_wanted;
    float per_tick;            /* what the client can take, by what it took so far */
    int32_t reserved;
} sbg_client_land_values;
SBG_API int32_t sbg_client_land_get(const sbg_client_land* land, sbg_client_land_values* out);
SBG_API int32_t sbg_client_land_pending(const sbg_client_land* land, int64_t cx, int64_t cy, int64_t cz); /* 1: this cube is on its way into the world */

/* CRC-32C, by which client and server compare cubes. */
SBG_API uint32_t sbg_cube_checksum(const void* bytes, int64_t size);

#ifdef __cplusplus
}
#endif
