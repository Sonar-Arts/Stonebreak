/* How worlds, players and entities are written to disk and read back (#480).
 *
 * A WORLD'S FOLDER
 *   world.json          the world as it was made: seed, generator, format. Written once
 *   metadata.json       the same with play time, clock, weather and settings. Written with every save
 *   player.json         the host's player
 *   players/@<name>.json   everybody else's (sbg_player_file)
 *   <file>.corrupt, .corrupt.1, ...   files that could not be read. They are kept, and nothing here ever deletes one
 *   cubes/              the cubes, in the engine's store (cenda/voxel_store.h), and block_states.txt
 *   lod/                land seen from far away
 *
 * THE RECORDS are JSON with a fixed order. They are read field by field and not by a JSON parser: a field counts where its name is found first, one
 * that is missing or broken has its usual value, and only what a world or a player cannot do without makes a file unreadable. Both directions are
 * what the game has always done, so worlds go back and forth between versions of it. Entries that have no order of their own are written by name.
 *
 * WHAT SCRIPTS KEEP with a world, a player or an entity is one more field at the end of its record, which is not there when nothing is kept:
 *     "scriptData": "<name>=<base64>;<name>=<base64>"
 * in the order of the names, 1 .. 64 letters, digits and ._:/- each. It is one text, so that no name in it is ever taken for a field of the record.
 * Here a record has it as that text, and whoever does not use it hands it on as it is; sbg_blob_* read and change it.
 *
 * Records that come out of a call are read only, and last until their `drop`. Everything here may be called from any thread; calls that write the
 * same file at the same time leave one of the two whole. */
#pragma once

#include "stonebreak/generation.h"
#include "stonebreak/items.h"
#include "stonebreak/options.h"
#include "stonebreak/weather.h"

