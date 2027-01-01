/* What a player is, apart from the body that moves (#481): the character with its levels and points, health, stamina and mana, lasting buffs, what was
 * seen and counted, and the look.
 *
 * WHO KNOWS WHAT. Classes, talents, feats, skills and backgrounds are content, and content is written in scripts. This library does not know one of
 * them: it gets what it has to hold a character to as plain values (sbg_rules_data: limits, prices, what comes before what), and texts only to put them
 * into an answer. What a talent or a feat then does is nobody's business here.
 *
 * TREE KEYS. Talents are named "<class>:p<path>:<tier>", the abilities of a class "<class>:<index>"; both count from 0. Only talents take ranks; an
 * ability comes with the first rank in any path that grants it.
 *
 * VALUES ARE READ WHERE THEY ARE. sbg_character_view and the plain structs below (sbg_health, sbg_pool, sbg_vitals, sbg_buffs, sbg_tally) may be read at
 * any time by the thread that owns them. A plain struct is its host's memory, made ready by its `_init`, and needs no end.
 *
 * ORDER. Ranks, skills and feats come in the order a java.util.HashMap has them: it is on the wire, in the record a new character is sent with.
 *
 * THREADS. Nothing here locks. One character belongs to one thread at a time; rules and cosmetics do not change and may be used from all. */
#pragma once

#include "stonebreak/game.h"

