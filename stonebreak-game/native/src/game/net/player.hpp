// Packets about players: where they are, what they hold and look like, how they are, what they have learned.
#pragma once

#include "game/net/item_stack.hpp"

#include <cstdint>
#include <string>
#include <string_view>
#include <vector>

namespace stonebreak::net {

// ---- Where a player is and what its body does ---------------------------------------------------------------------------------------------------

// Bits of PlayerStateC2S::flags and PlayerStateS2C::flags.
namespace player_flags {

inline constexpr int32_t SPRINTING = 1 << 0;
inline constexpr int32_t STEALTHED = 1 << 1;
inline constexpr int32_t SWIMMING = 1 << 2;
inline constexpr int32_t AIRBORNE = 1 << 3;
inline constexpr int32_t ON_GROUND = 1 << 4;
inline constexpr int32_t ATTACKING = 1 << 5;
inline constexpr int32_t PARTLY_IN_WATER = 1 << 6;  // the body, not only the eyes
inline constexpr int32_t MINING = 1 << 7;           // the block of the last BlockBreakStartC2S, until this goes
inline constexpr int32_t FLYING = 1 << 8;
inline constexpr int32_t DODGING = 1 << 9;  // nothing hits from when this comes, for as long as a dodge lasts
inline constexpr int32_t LIFESTEAL = 1 << 10;
inline constexpr int32_t DODGE_NOISE = 1 << 11;
inline constexpr int32_t DRAWING_BOW = 1 << 12;
inline constexpr int32_t ACTION_SHIFT = 13;  // two bits: what ATTACKING is
inline constexpr int32_t ACTION_MASK = 3 << ACTION_SHIFT;
inline constexpr int32_t SWING = 1 << 15;  // flips with every new swing

inline constexpr int32_t ACTION_SWING = 0;
inline constexpr int32_t ACTION_USE = 1;
inline constexpr int32_t ACTION_PLACE = 2;
inline constexpr int32_t ACTION_EAT = 3;

constexpr bool has(int16_t flags, int32_t bit) { return (flags & bit) != 0; }
constexpr int32_t action(int16_t flags) { return (flags & ACTION_MASK) >> ACTION_SHIFT; }
constexpr int32_t action_bits(int32_t action) { return (action << ACTION_SHIFT) & ACTION_MASK; }

}  // namespace player_flags

struct PlayerStateC2S {
    double x = 0, y = 0, z = 0;
    float yaw = 0, pitch = 0;
    int16_t flags = 0;
    int8_t gesture = 0;  // of the arm, by its number in figures.h
    int32_t number = 0;  // for a PlayerPositionS2C that refuses it
};

struct PlayerStateS2C {
    int32_t player_id = 0;
    double x = 0, y = 0, z = 0;
    float yaw = 0, pitch = 0;
    int16_t flags = 0;
    int8_t gesture = 0;
};

// Go there.
struct PlayerPositionS2C {
    double x = 0, y = 0, z = 0;
    int32_t refused = 0;  // the report the server did not believe; 0: none, the server moved the player
};

struct PlayerKnockbackS2C {
    float vx = 0, vy = 0, vz = 0;
};

struct PlayerSleepS2C {
    int32_t player_id = 0;
    bool sleeping = false;
    int32_t bed_x = 0, bed_y = 0, bed_z = 0;
    float yaw = 0;
};

struct ViewDistanceC2S {
    int32_t chunks = 0;
    int32_t vertical_blocks = 0;
};

// ---- Who is there and what they look like ---------------------------------------------------------------------------------------------------------

struct PlayerJoinS2C {
    int32_t player_id = 0;
    std::string username;
    double x = 0, y = 0, z = 0;
    std::vector<uint8_t> appearance;  // the record of a look (character.h)
};
struct PlayerLeaveS2C {
    int32_t player_id = 0;
};
struct PlayerHeldItemS2C {
    int32_t player_id = 0;
    int32_t item = 0;
};
struct PlayerAppearanceC2S {
    std::vector<uint8_t> appearance;
    bool offer = false;  // only for somebody who never had one
};
struct PlayerAppearanceS2C {
    int32_t player_id = 0;
    std::vector<uint8_t> appearance;
};

// ---- Health ------------------------------------------------------------------------------------------------------------------------------------------

struct PlayerHealthS2C {
    enum : int8_t { NONE = 0, FALL = 1, CACTUS = 2, MOB = 3, PLAYER = 4, SELF = 5 };
    static constexpr bool is_combat(int8_t cause) { return cause == MOB || cause == PLAYER; }