#ifdef __cplusplus
extern "C" {
#endif

enum {
    SBG_SAVE_FORMAT = 2,       /* what this game writes: cubes in the engine's store */
    SBG_SAVE_CUBE_EDGE = 32,
    /* A record that does not say is of the first format: columns of 16 x 16 blocks, 0 .. 256. */
    SBG_OLD_SAVE_FORMAT = 1, SBG_OLD_MIN_Y = 0, SBG_OLD_MAX_Y = 256, SBG_OLD_CUBE_EDGE = 16
};

/* ---- The records ------------------------------------------------------------------------------------------------------------------------- */

/* UTF-8 with its length, since a damaged file can have anything in a text. `data` NULL: none. */
typedef struct sbg_saved_text {
    const char* data;
    int64_t size;
} sbg_saved_text;

/* What a clock on the wall shows: seconds since 1970-01-01T00:00 as if it were UTC. */
typedef struct sbg_saved_time {
    int64_t second;
    int32_t nano;
} sbg_saved_time;

typedef struct sbg_saved_world {
    int64_t seed;
    sbg_saved_text name;
    double spawn[3];
    int32_t explicit_spawn;   /* somebody chose it */
    int32_t cheats;
    int32_t pvp;
    int32_t format;
    sbg_saved_time created;
    sbg_saved_time last_played;
    int64_t played_ms;
    int64_t ticks;            /* of the world's clock */
    int64_t weather_seconds;
    const sbg_weather_zone* zones;
    int32_t zone_count;
    int32_t weather;          /* SBG_WEATHER_* */
    int32_t generator;        /* SBG_TERRAIN_* */
    int32_t terrain_scale;    /* as sbg_terrain_scale_name */
    int32_t climate;          /* as sbg_climate_layout_name */
    int32_t height_curve;     /* these three are version numbers; generation.h says what of */
    int32_t features;
    int32_t standard_shape;
    sbg_saved_text model;     /* the terrain model it was made with: its folder, */
    sbg_saved_text model_id;  /* and which release that was, if it was one */
    int64_t min_y;
    int64_t max_y;
    int32_t cube_edge;
    sbg_saved_text supercells; /* the storms players called up, "<born>,<x>,<z>,<seed>;..."; handed on as it is, and not written when empty */
    sbg_saved_text blobs;     /* what scripts keep */
} sbg_saved_world;

enum { /* also what packets carry */
    SBG_RUNE_FIRE = 0, SBG_RUNE_WATER, SBG_RUNE_ELECTRICITY, SBG_RUNE_WIND, SBG_RUNE_KINETIC, SBG_RUNE_LUMINOSITY, SBG_RUNE_BLIGHT,
    SBG_RUNE_PROJECTILE, SBG_RUNE_RADIUS, SBG_RUNE_DURATION, SBG_RUNE_POWER,
    SBG_RUNES = 11, SBG_RUNE_ELEMENTS = 7,
    SBG_RUNE_FRESH = 0, SBG_RUNE_STABILIZED = 1, /* where an inscribed rune came from; SBG_NONE: none is there */
    SBG_SPELL_SLOTS = 4, SBG_SPELL_RUNES = 64
};

typedef struct sbg_saved_spell {
    int32_t size;             /* 0: a slot without a spelling */
    int32_t runes[64];
    int32_t origins[64];
} sbg_saved_spell;

typedef struct sbg_saved_count {
    sbg_saved_text name;
    int64_t count;
} sbg_saved_count;

typedef struct sbg_saved_stack {
    int32_t item;
    int32_t count;
    sbg_saved_text state;
} sbg_saved_stack;

typedef struct sbg_saved_names {
    sbg_saved_text of;
    const sbg_saved_text* names;
    int32_t count;
} sbg_saved_names;

typedef struct sbg_saved_player {
    double position[3];
    float rotation[2];        /* yaw, pitch */
    float health;
    int32_t flight;
    int32_t flying;
    int32_t spectator;
    int32_t game_mode;        /* 0 survival, 1 creative */
    int32_t hotbar;           /* the selected slot */
    int32_t seated;
    double vehicle[3];        /* where the boat was, if seated */
    sbg_saved_time saved;
    sbg_saved_text world;     /* its name, or none */
    sbg_saved_text secret;    /* that the player has to show to get this record, or none */
    sbg_saved_text look;      /* a JSON object, or none. One that is no object is not written */
    const sbg_saved_stack* slots; /* hotbar and pack */
    int32_t slot_count;
    int32_t worn_count;
    const sbg_saved_stack* worn;

    sbg_saved_text character; /* the class, or none */
    const sbg_saved_text* class_order; /* in which its classes were taken */
    int32_t class_order_count; /* SBG_NONE: a save from before there was one */
    int32_t cp;
    int32_t sp;
    int32_t fp;
    int32_t ap;
    int32_t level;
    int32_t xp;
    int32_t scores[6];
    const sbg_saved_count* ability_cp;
    const sbg_saved_count* skills;
    const sbg_saved_text* feats;
    int32_t ability_cp_count;
    int32_t skill_count;
    int32_t feat_count;

    int32_t kill_count;
    int64_t entities_killed;
    double damage_dealt;
    double distance;
    double walked;
    double sprinted;
    double in_air;
    double seconds_in_air;
    double seconds_fishing;
    int64_t bass_caught;
    int64_t items_crafted;
    const sbg_saved_count* kills; /* by entity type */

    const sbg_saved_names* variants; /* seen, by entity type */
    const sbg_saved_text* weaknesses; /* entity types whose weakness is known */
    int32_t variant_count;
    int32_t weakness_count;

    int32_t fresh[11];        /* how many of each rune */
    int32_t stable[11];
    const sbg_saved_spell* spells; /* the slots */
    int32_t spell_count;
    int32_t cantrip;
    int64_t last_rest;        /* the day; -1: never */
    sbg_saved_text blobs;
} sbg_saved_player;

enum { SBG_VALUE_NONE = 0, SBG_VALUE_TEXT, SBG_VALUE_BLOCK /* by name, in `text` */, SBG_VALUE_FLAG /* in `whole` */, SBG_VALUE_WHOLE, SBG_VALUE_REAL };

typedef struct sbg_saved_value {
    sbg_saved_text name;
    int32_t kind;
    int32_t whole;
    float real;
    sbg_saved_text text;
} sbg_saved_value;

typedef struct sbg_saved_entity {
    int32_t type;             /* sbg_entity_type_name */
    int32_t alive;
    double position[3];
    float velocity[3];
    float rotation[3];
    float health;
    float most_health;
    float age;
    int32_t value_count;
    const sbg_saved_value* values; /* what its type keeps besides */
    sbg_saved_text blobs;
} sbg_saved_entity;

typedef struct sbg_saved_entities {
    const sbg_saved_entity* all;
    int32_t count;
} sbg_saved_entities;

/* NULL when it cannot be read; sbg_last_error says what is wrong. */
SBG_API const sbg_saved_world* sbg_saved_world_read(const void* bytes, int64_t size);
SBG_API void sbg_saved_world_drop(const sbg_saved_world* world);
/* The file, as a text result. */
SBG_API int32_t sbg_saved_world_text(const sbg_saved_world* world, char* out, int32_t cap);

/* `now` is for a file that does not say when it was saved. What is broken and has its usual value is in the log. */
SBG_API const sbg_saved_player* sbg_saved_player_read(const void* bytes, int64_t size, const sbg_saved_time* now);
SBG_API void sbg_saved_player_drop(const sbg_saved_player* player);
SBG_API int32_t sbg_saved_player_text(const sbg_saved_player* player, char* out, int32_t cap);
/* Only the look in such a file, a JSON object on one line. A text result; none when there is none or the file cannot be read. */
SBG_API int32_t sbg_saved_look(const void* bytes, int64_t size, char* out, int32_t cap);

/* The entities of a cube, as its section "entities": how many (u32), and for each its length (u32) and its record; big-endian. Writing is a text
 * result with zeros in it, and SBG_NONE for no entities: then the cube has no such section. One bad record makes the whole section unreadable. */
SBG_API int32_t sbg_saved_entities_text(const sbg_saved_entity* all, int32_t count, char* out, int32_t cap);
SBG_API const sbg_saved_entities* sbg_saved_entities_read(sbg_content* content, const void* bytes, int64_t size);
SBG_API void sbg_saved_entities_drop(const sbg_saved_entities* entities);

/* By the number packets have: "COW" is 0. NULL for none. */
SBG_API const char* sbg_entity_type_name(int32_t type);

/* ---- What scripts keep ------------------------------------------------------------------------------------------------------------------- */

enum { SBG_BLOBS_WORLD = 0, SBG_BLOBS_PLAYER = 1, SBG_BLOBS_ENTITY = 2 };
enum { SBG_BLOB_NAME_MOST = 64, SBG_WORLD_BLOBS_MOST = 1 << 20, SBG_PLAYER_BLOBS_MOST = 1 << 14, SBG_ENTITY_BLOBS_MOST = 1 << 14 }; /* bytes of text */

/* `blobs` is the text a record has, NULL for none. The size of the bytes, which are written to `out` if there is room for all of them; SBG_NONE when
 * there is none of that name. */
SBG_API int32_t sbg_blob_get(const char* blobs, const char* name, void* out, int32_t cap);
/* The text with that blob in it, or without it when `data` is NULL. A text result; SBG_NONE when nothing is left. Refused when it gets larger than
 * `of` may have: a player's record goes through packets, and an entity's into its cube. */
SBG_API int32_t sbg_blob_put(int32_t of, const char* blobs, const char* name, const void* data, int32_t size, char* out, int32_t cap);
/* The names in order; SBG_NONE after the last. */
SBG_API int32_t sbg_blob_name(const char* blobs, int32_t index, char* out, int32_t cap);

/* ---- Where saves are --------------------------------------------------------------------------------------------------------------------- */

enum { SBG_FOLDER_WORLDS = 0, SBG_FOLDER_BACKUPS = 1, SBG_FOLDER_SHOWCASE = 2 /* the land behind the main menu */ };
/* Each user's own: %APPDATA%\Stonebreak, ~/Library/Application Support/Stonebreak, $XDG_DATA_HOME/Stonebreak or ~/.local/share/Stonebreak, or
 * `instead` when it is not blank. `home` NULL: as the system says. A text result. */
SBG_API int32_t sbg_save_folder(int32_t which, const char* instead, const char* home, char* out, int32_t cap);

/* Names here are UTF-16, because the file's name has each unit of theirs. */
/* players/<this>.json: '@', then a-z 0-9 - as they are, '_' and the small letter for a capital, "__" for '_', and "_." with four hex digits for any
 * other unit. So no two players share a file, on no file system. NULL: no name, as an empty one. A text result. */
SBG_API int32_t sbg_player_file(const uint16_t* name, int32_t units, char* out, int32_t cap);
/* What it was before, when two could share one. Still read. */
SBG_API int32_t sbg_player_file_before(const uint16_t* name, int32_t units, char* out, int32_t cap);
/* The name of a file of sbg_player_file, without the '@'. Returns its units; SBG_ERROR for what is no such name. */
SBG_API int32_t sbg_player_of_file(const char* file, uint16_t* out, int32_t cap);

/* ---- Files ------------------------------------------------------------------------------------------------------------------------------- */

/* Writes a file so that a reader finds the old one or the new one, never a part: beside it first, then in its place. On Windows, where somebody
 * who reads it is in the way, it tries for about a second. Makes the folder. `durable`: also after a power cut. */
SBG_API int32_t sbg_file_replace(const char* path, const void* bytes, int64_t size, int32_t durable);

/* `folder` is a world's. */
SBG_API int32_t sbg_world_save(const char* folder, const sbg_saved_world* world);
SBG_API int32_t sbg_player_save(const char* folder, const sbg_saved_player* player);

/* Why this game cannot open a world, as a sentence for the player that begins with "Incompatible version"; SBG_NONE when it can. Worlds of other
 * formats are left alone: nothing converts them. `folder` may be NULL; with one, files of the first format count too. A text result. */
SBG_API int32_t sbg_world_refusal(int32_t format, int64_t min_y, int64_t max_y, int32_t cube_edge, const char* folder, char* out, int32_t cap);

enum {
    SBG_OPENED = 0,
    SBG_NO_WORLD = 1,      /* nothing was ever saved here: the one case where a new world may be made */
    SBG_NOT_OPENED = 2,    /* something is saved here and cannot be read */
    SBG_INCOMPATIBLE = 3
};

typedef struct sbg_opened_world {
    int32_t outcome;
    const sbg_saved_world* world;   /* NULL unless opened */
    const sbg_saved_player* player; /* the host's; NULL for a new one */
    sbg_saved_text error;           /* why not */
    sbg_saved_text world_notice;    /* what the player should hear about the world, or none */
    sbg_saved_text player_notice;   /* ... and about their character */
} sbg_opened_world;

/* Reads a world's records. A metadata.json that reads but makes no sense is set aside, and world.json takes its place: the land stays the same,
 * play time, clock, weather and settings begin again. So it is when it is missing and other files of the world are there. What cannot be read at
 * all is left where it is, since it may be fine tomorrow. A broken player.json is set aside and the player begins anew. NULL never. */
SBG_API const sbg_opened_world* sbg_world_open(const char* folder, const sbg_saved_time* now);
SBG_API void sbg_opened_world_drop(const sbg_opened_world* opened);

typedef struct sbg_saved_file {
    const uint8_t* bytes;
    int64_t size;
} sbg_saved_file;

/* The records of everybody but the host, as bytes. Loading returns 1, or 0 when there is none; a file of before gets its new name then. */
SBG_API int32_t sbg_player_file_save(const char* folder, const uint16_t* name, int32_t units, const void* bytes, int64_t size);
SBG_API int32_t sbg_player_file_load(const char* folder, const uint16_t* name, int32_t units, const sbg_saved_file** out);
SBG_API void sbg_saved_file_drop(const sbg_saved_file* file);
/* Gives an unreadable one another name, so that the next save does not take its place. Writes where it is now, below the folder, to `out`, which
 * needs room for 1024. */
SBG_API int32_t sbg_player_file_set_aside(const char* folder, const uint16_t* name, int32_t units, char* out, int32_t cap);

/* ---- The files of the cubes, as they would be after a crash right now -------------------------------------------------------------------- */

enum { SBG_REGION_CUBES = 1, SBG_REGION_COLUMNS = 2 };

/* What the valid header of a file of the engine's store says (the newer of its two). The store may be open. */
typedef struct sbg_region {
    int32_t kind;
    int32_t cube_edge;
    int32_t region_edge;
    int32_t count;            /* of records */
    int64_t generation;
    int64_t x;                /* of the region */
    int64_t y;
    int64_t z;
    int64_t stored;           /* bytes of all records, packed and not */
    int64_t raw;
    const int32_t* present;   /* the numbers of the records there are */
    const int64_t* cubes;     /* of a cube region x, y, z of each; NULL of a column region */
    int32_t both;             /* the other header is valid too */
} sbg_region;

SBG_API const sbg_region* sbg_region_read(const char* path);
SBG_API void sbg_region_drop(const sbg_region* region);
/* The names of a store's files in order, with a '/' after each. A text result. */
SBG_API int32_t sbg_region_files(const char* cubes, char* out, int32_t cap);
/* How many cubes a store has; files that cannot be read have none. */
SBG_API int64_t sbg_region_cube_count(const char* cubes);

typedef struct sbg_store_report {
    int32_t files;
    int32_t cube_files;
    int32_t column_files;
    int32_t block_states;
    int64_t cubes;
    int64_t columns;
    int64_t stored;
    int64_t raw;
    const sbg_saved_text* problems;
    int32_t problem_count;
} sbg_store_report;
/* Looks at the headers and the table of block states of a world's folder. It changes nothing. */
SBG_API const sbg_store_report* sbg_store_check(const char* folder);
SBG_API void sbg_store_report_drop(const sbg_store_report* report);
/* What is wrong with the game's own bytes of a cube (world/chunk/Cube), and with the entities in them. A text result; none when they are fine. */
SBG_API int32_t sbg_cube_bytes_check(sbg_content* content, const void* bytes, int64_t size, char* out, int32_t cap);

/* ---- When a world is saved --------------------------------------------------------------------------------------------------------------- */

enum {
    SBG_AUTOSAVE_SECONDS = 30,
    SBG_SNAPSHOT_SECONDS = 10, /* how long an autosave waits for the thread that owns a player or the world; without an answer it saves the rest */
    SBG_FLUSH_SECONDS = 15,    /* how long a flush waits for the disk */
    SBG_SLOW_SAVE_MS = 5000
};
enum { SBG_SAVE_WORLD = 1, SBG_SAVE_PLAYER = 2, SBG_SAVE_CUBES = 4 }; /* the parts of a save */
enum { SBG_SAVE_ALL = 0, SBG_SAVE_ONLY_CUBES = 1, SBG_SAVE_FLUSH = 2 /* what there is */, SBG_SAVE_AUTO = 3 };

/* Says for one open world what is to be saved and when, for whoever has the threads. From any thread. */
typedef struct sbg_saving sbg_saving;
SBG_API sbg_saving* sbg_saving_create(int64_t now_ms);
SBG_API void sbg_saving_destroy(sbg_saving* saving);
/* Which of the parts that are `there` a save of this kind writes now; 0: none, and it is done. An autosave is refused while another runs, and runs
 * until sbg_saving_auto_end when this was not 0. SBG_ERROR for everything of a world that has no record or no cubes yet. */
SBG_API int32_t sbg_saving_begin(sbg_saving* saving, int32_t kind, int32_t there);
SBG_API void sbg_saving_auto_end(sbg_saving* saving);
SBG_API int32_t sbg_saving_auto_runs(sbg_saving* saving);
/* The time played since the last call, which is counted with it: whoever asks adds it to the record, whether that gets to the disk or not. */
SBG_API int64_t sbg_saving_played(sbg_saving* saving, int64_t now_ms);
/* Between the two nothing is written, and it is no time played: a world behind the main menu. */
SBG_API void sbg_saving_suspend(sbg_saving* saving);
SBG_API void sbg_saving_resume(sbg_saving* saving, int64_t now_ms);
SBG_API int32_t sbg_saving_suspended(sbg_saving* saving);
/* No autosave begins any more. 1 the first time. */
SBG_API int32_t sbg_saving_close(sbg_saving* saving);
SBG_API int32_t sbg_saving_closed(sbg_saving* saving);

#ifdef __cplusplus
}
#endif