#ifdef __cplusplus
extern "C" {
#endif

/* ---- What characters are held to ------------------------------------------------------------------------------------------------------------ */

enum { SBG_TIERS = 4 };          /* of a path */
enum { SBG_TRAINED_RANKS = 4 };  /* of a weapon group: untrained, trained, expert, master */
enum { SBG_STRENGTH = 0, SBG_DEXTERITY = 1, SBG_CONSTITUTION = 2, SBG_INTELLIGENCE = 3, SBG_WISDOM = 4, SBG_CHARISMA = 5, SBG_SCORES = 6 };

typedef struct sbg_talent {
    const char* name;
    int32_t most; /* ranks it takes */
} sbg_talent;

typedef struct sbg_talent_path {
    const char* name;
    int32_t ability; /* of its class, that any rank in it grants */
    sbg_talent talents[SBG_TIERS];
} sbg_talent_path;

typedef struct sbg_class {
    const char* id;
    const char* name;
    const sbg_talent_path* paths;
    int32_t path_count;
    int32_t abilities;
} sbg_class;

typedef struct sbg_feat {
    const char* id;
    const char* name;
    int32_t level; /* a character needs for it */
} sbg_feat;

typedef struct sbg_rules_data {
    const sbg_class* classes; /* their order is the one that counts when a save does not say in which they were taken */
    const sbg_feat* feats;
    const char* const* weapons; /* groups: the skills that keep their ranks, in lower case */
    int32_t class_count;
    int32_t feat_count;
    int32_t weapon_count;
    int32_t gates[SBG_TIERS];                /* ranks in the tiers below that open each */
    int32_t weapon_levels[SBG_TRAINED_RANKS]; /* of the character, for each rank */
    int32_t extra_class_price;               /* a rank costs 1, and this more for every class taken before it but one */
    int32_t training_at_start;               /* points for weapons */
    int32_t training_ranks;                  /* of one class for another point */
    int32_t training_most;                   /* points from one class */
} sbg_rules_data;

typedef struct sbg_rules sbg_rules;
/* All of it is copied. */
SBG_API sbg_rules* sbg_rules_create(const sbg_rules_data* data);
SBG_API void sbg_rules_destroy(sbg_rules* rules); /* characters keep what they need of it */

/* ---- A character -------------------------------------------------------------------------------------------------------------------------- */

#define SBG_HEALTH_PER_CONSTITUTION 2.0f  /* 10 is 20 health */
#define SBG_STAMINA_PER_DEXTERITY 10.0f   /* 10 is 100 */
#define SBG_MANA_PER_WISDOM 5.0f          /* 10 is 50 */
#define SBG_MANA_REGEN_PER_WISDOM 0.2f    /* a second */

typedef struct sbg_named_count {
    const char* name;
    int32_t count;
} sbg_named_count;

/* All that is saved of one. */
typedef struct sbg_character_state {
    const char* character;      /* the first class, or the one that was picked before any rank; or NULL */
    const char* const* classes; /* in the order they were taken, which sets their prices. NULL for a save from before there was one */
    const sbg_named_count* ranks;
    const sbg_named_count* skills;
    const char* const* feats;
    const int32_t* scores;      /* SBG_SCORES of them; NULL leaves them as they are */
    int32_t class_count;
    int32_t rank_count;
    int32_t skill_count;
    int32_t feat_count;
    int32_t talent_points;
    int32_t skill_points;
    int32_t feat_points;
    int32_t score_points;
    int32_t level;
    int32_t xp;
} sbg_character_state;

typedef struct sbg_character_view {
    sbg_character_state state;   /* none of its pointers are NULL here but `character`. They are good until the next change */
    const char* background;      /* or NULL */
    const char* title;           /* the name of its class, or "Adventurer" */
    const char* const* feat_names; /* as state.feats */
    int32_t ledger;              /* counts every change of what was spent and every state that was put in as a whole */
    int32_t derived;             /* counts the changes after which whoever has the body takes the four values below */
    int32_t changes;             /* counts all */
    int32_t undos;               /* that there are */
    int32_t xp_to_next;          /* level has */
    int32_t talent_points_spent; /* at today's prices */
    int32_t training_earned;
    int32_t training_spent;
    float max_health;
    float max_stamina;
    float max_mana;
    float mana_regen;
} sbg_character_view;

typedef struct sbg_character sbg_character;
/* Level 1, scores of 10 with 27 points for them, and the points of its level. */
SBG_API sbg_character* sbg_character_create(const sbg_rules* rules);
SBG_API void sbg_character_destroy(sbg_character* character);
/* Stays where it is. */
SBG_API const sbg_character_view* sbg_character_get(const sbg_character* character);

/* Levels. Points come with each: 4 talent, 3 skill and 1 feat point with the first, 3, 1 and 1 with every later one. */
SBG_API void sbg_points_granted(int32_t level, int32_t out[3]); /* in all up to it */
SBG_API int32_t sbg_character_xp(sbg_character* character, int32_t amount);
SBG_API int32_t sbg_character_level(sbg_character* character, int32_t level); /* the xp begin anew; what was spent stays */
/* What the server says of level, xp and points. */
SBG_API int32_t sbg_character_progress(sbg_character* character, int32_t level, int32_t xp, int32_t talent, int32_t skill, int32_t feat, int32_t score);

/* Picks a class, for nothing. NULL: none. */
SBG_API int32_t sbg_character_pick(sbg_character* character, const char* id);
SBG_API int32_t sbg_character_set_background(sbg_character* character, const char* id); /* its name only */
/* What a background gives once: to each score, where none goes below 1, and skills for no points. `scores` may be NULL. */
SBG_API int32_t sbg_character_background(sbg_character* character, const int32_t scores[SBG_SCORES], const sbg_named_count* skills, int32_t count);

/* Talents. 1 when it happened, 0 when it may not. */
SBG_API int32_t sbg_character_rank_add(sbg_character* character, const char* key);
SBG_API int32_t sbg_character_rank_remove(sbg_character* character, const char* key); /* for a respec: no undo */
SBG_API int32_t sbg_character_rank_removable(sbg_character* character, const char* key);
/* Why it takes no rank now, as a text for the player; SBG_NONE when it does. */
SBG_API int32_t sbg_character_rank_lock(const sbg_character* character, const char* key, char* out, int32_t cap);
/* These two never fail. An undo after a _restore can leave -1 behind. */
SBG_API int32_t sbg_character_rank(const sbg_character* character, const char* key);
SBG_API int32_t sbg_character_class_ranks(const sbg_character* character, const char* id);
SBG_API int32_t sbg_character_class_price(const sbg_character* character, const char* id); /* of a rank in it */
SBG_API int32_t sbg_character_has_ability(const sbg_character* character, const char* key);

/* Skills, feats, scores and weapon groups. */
SBG_API int32_t sbg_character_skill_add(sbg_character* character, const char* id);
SBG_API int32_t sbg_character_skill(const sbg_character* character, const char* id); /* as sbg_character_rank */
SBG_API int32_t sbg_character_feat_add(sbg_character* character, const char* id);
SBG_API int32_t sbg_character_feat_open(const sbg_character* character, const char* id); /* it could be taken now */
SBG_API int32_t sbg_character_has_feat(const sbg_character* character, const char* id);
SBG_API int32_t sbg_character_score_raise(sbg_character* character, int32_t score);
SBG_API int32_t sbg_character_score_lower(sbg_character* character, int32_t score);
SBG_API int32_t sbg_character_weapon(const sbg_character* character, int32_t group); /* its rank */
SBG_API int32_t sbg_character_weapon_set(sbg_character* character, int32_t group, int32_t rank); /* for nothing */
SBG_API int32_t sbg_character_weapon_open(const sbg_character* character, int32_t group);
SBG_API int32_t sbg_character_weapon_train(sbg_character* character, int32_t group);

/* Taking points back. Undo is for one that is being made: the last allocation, whatever it was. A refund is for one panel session: a point of a kind that
 * was spent since `since`, and never one that was spent before. A rank takes with it what stood on it. */
enum { SBG_SPENT_RANK = 0, SBG_SPENT_SKILL = 1, SBG_SPENT_FEAT = 2, SBG_SPENT_SCORE = 3, SBG_SPENT_TRAINING = 4 };
SBG_API int32_t sbg_character_undo(sbg_character* character);
SBG_API int32_t sbg_character_undo_forget(sbg_character* character);
/* `key` for the first three, `index` (a score, a group) for the others. */
SBG_API int32_t sbg_character_refund(sbg_character* character, int32_t kind, const char* key, int32_t index, const sbg_character_state* since);

/* As a whole. `_load` is for saves, and mends old ones; `_restore` puts back what sbg_character_get gave before. */
SBG_API int32_t sbg_character_load(sbg_character* character, const sbg_character_state* state);
SBG_API int32_t sbg_character_restore(sbg_character* character, const sbg_character_state* state);
SBG_API int32_t sbg_character_differs(const sbg_character* character, const sbg_character_state* state);

/* The record a new character goes to the server with, JSON; a text result. And what the server sends back: whatever it does not say stays. */
SBG_API int32_t sbg_character_creation(const sbg_character* character, char* out, int32_t cap);
SBG_API int32_t sbg_character_join(sbg_character* character, const void* json, int64_t size);

/* The same rules for a record that is no character yet, and may have anything in it: a sum can be negative, so it goes to `out`. */
SBG_API int32_t sbg_ranks_in(const sbg_named_count* ranks, int32_t count, const char* id, int32_t* out);
SBG_API int32_t sbg_ranks_price(const sbg_rules* rules, const sbg_named_count* ranks, int32_t count, const char* const* classes, int32_t class_count, int32_t* out);
SBG_API int32_t sbg_ranks_training(const sbg_rules* rules, const sbg_named_count* ranks, int32_t count, const char* const* classes, int32_t class_count,
                                   int32_t* out); /* earned */
SBG_API int32_t sbg_skills_training(const sbg_rules* rules, const sbg_named_count* skills, int32_t count); /* spent */
SBG_API int32_t sbg_rank_price(const sbg_rules* rules, int32_t place); /* in a class that was taken at this place, from 0 */
SBG_API void sbg_background_scores(const int32_t scores[SBG_SCORES], const int32_t more[SBG_SCORES], int32_t out[SBG_SCORES]);
/* `out` has room for both; its names are theirs. Returns how many there are: the skills in their order, then what is new. */
SBG_API int32_t sbg_background_skills(const sbg_named_count* skills, int32_t count, const sbg_named_count* more, int32_t more_count, sbg_named_count* out);
SBG_API int32_t sbg_score_modifier(int32_t score); /* (score - 10) / 2, down */

/* ---- Health, stamina and mana, on the player's own side --------------------------------------------------------------------------------- */

#define SBG_HEALTH_PER_HEART 2.0f
#define SBG_HEALTH_AT_START 20.0f
#define SBG_STAMINA_DRAIN 10.0f         /* a second of sprinting */
#define SBG_STAMINA_REGEN 15.0f         /* a second otherwise */
#define SBG_SPAWN_PROTECTION 2.0f       /* seconds */
#define SBG_SPAWN_PROTECTION_GROUND 0.5f /* after this much of it, standing on the ground ends it */

/* In a session it mirrors the server's sbg_vitals. */
typedef struct sbg_health {
    float now;
    float most;
    float protected_seconds; /* so far */
    int32_t is_protected;
    int32_t dead; /* until sbg_health_fill */
} sbg_health;
SBG_API void sbg_health_init(sbg_health* health);
enum { SBG_PROTECTION_OVER = 1, SBG_PROTECTION_LANDED = 2 };
SBG_API int32_t sbg_health_tick(sbg_health* health, float seconds, int32_t on_ground); /* why the protection ended now: flags */
SBG_API void sbg_health_protect(sbg_health* health);
SBG_API int32_t sbg_health_hurt(sbg_health* health, float amount); /* 1 when it was the death */
SBG_API void sbg_health_heal(sbg_health* health, float amount);
SBG_API void sbg_health_most(sbg_health* health, float most); /* more of it is filled, less only cuts */
SBG_API void sbg_health_fill(sbg_health* health);
SBG_API void sbg_health_mirror(sbg_health* health, float now, float most, int32_t dead);
SBG_API int32_t sbg_health_hearts(const sbg_health* health); /* begun ones */

typedef struct sbg_pool {
    float now;
    float most;
    float regen;      /* a second; mana's */
    int32_t sprinting; /* stamina's */
    int32_t infinite; /* a cheat: nothing takes from it */
} sbg_pool;
SBG_API void sbg_pool_init(sbg_pool* pool, float most, float regen); /* full */
SBG_API void sbg_pool_most(sbg_pool* pool, float most); /* as sbg_health_most */
SBG_API void sbg_pool_infinite(sbg_pool* pool, int32_t on);
SBG_API int32_t sbg_pool_has(const sbg_pool* pool, float amount);
SBG_API int32_t sbg_pool_spend(sbg_pool* pool, float amount); /* all of it or nothing */
SBG_API void sbg_pool_refund(sbg_pool* pool, float amount);
SBG_API void sbg_stamina_tick(sbg_pool* pool, float seconds);
SBG_API void sbg_mana_tick(sbg_pool* pool, float seconds);

/* ---- The same as the server has it ---------------------------------------------------------------------------------------------------------- */

#define SBG_SAFE_FALL 4.0f             /* blocks */
#define SBG_FALL_DAMAGE_PER_BLOCK 0.5f /* past them: a quarter of a heart */
#define SBG_TELEPORT_DISTANCE 8.0f     /* more than this between two reports is no fall */
#define SBG_BURN_INTERVAL 0.5f
#define SBG_DODGE_SECONDS 0.25f        /* a dodge keeps its player from blows */
#define SBG_DODGE_COOLDOWN 1.5f
#define SBG_DODGE_LATENCY 0.15f        /* more, that the server allows for */

/* What a player reported of itself. */
enum { SBG_REPORT_GROUND = 1, SBG_REPORT_WATER = 2, SBG_REPORT_FLYING = 4, SBG_REPORT_DODGING = 8, SBG_REPORT_CARRIED = 16 /* seated, or in claws */ };

/* Times are nanoseconds of one clock. */
typedef struct sbg_vitals {
    float health;
    float most;
    int32_t cause;      /* of the last change that nobody was told of: the host's numbers, 0 for none */
    int32_t changed;    /* and nobody was told */
    int64_t protected_from;
    int64_t protected_until;
    double last[3];     /* where the last report was */
    double apex;        /* the ground while on it, the highest point since while not */
    int32_t reported;   /* there was one */
    int32_t airborne;
    float contact;      /* timers */
    float spikes;
    float burn_seconds; /* left */
    float burn_rate;    /* damage a second */
    float burn_timer;
    int32_t dodging;
    int64_t dodge_began; /* INT64_MIN: never */
    int64_t dodge_until;
} sbg_vitals;
SBG_API void sbg_vitals_init(sbg_vitals* vitals, float health, float most);
SBG_API void sbg_vitals_set(sbg_vitals* vitals, float health);
SBG_API void sbg_vitals_most(sbg_vitals* vitals, float most);
/* `blow`: a dodge keeps it off. Returns what was taken. The dead take nothing and heal nothing. */
SBG_API float sbg_vitals_hurt(sbg_vitals* vitals, float amount, int32_t cause, int32_t blow, int64_t now);
SBG_API float sbg_vitals_heal(sbg_vitals* vitals, float amount);
SBG_API void sbg_vitals_respawn(sbg_vitals* vitals, int64_t now);
SBG_API void sbg_vitals_protect(sbg_vitals* vitals, int64_t now);
/* A report that was accepted; returns the damage of the fall that ends with it. */
SBG_API float sbg_vitals_report(sbg_vitals* vitals, double x, double y, double z, int32_t report, int64_t now);
/* These return the damage that is due; a long tick is worth several. */
SBG_API float sbg_vitals_contact(sbg_vitals* vitals, int32_t touching, float seconds, int64_t now, float interval, float damage);
SBG_API int32_t sbg_vitals_spikes(sbg_vitals* vitals, int32_t touching, float seconds, int64_t now, float cooldown); /* 1: pricked */
SBG_API void sbg_vitals_ignite(sbg_vitals* vitals, float seconds, float rate); /* the longer and the hotter of this and what burns */
SBG_API float sbg_vitals_burn(sbg_vitals* vitals, float seconds);

/* ---- Buffs, counts, discoveries --------------------------------------------------------------------------------------------------------------- */

/* On a player; what is on a creature is sbg_living's. Never saved. */
enum {
    SBG_BUFF_SPEED = 0,    /* `strength` is how much faster: 0.3 is 30% */
    SBG_BUFF_REVEALED = 1, /* seen by all */
    SBG_BUFFS = 2
};
typedef struct sbg_buffs {
    float seconds[SBG_BUFFS]; /* left; 0 is off */
    float strength[SBG_BUFFS];
} sbg_buffs;
SBG_API void sbg_buffs_clear(sbg_buffs* buffs);
SBG_API void sbg_buffs_put(sbg_buffs* buffs, int32_t kind, float seconds, float strength); /* the longer and the stronger of this and what is on */
SBG_API void sbg_buffs_tick(sbg_buffs* buffs, float seconds);
SBG_API float sbg_buffs_pace(const sbg_buffs* buffs); /* times the usual */

enum { SBG_TALLY_KILLS = 0, SBG_TALLY_BASS = 1, SBG_TALLY_CRAFTED = 2, SBG_TALLY_COUNTS = 3 };
enum {
    SBG_TALLY_DAMAGE = 0, SBG_TALLY_DISTANCE = 1, SBG_TALLY_WALKED = 2, SBG_TALLY_SPRINTED = 3, SBG_TALLY_IN_AIR = 4, SBG_TALLY_SECONDS_IN_AIR = 5,
    SBG_TALLY_SECONDS_FISHING = 6, SBG_TALLY_AMOUNTS = 7
};
enum { SBG_TALLY_TYPES = 64 };
typedef struct sbg_tally {
    int64_t counts[SBG_TALLY_COUNTS];
    double amounts[SBG_TALLY_AMOUNTS];
    int64_t kills[SBG_TALLY_TYPES]; /* by entity type */
    int64_t known;                  /* one bit for each type that has a number, which may be 0 */
} sbg_tally;
SBG_API void sbg_tally_count(sbg_tally* tally, int32_t what, int64_t more);
SBG_API void sbg_tally_add(sbg_tally* tally, int32_t what, double more);
SBG_API void sbg_tally_kill(sbg_tally* tally, int32_t type, int64_t more);
SBG_API void sbg_tally_kills_forget(sbg_tally* tally);

/* What a player knows of creatures: which of their variants were seen (names in lower case), and whose weakness was found out. */
typedef struct sbg_discoveries sbg_discoveries;
SBG_API sbg_discoveries* sbg_discoveries_create(void);
SBG_API void sbg_discoveries_destroy(sbg_discoveries* discoveries);
SBG_API int32_t sbg_discoveries_see(sbg_discoveries* discoveries, int32_t type, const char* variant);
SBG_API int32_t sbg_discoveries_seen(const sbg_discoveries* discoveries, int32_t type, const char* variant);
SBG_API int32_t sbg_discoveries_find_weakness(sbg_discoveries* discoveries, int32_t type);
SBG_API int32_t sbg_discoveries_weakness(const sbg_discoveries* discoveries, int32_t type);
SBG_API int32_t sbg_discoveries_clear(sbg_discoveries* discoveries);
/* All of one type's from a save, as they are written there. */
SBG_API int32_t sbg_discoveries_put(sbg_discoveries* discoveries, int32_t type, const char* const* variants, int32_t count);
/* SBG_NONE for a type nobody noted anything of. The names are good until the next change. */
SBG_API int32_t sbg_discoveries_variants(const sbg_discoveries* discoveries, int32_t type, const char* const** out);

/* Who is near enough and in front of the eyes, a few times a second; walls do not count. */
#define SBG_SIGHT_INTERVAL 0.5f
#define SBG_SIGHT_DISTANCE 16.0f
#define SBG_SIGHT_CONE 0.6f /* cosine: 53 degrees to each side */
SBG_API int32_t sbg_sight_due(float* timer, float seconds);
/* `at` are x y z for each. Returns how many are. */
SBG_API int32_t sbg_sight(const double eye[3], const float front[3], const double* at, int32_t count, uint8_t* seen);

/* ---- The look ------------------------------------------------------------------------------------------------------------------------------- */

/* The catalogue: which slots a look has and what fits them (appearance/cosmetics.json, "stonebreak.cosmetics" 1 or 2). */
#define SBG_NOTHING_WORN "NONE" /* an item id */
enum { SBG_WORN_ON_SOCKET = 0, SBG_WORN_AS_GARMENT = 1 }; /* a stiff model on a socket, or one that moves with the wearer's skeleton */
typedef struct sbg_tint {
    const char* name;
    int32_t color; /* 0xRRGGBB, the usual one */
} sbg_tint;
typedef struct sbg_wear_slot {
    const char* name;
    const char* socket;  /* NULL for garments */
    const char* nothing; /* what wearing nothing is called */
    const char* usual;   /* the item a new look has, or NULL */
    int32_t kind;
    int32_t required;    /* never empty */
} sbg_wear_slot;
typedef struct sbg_wear_item {
    const char* id;
    const char* slot;
    const char* name;
    const char* asset;
    const char* variant; /* or NULL */
    const char* socket;  /* its own, or NULL */
    const char* const* covers; /* garments whose skin it hides */
    int32_t cover_count;
} sbg_wear_item;
typedef struct sbg_cosmetics_view { /* each in the file's order */
    const sbg_tint* tints;
    const char* const* groups; /* parts of the body that can be shown or not */
    const sbg_wear_slot* slots;
    const sbg_wear_item* items;
    int32_t tint_count;
    int32_t group_count;
    int32_t slot_count;
    int32_t item_count;
} sbg_cosmetics_view;
typedef struct sbg_cosmetics sbg_cosmetics;
SBG_API sbg_cosmetics* sbg_cosmetics_read(const void* json, int64_t size); /* NULL for anything that is not as it should be */
SBG_API void sbg_cosmetics_destroy(sbg_cosmetics* cosmetics);
SBG_API const sbg_cosmetics_view* sbg_cosmetics_get(const sbg_cosmetics* cosmetics);

/* One look: a value for each slot. Two sides of one: rows, and the engine's record (cenda/appearance.h), which is what is sent and saved. */
enum { SBG_LOOK_ITEM = 0, SBG_LOOK_TINT = 1, SBG_LOOK_GROUP = 2 };
#define SBG_LOOK_MOST_BYTES 1024 /* in a packet */
typedef struct sbg_look_row {
    const char* slot;
    const char* item; /* of SBG_LOOK_ITEM: an id in capitals */
    int32_t kind;
    int32_t value;    /* 0xRRGGBB, or 1 for shown */
} sbg_look_row;
typedef struct sbg_look {
    const sbg_look_row* rows; /* items, tints, groups, each by name */
    int32_t count;
} sbg_look;
/* Each gives a look of its own, until sbg_look_drop; NULL when it cannot. */
SBG_API const sbg_look* sbg_look_read(const void* record, int64_t size); /* of either form, without asking the catalogue */
SBG_API const sbg_look* sbg_look_fill(const sbg_cosmetics* cosmetics, const sbg_look_row* rows, int32_t count); /* what is missing as usual */
/* A record somebody sent or saved: read, held to the catalogue, and filled. */
SBG_API const sbg_look* sbg_look_accept(const sbg_cosmetics* cosmetics, const void* record, int64_t size);
SBG_API void sbg_look_drop(const sbg_look* look);
/* What the catalogue has against it, a text result; SBG_NONE for nothing. A slot that is missing is fine. */
SBG_API int32_t sbg_look_problem(const sbg_cosmetics* cosmetics, const sbg_look_row* rows, int32_t count, char* out, int32_t cap);
enum { SBG_LOOK_BINARY = 0, SBG_LOOK_JSON = 1 };
/* `character` is the id of the body it is for. Written and measured as a text result is, but bytes. */
SBG_API int32_t sbg_look_write(const char* character, const sbg_look_row* rows, int32_t count, int32_t form, void* out, int32_t cap);
/* The record of a new character (sbg_character_creation) with a look (JSON) in it. */
SBG_API int32_t sbg_creation_with_look(const void* creation, int64_t size, const char* look, char* out, int32_t cap);

#ifdef __cplusplus
}
#endif
