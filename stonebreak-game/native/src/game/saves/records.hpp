// What is saved of a world, a player and an entity: plain values, and the text each is on disk. What a file lacks or has broken is said at read.
#pragma once

#include "game/content.hpp"
#include "game/saves/blobs.hpp"
#include "game/saves/time.hpp"
#include "stonebreak/saves.h"

#include <array>
#include <cstdint>
#include <map>
#include <optional>
#include <set>
#include <string>
#include <string_view>
#include <vector>

namespace stonebreak::saves {

using Names = std::set<std::string, std::less<>>;
template <class T>
using Counts = std::map<std::string, T, std::less<>>;

// ---- a world: metadata.json, and world.json as it was made -----------------------------------------------------------------------------------

struct WorldRecord {
    int64_t seed = 0;
    std::string name;
    std::array<double, 3> spawn{0, 100, 0};
    bool explicit_spawn = false;
    LocalTime created;
    LocalTime last_played;
    int64_t played_ms = 0;
    int64_t ticks = 6000;  // noon
    bool cheats = false;
    bool pvp = false;
    int64_t weather_seconds = 0;
    int32_t weather = SBG_WEATHER_AUTO;
    std::vector<sbg_weather_zone> zones;
    int32_t format = SBG_SAVE_FORMAT;
    int32_t generator = SBG_TERRAIN_STANDARD;
    int32_t terrain_scale = SBG_DEFAULT_TERRAIN_SCALE;
    int32_t climate = SBG_DEFAULT_CLIMATE_LAYOUT;
    int32_t height_curve = SBG_OLDEST_CURVE;
    int32_t features = SBG_OLDEST_FEATURES;
    int32_t standard_shape = SBG_OLDEST_SHAPE;
    std::string model;
    std::string model_id;
    int64_t min_y = SBG_MIN_Y;
    int64_t max_y = SBG_MAX_Y;
    int32_t cube_edge = SBG_SAVE_CUBE_EDGE;
    Blobs blobs;

    // Seed, name and times have to be there, or it throws Error. What came later has the value it had for the worlds before it.
    static WorldRecord read(std::string_view bytes);
    std::string text() const;
};

// Why this game cannot open such a world, for the player to read; nothing when it can. With a folder, also by what is in it.
std::optional<std::string> refusal(int32_t format, int64_t min_y, int64_t max_y, int32_t cube_edge, const std::string& folder);

// ---- a player: player.json, players/<name>.json, and the packets that carry one ----------------------------------------------------------------

struct SavedStack {
    int32_t item = 0;
    int32_t count = 0;
    std::optional<std::string> state;
};

struct SavedSpell {
    std::vector<int32_t> runes;    // SBG_RUNE_*; none: no spelling
    std::vector<int32_t> origins;  // of each, SBG_RUNE_FRESH, SBG_RUNE_STABILIZED, or SBG_NONE where none is inscribed
};

struct SavedRunes {
    std::array<int32_t, SBG_RUNES> fresh{};
    std::array<int32_t, SBG_RUNES> stable{};
    std::vector<SavedSpell> slots = std::vector<SavedSpell>(SBG_SPELL_SLOTS);
    int64_t last_rest = -1;  // the day; -1: never
    int32_t cantrip = SBG_RUNE_FIRE;
};

struct PlayerRecord {
    std::array<double, 3> position{0, 100, 0};
    std::array<float, 2> rotation{};  // yaw, pitch
    float health = 20;
    bool flight = false;
    bool flying = false;
    bool spectator = false;
    int32_t game_mode = 1;
    int32_t hotbar = 0;
    LocalTime saved;
    std::optional<std::string> world;
    std::optional<std::string> secret;
    std::optional<std::string> look;  // a JSON object
    std::optional<std::array<double, 3>> vehicle;
    std::vector<SavedStack> slots = std::vector<SavedStack>(SBG_FIRST_WORN);
    std::vector<SavedStack> worn = std::vector<SavedStack>(SBG_WORN);

    std::optional<std::string> character;  // the class
    std::optional<std::vector<std::string>> class_order;
    int32_t cp = 100, sp = 100, fp = 100, ap = 27;
    Counts<int32_t> ability_cp;
    Counts<int32_t> skills;
    Names feats;
    std::array<int32_t, 6> scores{10, 10, 10, 10, 10, 10};
    int32_t level = 1;
    int32_t xp = 0;

    int64_t entities_killed = 0;
    double damage_dealt = 0;
    double distance = 0, walked = 0, sprinted = 0, in_air = 0;
    double seconds_in_air = 0, seconds_fishing = 0;
    int64_t bass_caught = 0;
    int64_t items_crafted = 0;
    Counts<int64_t> kills;
    Counts<Names> variants;
    Names weaknesses;
    SavedRunes runes;
    Blobs blobs;

    // Everything but the slots may be missing or broken and has its usual value then, with a line in the log. Slots that do not read throw Error:
    // the next save would leave them empty. `now` is for a file that does not say when it was saved.
    static PlayerRecord read(std::string_view bytes, LocalTime now);
    std::string text() const;
};

// A JSON object as one line; nothing when the text is none.
std::optional<std::string> look_of(std::string_view json);
// The "appearance" of a player's file, the same way.
std::optional<std::string> saved_look(std::string_view bytes);

// ---- an entity of a cube -------------------------------------------------------------------------------------------------------------------------

struct SavedValue {
    int32_t kind = SBG_VALUE_NONE;
    int32_t whole = 0;
    float real = 0;
    std::string text;
};

struct EntityRecord {
    int32_t type = 0;
    std::array<double, 3> position{};
    std::array<float, 3> velocity{};
    std::array<float, 3> rotation{};
    float health = 10;
    float most_health = 10;
    float age = 0;
    bool alive = true;
    std::map<std::string, SavedValue, std::less<>> values;  // what its type keeps besides
    Blobs blobs;

    static EntityRecord read(const Content& content, std::string_view bytes);
    std::string text() const;
};

// Their names in the order of their numbers, which packets carry too.
const std::vector<std::string_view>& entity_types();
std::optional<int32_t> entity_type(std::string_view name);

// The "entities" section of a cube: how many, and for each its length and its text, big-endian. None: nothing, and the cube has no such section.
std::optional<std::string> write_entities(const std::vector<EntityRecord>& all);
std::optional<std::string> join_entities(const std::vector<std::string>& texts);  // of records that are texts already
std::vector<std::string_view> split_entities(std::string_view section);           // as they are, unread; throws Error for a damaged section
std::vector<EntityRecord> read_entities(const Content& content, std::string_view section);

}  // namespace stonebreak::saves
