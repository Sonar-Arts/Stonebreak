/* Items in use (#479): stacks, inventories, tools, weapons, food and the dice of combat. */
#pragma once

#include "stonebreak/content.h"
#include "stonebreak/blocks.h"

#ifdef __cplusplus
extern "C" {
#endif

/* ---- Stacks ------------------------------------------------------------------------------------------------------------------------------
 * An item is its number, a block's or an item's. A stack is empty when it has no count or is air, 0. `state` is one of the file's states or NULL:
 * the usual one, and both are the same for stacking. */

typedef struct sbg_stack {
    int32_t item;
    int32_t count;
    const char* state;
} sbg_stack;

/* The most of an item in one stack. */
SBG_API int32_t sbg_stack_most(sbg_content* content, int32_t item);
SBG_API int32_t sbg_stack_states_match(sbg_content* content, int32_t item, const char* a, const char* b);
/* The state that counts: the item's usual one for none. A text result. */
SBG_API int32_t sbg_stack_state(sbg_content* content, int32_t item, const char* state, char* out, int32_t cap);

/* As block states and packets have it: "<B|I>:<number>:<count>[:<state>]", empty "B:0:0". A state with other than plain words is left out. */
SBG_API int32_t sbg_stack_encode(sbg_content* content, const sbg_stack* stack, char* out, int32_t cap);
/* What cannot be read is an empty stack. The state is written to `state`, which has room for `cap`, and out->state points to it. */
SBG_API int32_t sbg_stack_decode(sbg_content* content, const char* text, sbg_stack* out, char* state, int32_t cap);

/* Moves as much of `from` as fits into the slots: onto stacks of the same first, then into empty ones. Changes the counts, and gives slots that
 * were empty the item and the state pointer of `from`. 1 when anything moved. */
SBG_API int32_t sbg_stacks_fill(sbg_content* content, sbg_stack* slots, int32_t count, sbg_stack* from);
/* Joins what stacks and orders it by category, name and state; the empty ones come last. The state pointers are those that were there. */
SBG_API int32_t sbg_stacks_sort(sbg_content* content, sbg_stack* slots, int32_t count);

/* ---- Inventories: 9 slots of the hotbar, 27 of the pack, 10 worn ------------------------------------------------------------------------- */

enum { SBG_HOTBAR = 9, SBG_PACK = 27, SBG_WORN = 10, SBG_SLOTS = 46, SBG_FIRST_WORN = 36 };

typedef struct sbg_inventory sbg_inventory;
typedef struct sbg_slot {
    int32_t item;
    int32_t count;
} sbg_slot;

SBG_API sbg_inventory* sbg_inventory_create(sbg_content* content);
SBG_API void sbg_inventory_destroy(sbg_inventory* inventory);
/* All SBG_SLOTS as they are, to read at any time and from any thread; only the calls below change them. */
SBG_API const sbg_slot* sbg_inventory_slots(const sbg_inventory* inventory);
SBG_API int32_t sbg_inventory_state(const sbg_inventory* inventory, int32_t slot, char* out, int32_t cap);
SBG_API int32_t sbg_inventory_set(sbg_inventory* inventory, int32_t slot, const sbg_stack* stack);

/* What a call did to the slots, for a host with objects for them. `replaced`: the slots (bit = slot) that have another stack now, and not only another
 * count. `from`, `to`: a whole stack that went from one slot to another; -1: none. */
typedef struct sbg_slot_change {
    uint64_t replaced;
    int32_t from;
    int32_t to;
} sbg_slot_change;

/* Puts a stack in: onto stacks of the same (hotbar, then pack), then into empty slots. Returns how many are left over. Without `apply` it only
 * says what it would do. */
SBG_API int32_t sbg_inventory_add(sbg_inventory* inventory, const sbg_stack* stack, int32_t apply, sbg_slot_change* change);
/* Takes so many of an item out: from the selected slot, the hotbar, the pack. When that empties the selected slot, the next stack of the same moves
 * there. 1 when all of them were there; what there was is gone in any case. */
SBG_API int32_t sbg_inventory_remove(sbg_inventory* inventory, int32_t item, int32_t count, sbg_slot_change* change);
/* In the hotbar and the pack. Always an answer, never SBG_ERROR: a count somebody set below zero counts as it is, so -1 is a number here. */
SBG_API int32_t sbg_inventory_count(const sbg_inventory* inventory, int32_t item);
SBG_API int32_t sbg_inventory_selected(const sbg_inventory* inventory);
/* 1 when another slot is selected now; a slot that is none of the hotbar's changes nothing. */
SBG_API int32_t sbg_inventory_select(sbg_inventory* inventory, int32_t slot);
/* Sorts the hotbar (0) or the pack (1) on its own. Returns the hotbar slot to select, so that the same item stays in hand. */
SBG_API int32_t sbg_inventory_sort(sbg_inventory* inventory, int32_t pack);

/* Whether an item may be worn in a slot, 0 .. SBG_WORN - 1. */
SBG_API int32_t sbg_worn_accepts(sbg_content* content, int32_t worn, int32_t item);

/* Buckets. `held` is the stack in the selected slot: one changes its state there; of more, one is given up in the new state, which must have room.
 * 1, or 0 when it has none; without `apply` it only says so. */
SBG_API int32_t sbg_bucket_convert(sbg_inventory* inventory, const sbg_stack* held, const char* state, int32_t apply, sbg_slot_change* change);

/* What a new character has. Returns how many there are. */
SBG_API int32_t sbg_starting_items(sbg_content* content, sbg_rolled* out, int32_t cap);

/* ---- Items ------------------------------------------------------------------------------------------------------------------------------- */

/* By what a player types: "GRASS", "Wooden Pickaxe", "wooden_pickaxe". The number, or SBG_NONE. */
SBG_API int32_t sbg_item_find(sbg_content* content, const char* name);
/* "stonebreak:stone" without the first word, if it is that. A text result. */
SBG_API int32_t sbg_item_typed_name(const char* name, char* out, int32_t cap);
/* 1 when there is a picture or a model to show for it. */
SBG_API int32_t sbg_item_has_icon(sbg_content* content, int32_t item);

typedef struct sbg_food {
    float heal;          /* health for a player; 0: it is no food */
    int32_t goblins;     /* how many one of it feeds; 0: it is no meat */
    int32_t cooked;
    int32_t becomes;     /* on a fire; 0: nothing */
} sbg_food;
SBG_API int32_t sbg_item_food(sbg_content* content, int32_t item, sbg_food* out); /* 1, or 0 for no food */

/* An item that is drawn as a model instead of its picture. */
typedef struct sbg_item_model {
    const char* model;   /* the entity's object id */
    float icon_center_y;
    float icon_radius;
    float hand_scale;
    float hand_yaw;      /* degrees */
} sbg_item_model;
SBG_API int32_t sbg_item_model_of(sbg_content* content, int32_t item, sbg_item_model* out);

/* ---- In a hand --------------------------------------------------------------------------------------------------------------------------- */

enum { /* also the player graph's heldKind */
    SBG_HELD_NONE = 0, SBG_HELD_BLOCK = 1, SBG_HELD_TOOL = 2, SBG_HELD_ITEM = 3, SBG_HELD_MODEL = 4, SBG_HELD_TWO_HANDED = 5, SBG_HELD_BOW = 6,
    SBG_HELD_KINDS = 7
};
SBG_API int32_t sbg_item_held_kind(sbg_content* content, int32_t item);

/* The file of default grips (held/held_grips.json): one for each kind but none. NULL when it is malformed. */
typedef struct sbg_grips {
    const sbg_held* of[7]; /* by SBG_HELD_* */
} sbg_grips;
SBG_API const sbg_grips* sbg_grips_read(const char* json);
SBG_API void sbg_grips_drop(const sbg_grips* grips);

/* ---- Mining ------------------------------------------------------------------------------------------------------------------------------ */

/* The hardness of a block for a tool, NULL for a hand: multiplied when the material is one of the tool's and its tier is enough, and never so low
 * that it breaks at once. */
SBG_API float sbg_tool_hardness(const sbg_tool* tool, const char* material, int32_t required_tier, float hardness);
SBG_API float sbg_tool_factor(const sbg_tool* tool, const char* material, int32_t required_tier);
/* The same for a block and an item (0: a hand). */
SBG_API float sbg_item_tool_factor(sbg_content* content, int32_t item, int32_t block);
SBG_API float sbg_item_tool_hardness(sbg_content* content, int32_t item, int32_t block, float hardness);
/* How long it takes to break a block with this in hand: client and server go by it. */
SBG_API float sbg_break_seconds(sbg_content* content, int32_t item, int32_t block);

/* ---- Dice and weapons -------------------------------------------------------------------------------------------------------------------- */

/* 0, or SBG_ERROR for dice that cannot be. */
SBG_API int32_t sbg_dice_make(int32_t count, int32_t sides, float bonus, sbg_dice* out);
SBG_API int32_t sbg_dice_parse(const char* notation, sbg_dice* out);
SBG_API int32_t sbg_dice_text(const sbg_dice* dice, char* out, int32_t cap);
/* The dice nearest to an average that is computed and not authored. */
SBG_API void sbg_dice_near(float average, sbg_dice* out);
SBG_API float sbg_dice_roll(const sbg_dice* dice, int32_t crit, const sbg_random* random);
SBG_API float sbg_dice_most(const sbg_dice* dice, int32_t crit);
SBG_API float sbg_dice_average(const sbg_dice* dice);

typedef struct sbg_hit {
    float amount;
    int32_t crit;
} sbg_hit;
#define SBG_CRIT_CHANCE 0.10f
/* One attack; `bonus_crit` is added to the chance of a critical hit. */
SBG_API int32_t sbg_roll_attack(const sbg_dice* dice, float bonus_crit, const sbg_random* random, sbg_hit* out);
/* A spell's hit, and one of many that repeat and are never critical, by their average and a flat bonus. */
SBG_API int32_t sbg_roll_spell(float average, int32_t bonus, const sbg_random* random, sbg_hit* out);
SBG_API int32_t sbg_roll_tick(float average, int32_t bonus, const sbg_random* random, sbg_hit* out);
/* 1d20 and the modifier against dc: 1 when it is saved. */
SBG_API int32_t sbg_roll_save(int32_t dc, int32_t modifier, const sbg_random* random);
/* What a saving throw leaves of a hit. */
SBG_API float sbg_hit_halved(float amount);

enum { SBG_UNARMED = 0, SBG_ONE_HANDED = 1, SBG_TWO_HANDED = 2, SBG_RANGED = 3 };
enum { SBG_SLASHING = 0, SBG_PIERCING = 1, SBG_BLUNT = 2, SBG_FIRE = 3, SBG_ARCANE = 4, SBG_UNTYPED = 5 };
typedef struct sbg_weapon_stats {
    int32_t group;
    int32_t damage_type;
    sbg_dice dice;
    float swing_seconds;
} sbg_weapon_stats;
/* 1, or 0 for an item that is no weapon and hits like a fist, whose stats are written then. */
SBG_API int32_t sbg_item_weapon(sbg_content* content, int32_t item, sbg_weapon_stats* out);
/* "Sword (One-Handed, Slashing, 1d6)", or the name alone. A text result. */
SBG_API int32_t sbg_item_tooltip(sbg_content* content, int32_t item, char* out, int32_t cap);

#ifdef __cplusplus
}
#endif
