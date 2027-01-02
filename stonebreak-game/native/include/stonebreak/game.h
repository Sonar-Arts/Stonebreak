/* libstonebreak (sbg_*): the game in C++ (#477). Java calls it through bindings made of these headers (bindings-game.txt), and so will C#;
 * what a header declares is the only way in.
 *
 *   stonebreak/content.h   blocks and items: their files, their game data, the tables made of them, hot reload
 *   stonebreak/blocks.h    block states, shapes and drops
 *   stonebreak/items.h     item stacks, inventories, tools, weapons, food, dice
 *   stonebreak/options.h   the player's settings
 *   stonebreak/world.h     a world: its cells and cubes, and what happens in it by itself
 *   stonebreak/containers.h  furnaces, campfires, chests, racks
 *   stonebreak/saves.h     worlds, players and entities on disk
 *   stonebreak/weather.h   the weather, and the clock of the sky
 *   stonebreak/generation.h  how a world's land is asked for; where things spawn
 *   stonebreak/terrain_model.h  the model behind Daedalus worlds
 *   stonebreak/character.h  what a player is: levels and points, health, what was seen and counted, the look
 *   stonebreak/player.h    the player's own body: how it moves, looks, aims, breaks and places blocks
 *   stonebreak/figures.h   what creatures and players look like, and how they are posed
 *   stonebreak/living.h    who is in a world besides its blocks: their values, harm, lasting effects, their tick, keeping them with cubes
 *   stonebreak/minds.h     what creatures notice of players, what they choose to do, and the ways they find
 *   stonebreak/things.h    drops, shots, areas of spells, orbs of light, fishing
 *   stonebreak/vehicles.h  who sits where; the dinghy; the player of this machine in a seat
 *   stonebreak/server.h    a server: a world, whoever comes to it, and its ticks
 *   stonebreak/client.h    what a client does with the land a server sends it
 *   stonebreak/rules.h     what a server asks of the scripts that decide about play
 *
 * THE ENGINE. The library does not link Open Mason's engine: a process with the Java game has it loaded already, and a second copy could get
 * in without an error. The host hands over the address of one engine function (sbg_engine), and the rest comes from the same image.
 *
 * Conventions, for all of them:
 *  - Strings are UTF-8 and end with a zero. NULL is "none" where a comment says so.
 *  - Functions that return an int32_t return SBG_ERROR (-1) when they fail, those that return a pointer NULL; sbg_last_error says why.
 *    It is the calling thread's. No exception leaves the library.
 *  - TEXT RESULTS are written to `out`, cut to `cap` bytes with the zero; the function returns the length the whole text has, or SBG_NONE when
 *    there is none. A result of `cap` or more means: call again with more room.
 *  - Facings are the engine's quarter turns: 0 north (-Z, how every model is made), 1 west, 2 south, 3 east. */
#pragma once

#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

#if defined(_WIN32)
#if defined(STONEBREAK_GAME_BUILD)
#define SBG_API __declspec(dllexport)
#else
#define SBG_API
#endif
#else
#define SBG_API __attribute__((visibility("default")))
#endif

#define SBG_ABI_VERSION 4

enum { SBG_OK = 0, SBG_ERROR = -1, SBG_NONE = -2 };

SBG_API int32_t sbg_abi_version(void);
SBG_API const char* sbg_last_error(void);

/* `function` is any function of the engine's library (libcenda_kernels). Once, before anything that needs the engine; again with the same
 * engine does nothing, with another one it is an error. */
SBG_API int32_t sbg_engine(const void* function);

enum { SBG_LOG_DEBUG = 0, SBG_LOG_INFO = 1, SBG_LOG_WARN = 2, SBG_LOG_ERROR = 3 };
typedef void (*sbg_log_fn)(int32_t level, const char* text);
/* Where messages go, from any thread; NULL is stderr, for warnings and errors. */
SBG_API void sbg_log_to(sbg_log_fn log);

/* What a callback gives back: bytes, or a text without its zero. */
typedef struct sbg_bytes sbg_bytes;
SBG_API void sbg_bytes_put(sbg_bytes* to, const void* data, int64_t size);

/* Chance. A caller lends its own dice, so that what is rolled here comes from the same stream as before. */
typedef int32_t (*sbg_next_int_fn)(void* user, int32_t bound); /* 0 .. bound - 1 */
typedef float (*sbg_next_float_fn)(void* user);                /* 0 .. 1, without 1 */
typedef struct sbg_random {
    void* user;
    sbg_next_int_fn next_int;
    sbg_next_float_fn next_float;
} sbg_random;

#ifdef __cplusplus
}
#endif
