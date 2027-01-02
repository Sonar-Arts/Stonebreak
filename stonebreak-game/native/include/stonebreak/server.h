/* A server without a game around it (#482): one world, and the players who come to it over TCP or from inside this process.
 *
 * It is opened, then sbg_server_tick is called all the time (every few milliseconds: it does the ticks that are due, 20 a second), then it is stopped. What
 * scripts decide it asks of sbg_rules_host (stonebreak/rules.h); without rules it goes on with what it knows itself.
 *
 * THE HOST. A connection from inside this process is the host's own: the world is his, so he is never refused, he may set time, weather and cheats, and what
 * he has is player.json beside the world. Everybody else is saved by name, in players/.
 *
 * THREADS. One thread opens, ticks, asks and closes a server. sbg_server_ask_to_stop, _stopping and _tcp_port are for any thread, the first also for a signal. */
#pragma once

#include "stonebreak/content.h"
#include "stonebreak/rules.h"

#ifdef __cplusplus
extern "C" {
#endif

/* What one connection over TCP may cost. */
typedef struct sbg_server_limits {
    int32_t connections;
    int32_t connections_per_address;
    int64_t hello_millis;            /* until its first packet, which is its handshake */
    int32_t idle_seconds;            /* without a byte */
    int32_t frame_bytes;             /* of one packet, with its length */
    int64_t outbound_bytes;          /* that wait for one who does not read them */
    double packets_per_second;       /* all the time ... */
    double packet_burst;             /* ... and at once; who sends more is thrown out */
    double bytes_per_second;
    double byte_burst;
} sbg_server_limits;

typedef struct sbg_server_options {
    void* user;                      /* of the functions */
    const char* folder;              /* of the world; it is made when it is not there */
    const char* name;                /* of a new world, and what messages call it; NULL: the folder's */
    int64_t seed;                    /* of a new world */
    const int64_t* chance;           /* the seed of everything left to chance, so that a run can be repeated; NULL: another one each time */
    const char* local_name;          /* under which it listens inside this process (mason/net.h); NULL: it does not */
    const char* address;             /* of this machine, to listen on over TCP; NULL: all of them */
    int32_t port;                    /* 0: any that is free; -1: not over TCP */
    int32_t view;                    /* as far as anybody may see, x 16 blocks */
    int32_t build_threads;           /* that make land; 0: as many as are good here */
    int32_t keepalive_ticks;         /* between two questions whether a player is there */
    int64_t silence_nanos;           /* after so long without a word he is not */
    sbg_server_limits limits;
    int64_t (*clock)(void* user);    /* nanoseconds, for everything that takes time in play; NULL: this machine's. With one of its own a test says when a tick is due */
    int32_t (*progress)(void* user, const char* step, double part); /* of opening, 0 .. 1; SBG_NO: give it up. NULL: nobody asks */
} sbg_server_options;
/* As they usually are, for everything but folder, name and seed, which are empty. */
SBG_API void sbg_server_options_init(sbg_server_options* options);

/* Opens the world of the folder or makes one, loads the land where players begin, and listens. `rules` may be NULL; it is copied, what it points to is
 * not. NULL when it cannot; nothing is left open then. */
SBG_API sbg_server* sbg_server_open(sbg_content* content, const sbg_server_options* options, const sbg_rules_host* rules);
/* What came in, the ticks that are due, and what goes out. Failures in it are logged, and the rest goes on. */
SBG_API int32_t sbg_server_tick(sbg_server* server);
SBG_API int64_t sbg_server_ticks(const sbg_server* server); /* done so far */
/* Takes what comes just now, writes everybody and the world down, sends everybody away and closes the world. Again: nothing. SBG_ERROR when something
 * could not be written, and then it is closed all the same; or inside a tick, where it does nothing. */
SBG_API int32_t sbg_server_stop(sbg_server* server);
SBG_API void sbg_server_close(sbg_server* server); /* stops it first. Never from a function of the rules */
SBG_API int32_t sbg_server_tcp_port(const sbg_server* server); /* -1: none */

/* A line of whoever runs the server; `help` names them all. He may do everything. `say` gets the answer, if there is one, before this returns. */
typedef void (*sbg_say_fn)(void* user, const char* text);
SBG_API int32_t sbg_server_console(sbg_server* server, const char* line, sbg_say_fn say, void* user);
/* `stop` was typed, or asked for: whoever ticks it ends it. */
SBG_API int32_t sbg_server_stopping(const sbg_server* server);
SBG_API void sbg_server_ask_to_stop(sbg_server* server);

/* ---- For rules and tests: the world and who is in it. What they answer is good until the next tick. ------------------------------------------------ */

SBG_API sbg_world* sbg_server_world(sbg_server* server);
SBG_API sbg_place* sbg_server_place(sbg_server* server);
SBG_API sbg_entities* sbg_server_entities(sbg_server* server);

typedef struct sbg_server_player {
    const char* name;
    int32_t number;
    int32_t local;       /* the host */
    int32_t joined;      /* past making a character */
    int32_t live;        /* he stands in the world, alive */
    int32_t dead;
    int32_t flags;       /* of his last report, as the packet has them */
    double at[3];        /* as he last said */
    float yaw;
    float pitch;
    float health;
    float most_health;
    int32_t game_mode;
    int32_t hotbar;      /* the slot he selected */
    int32_t held;        /* what is in it; 0: nothing */
    int32_t round_trip;  /* milliseconds */
} sbg_server_player;
/* Their numbers, the lowest first. Returns how many there are. */
SBG_API int32_t sbg_server_players(const sbg_server* server, int32_t* out, int32_t cap);
SBG_API int32_t sbg_server_player_get(const sbg_server* server, int32_t player, sbg_server_player* out); /* SBG_NONE: nobody has this number */
SBG_API const sbg_character_view* sbg_server_player_character(const sbg_server* server, int32_t player); /* NULL: nobody */

/* Slots: 0 .. 35 hotbar and pack, SBG_FIRST_WORN .. SBG_SLOTS - 1 what is worn. He hears of it with the next _sync, or at the end of the tick. */
SBG_API int32_t sbg_server_slot(const sbg_server* server, int32_t player, int32_t slot, sbg_stack* out);
SBG_API int32_t sbg_server_slot_set(sbg_server* server, int32_t player, int32_t slot, const sbg_stack* stack); /* NULL: nothing */
SBG_API int32_t sbg_server_count(const sbg_server* server, int32_t player, int32_t item);
SBG_API int32_t sbg_server_take(sbg_server* server, int32_t player, int32_t item, int32_t count); /* SBG_YES: all of them are his no more; SBG_NO: he has less */
SBG_API int32_t sbg_server_give(sbg_server* server, int32_t player, const sbg_stack* stack); /* what has no room lies before him */
SBG_API int32_t sbg_server_sync(sbg_server* server, int32_t player); /* now */

/* Harm by a cause of the packet about health; returns what it took, in thousandths. */
SBG_API int32_t sbg_server_hurt(sbg_server* server, int32_t player, float amount, int32_t cause);
SBG_API int32_t sbg_server_heal(sbg_server* server, int32_t player, float amount);
/* A hit on an entity was his: he sees the number, and a kill is worth something. `source` as SBG_BY_*, `kind`: 0 a blow, 1 an ability, 2 a shot. */
SBG_API int32_t sbg_server_credit(sbg_server* server, int32_t player, int64_t who, float dealt, int32_t killed, int32_t source, int32_t kind, int32_t crit, int32_t saved);
SBG_API int32_t sbg_server_tell(sbg_server* server, int32_t player, const char* text); /* a line of chat, for him alone */

#ifdef __cplusplus
}
#endif
