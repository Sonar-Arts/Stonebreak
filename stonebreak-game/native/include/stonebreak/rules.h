/* The rules of play that are scripts (#482): classes, crafting, abilities, spells, and every creature. The server asks them here. Any function may be
 * NULL, and a server may have none of them at all: what it does then is said beside each. It never loses what it does not understand: creatures and
 * builds that were saved stay as they are.
 *
 * Entities they make (sbg_entity_desc.who) have numbers below 2^48; from there on they are the server's own.
 *
 * They are asked on the thread that ticks the server, for something a player did or for one that comes or goes: never for each creature in each tick
 * (that is stonebreak/minds.h), but for `shown`. `player` is the player's number, `who` an entity's. None of them may keep a pointer it is given.
 * SBG_ERROR as an answer fails what was going on, and is logged; the server goes on. Where they are only told of something (together, rune_drop, left,
 * hurt_by) nothing fails. None of them may stop, tick or close the server: sbg_server_ask_to_stop is for that. */
#pragma once

#include "stonebreak/character.h"
#include "stonebreak/containers.h"
#include "stonebreak/living.h"
#include "stonebreak/minds.h"

#ifdef __cplusplus
extern "C" {
#endif

typedef struct sbg_server sbg_server;

/* Where a new character comes from: what its scores and skills gain, and what is in its bag besides what everybody has. */
typedef struct sbg_background {
    const char* id;
    int32_t scores[SBG_SCORES];
    const sbg_named_count* skills;
    int32_t skill_count;
    int32_t item_count;
    const sbg_stack* items;
} sbg_background;

/* What a player may do with something he sends, at most. */
typedef struct sbg_allowed {
    float damage;      /* more than that is cut */
    float reach;       /* blocks; 0: the weapon's */
    float seconds;     /* of a lasting effect */
    float strength;
    float cooldown;    /* seconds to the next one */
    int32_t burst;     /* so many at once before that counts */
} sbg_allowed;

/* A spell or a shot as the client sent it. */
typedef struct sbg_cast {
    int32_t kind;        /* of the packet */
    int32_t reserved;
    double at[3];
    float way[3];
    const float* params;
    int32_t param_count;
    int32_t number;      /* of the intent; 0: none */
} sbg_cast;

/* A spell of runes as the client sent it: nobody has looked at its numbers yet, and they may be none. */
typedef struct sbg_rune_cast {
    int32_t number;      /* the client's, for rune_hold */
    int32_t overloaded;
    double at[3];
    float way[3];
    float damage;        /* times the usual */
    const int32_t* runes; /* SBG_RUNE_* */
    int32_t rune_count;
    int32_t reserved;
} sbg_rune_cast;

enum { SBG_CRAFT_MOST = 64, SBG_CRAFT_FAILED = -1, SBG_CRAFT_DROPPED = -2 };
typedef struct sbg_craft_done {
    int32_t attempts;    /* until the parts ran out, at most SBG_CRAFT_MOST */
    int32_t of_each;     /* how many items one that succeeded made */
    int32_t landings[SBG_CRAFT_MOST]; /* of each attempt: the slot, 0 .. 35, the first item went to, or SBG_CRAFT_* */
} sbg_craft_done;

/* What is sent of a creature, or of something a spell made, besides its place. Texts stay as long as it does, or until the next question about it. */
typedef struct sbg_shown {
    const char* metadata; /* when it appears */
    const char* look;     /* its variant */
    const char* state;    /* how its figure is */
    int32_t awareness;
    int32_t reserved;
} sbg_shown;

enum { SBG_NO = 0, SBG_YES = 1 };

typedef struct sbg_rules_host {
    void* user;
    int32_t (*opened)(void* user, sbg_server* server);           /* its world is there, before the first tick */
    int32_t (*ticked)(void* user, float seconds);                /* after the entities, before anything is sent */
    int32_t (*closing)(void* user);                              /* before the last save */

    /* ---- Builds. Without them: a saved build stays, and a report that changes it is refused; new characters have no class. */
    const sbg_rules* builds;
    const sbg_background* backgrounds;
    int32_t background_count;
    int32_t reserved;

    /* ---- Crafting. Without it nothing can be made, and the client hears that. SBG_NO: refused. `count` is 1 .. SBG_CRAFT_MOST, and the player is alive
     * and somewhere. The rules take the parts out of his inventory and put what is made into it; `done` comes empty. */
    int32_t (*craft)(void* user, int32_t player, const char* recipe, int32_t count, sbg_craft_done* done);

    /* ---- Abilities. Without them all of these are refused, as a player's without the class would be; weapons, arrows and fire bolts are not asked,
     * but for a critical blow with a weapon (SBG_KIND_MELEE): SBG_YES, and the most it can do is `damage` if that is more than the weapon's. */
    int32_t (*ability_hit)(void* user, int32_t player, int64_t who, int32_t kind, int32_t crit, sbg_allowed* out); /* who: SBG_NONE for a player */
    int32_t (*effect)(void* user, int32_t player, int64_t who, int32_t effect, sbg_allowed* out);
    int32_t (*shot)(void* user, int32_t player, const sbg_cast* cast);   /* SBG_YES: it is under way, and is heard */
    int32_t (*rune_cast)(void* user, int32_t player, const sbg_rune_cast* cast);
    int32_t (*rune_hold)(void* user, int32_t player, int32_t number, int32_t holding); /* whether the key of that cast is still down */
    int32_t (*rune_drop)(void* user, int32_t player);                     /* he lost what he held: dead, gone, carried off */
    int32_t (*rune_reaches_all)(void* user, const sbg_rune_cast* cast);   /* SBG_YES: an area spell, the only kind one who is held may cast */
    int32_t (*decoy)(void* user, int32_t player);
    int32_t (*left)(void* user, int32_t player);                          /* he is gone: what is his ends */
    float (*life_steal)(void* user, int32_t player, float dealt);         /* 0 */
    float (*stealth)(void* user, int32_t player, float* loudness);        /* the skill's points, 0; how loud sneaking is */

    /* ---- Creatures. Without them none is made, and saved ones are kept as they were written down. */
    int32_t (*spawn)(void* user, int32_t type, int32_t look, const double at[3], int64_t* who);
    int32_t (*together)(void* user, const int64_t* who, int32_t count);
    int32_t (*restore)(void* user, const sbg_saved_entity* saved, sbg_entity** made); /* SBG_NO: it is gone; SBG_NONE: unknown here, keep what is written */
    int32_t (*stays)(void* user, int64_t who);                            /* however far everybody is */
    /* In every tick. SBG_NO, and SBG_ERROR: as one that does nothing. NULL for a text: nothing special. A look and a state have at most MRP_MAX_TEXT bytes. */
    int32_t (*shown)(void* user, int64_t who, sbg_shown* out);
    int32_t (*shear)(void* user, int32_t player, int64_t who);
    int32_t (*hurt_by)(void* user, int32_t player, int64_t who);
    int32_t (*unaware)(void* user, int64_t who);
    int32_t (*worth)(void* user, int64_t who);                            /* experience for whoever kills it */

    /* ---- Camps at fires (stonebreak/containers.h), and where they are at home. */
    void (*camps)(void* user, int32_t what, int64_t cx, int64_t cy, int64_t cz);
    void (*camp)(void* user, int32_t x, int32_t y, int32_t z, const char* old);
    int32_t (*camp_near)(void* user, double x, double y, double z);

    /* A line with a slash that the server does not know. SBG_NO: nor do the rules. */
    int32_t (*command)(void* user, int32_t player, const char* line);
} sbg_rules_host;

#ifdef __cplusplus
}
#endif