    int32_t player_id = 0;
    float health = 0, max_health = 0;
    bool dead = false;
    int8_t cause = NONE;  // of the last hit
};

// As EntityDamageC2S, for another player.
struct PlayerDamageC2S {
    int32_t target_player_id = 0;
    float amount = 0;
    int8_t source = 0;
    int8_t type = 0;
    int8_t hit_kind = 0;
    bool crit = false;
};

// Not dead: let me live again. Dead: I give up.
struct PlayerLifeC2S {
    bool dead = false;
    double x = 0, y = 0, z = 0;
};

// What a hit of the player's did.
struct KillCreditS2C {
    int32_t entity_type = 0;
    float damage_dealt = 0;
    bool killed = false;
    int32_t xp_reward = 0;
    int32_t target_network_id = -1;
    int8_t source = 0;
    int8_t hit_kind = 0;
    bool crit = false;
    bool saved = false;              // a saving throw halved it
    double x = 0, y = 0, z = 0;  // where the number appears: the creature may be gone
};

// Something to count that the server decided.
struct StatCreditS2C {
    enum : int8_t { ITEMS_CRAFTED = 0, BASS_CAUGHT = 1 };
    int8_t stat = ITEMS_CRAFTED;
    int32_t amount = 0;
};

// ---- What a player has -------------------------------------------------------------------------------------------------------------------------------

struct HotbarSelectC2S {
    int32_t slot = 0;  // 0 to 255
};
struct ConsumeHeldC2S {
    int32_t item = 0;
    int32_t seq = 0;
};
struct DropItemC2S {
    NetItemStack stack;
    int32_t seq = 0;
};
struct GiveItemS2C {
    NetItemStack stack;
};
struct FishingRodC2S {
    double x = 0, y = 0, z = 0;
    float dx = 0, dy = 0, dz = 0;
    int32_t seq = 0;
};

// One click on a slot.
struct ContainerActionC2S {
    enum Kind : int8_t { FURNACE = 0, WORKBENCH = 1, INVENTORY = 2, CHEST = 3 };
    enum Region : int8_t { NO_REGION = -1, HOTBAR = 0, PACK = 1, FURNACE_INPUT = 2, FURNACE_FUEL = 3, FURNACE_OUTPUT = 4, CHEST_SLOTS = 9, EQUIPMENT = 10 };
    enum Action : int8_t {
        TAKE_ALL = 0,          // slot -> hand
        PUT_ALL = 1,           // hand -> empty slot
        MERGE = 2,             // hand -> slot with the same
        SWAP = 3,              // hand <-> slot
        SPLIT_HALF = 4,        // slot -> hand, the larger half
        TAKE_ONE = 5,          // slot -> hand
        DROP_ONE = 6,          // hand -> slot
        QUICK_MOVE = 7,        // to where the region sends it
        TAKE_OUTPUT = 8,       // what a furnace made -> hand
        GATHER = 10,           // all that is the same -> hand
        SORT = 12,             // the player's own slots
        DEPOSIT_CARRIED = 13,  // hand -> the player's slots, when the screen closes
        DROP_CARRIED = 14,     // hand -> the world
    };  // 9 and 11 are used up, as are regions 5 to 8

    int32_t x = 0, y = 0, z = 0;  // 0, 0, 0 for the player's own slots
    int8_t container_kind = FURNACE;
    int8_t region = NO_REGION, slot = -1;
    int8_t origin_region = NO_REGION, origin_slot = -1;
    int8_t action = TAKE_ALL;
    int16_t count = 0;
    bool shift = false;
    int32_t seq = 0;
};

// Somebody opened or closed the screen of a container.
struct ContainerViewC2S {
    int32_t x = 0, y = 0, z = 0;
    int8_t kind = ContainerActionC2S::CHEST;
    bool open = false;
};

struct CraftC2S {
    std::string recipe_id;
    int32_t count = 0;
};
// What became of each attempt, in the order they were rolled: the slot it went to, or one of these.
struct CraftResultS2C {
    enum : int32_t { FAILED = -1, DROPPED = -2 };

    std::string recipe_id;
    std::vector<int32_t> landings;

    int32_t failed() const;
    int32_t made() const { return static_cast<int32_t>(landings.size()) - failed(); }
};

struct InventoryResyncC2S {};
// All slots, what the hand carries, the selected slot and the held item, as one text.
struct InventorySyncS2C {
    static constexpr int32_t MAX_PAYLOAD = 4096;

    InventorySyncS2C() = default;
    InventorySyncS2C(std::string text, int32_t last);  // what is over MAX_PAYLOAD units is cut off

    std::string payload;
    int32_t ack = 0;  // the last numbered intent the server knew of
};

// ---- What a player is ------------------------------------------------------------------------------------------------------------------------------------

struct CharacterCreationC2S {
    std::vector<uint8_t> json;
};
struct PlayerDataS2C {
    std::vector<uint8_t> json;
};

struct PlayerPrefsC2S {
    static constexpr int32_t MAX_JSON_BYTES = 64 * 1024;
    static bool fits(std::string_view json) { return json.size() <= MAX_JSON_BYTES; }

    int32_t seq = 0;
    bool provisional = false;  // the player may still take back what it spends
    std::string json;          // goes out empty when it does not fit, which the server refuses and answers
};
struct ProgressS2C {
    int32_t ack_seq = 0;
    int32_t level = 0, xp = 0;
    int32_t remaining_cp = 0, remaining_sp = 0, remaining_fp = 0, remaining_ap = 0;
};

}  // namespace stonebreak::net
