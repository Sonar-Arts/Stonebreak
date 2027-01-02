// Packets of the land, its blocks, its time and its weather.
#pragma once

#include "game/world/positions.hpp"
#include "stonebreak/weather.h"

#include <cstdint>
#include <memory>
#include <string>
#include <vector>

namespace stonebreak::net {

// ---- What a player does to blocks ------------------------------------------------------------------------------------------------------------------

// A block placed or broken.
struct BlockChangeC2S {
    static constexpr int32_t MAX_STATE = 96;

    int32_t x = 0, y = 0, z = 0;
    int16_t block = 0;
    int16_t was = 0;    // what the client saw there; 0: it does not say
    std::string state;  // what the client proposes for a block that depends on where it was clicked, or the half of a cell that is meant
    int32_t seq = 0;
};

struct BlockBreakStartC2S {
    int32_t x = 0, y = 0, z = 0;
};

// A door, soil under a hoe, a stalagmite under a bucket of water.
struct BlockToggleC2S {
    int32_t x = 0, y = 0, z = 0;
    int32_t seq = 0;
};

// How many layers of snow are to lie there; 0: none are counted.
struct SnowLayerC2S {
    int32_t x = 0, y = 0, z = 0;
    int8_t layers = 0;
    int32_t seq = 0;
};

// ---- What became of blocks -------------------------------------------------------------------------------------------------------------------------

struct BlockChangeS2C {
    int64_t x = 0, y = 0, z = 0;
    int16_t block = 0;
};

// Changes of a section of 16 x 16 x 16 blocks, each (place << 16 | block), place = x << 8 | y << 4 | z within it.
struct MultiBlockChangeS2C {
    int64_t section_x = 0, section_y = 0, section_z = 0;
    std::vector<int32_t> packed;
};

// The same with snow layers or water values in place of blocks.
struct BlockMetaS2C {
    enum : int8_t { SNOW_LAYERS = 1, WATER_LEVEL = 2 };

    int64_t section_x = 0, section_y = 0, section_z = 0;
    int8_t kind = 0;
    std::vector<int32_t> packed;
};

struct BlockStateS2C {
    static constexpr int32_t MAX_STATE = 512;

    int64_t x = 0, y = 0, z = 0;
    std::string state;
    int32_t ack = 0;  // the last thing the server did for who gets this at that block
};

// Words for the numbers of states that cubes carry. Every number is told before anything that has it.
struct BlockStateNamesS2C {
    static constexpr int32_t MAX_NAMES = 1024;
    static constexpr int32_t MAX_TEXT = 512;

    int32_t first_id = 1;
    std::vector<std::string> names;
};

// ---- Cubes -----------------------------------------------------------------------------------------------------------------------------------------

inline constexpr int32_t MAX_LISTED_CUBES = 1024;

struct CubeRequestC2S {
    std::vector<CubePos> cubes;
};
struct CubeUnloadC2S {
    std::vector<CubePos> cubes;
};
// The client's cubes as checksums of their bytes, one for each.
struct CubeHashesC2S {
    std::vector<CubePos> cubes;
    std::vector<int32_t> hashes;
};
// How much the client has taken in since the last one, and how much it can take per tick.
struct CubeAckC2S {
    static constexpr int32_t MAX_PROCESSED = 1 << 20;

    int32_t processed_cubes = 0;
    int32_t processed_kib = 0;
    float desired_cubes_per_tick = 0;
};

// Encoded once for everybody who gets them. nullptr counts as no bytes.
using SharedBytes = std::shared_ptr<const std::vector<uint8_t>>;

struct CubeDataS2C {
    static constexpr int32_t MAX_RAW_BYTES = 4 * 1024 * 1024;
    static constexpr int32_t MAX_COLUMNS = 4096;
    static constexpr int32_t MAX_CUBES = 4096;
    static constexpr int32_t MAX_RECORD_BYTES = 1024 * 1024;
    static constexpr int32_t MAX_STATES = 32 * 32 * 32;
    static constexpr int32_t MAX_STATE = 4096;

    // Where the land of a column of cubes ends and what is known to be air. Columns come first: a client knows nothing of a cube without one.
    struct Column {
        int64_t x = 0, z = 0;
        SharedBytes bytes;
    };
    // A state that is more than a number: what lies in a furnace.
    struct State {
        int32_t cell = 0;
        std::string value;
    };
    struct Cube {
        CubePos at;
        SharedBytes bytes;
        std::vector<State> states;

        int32_t payload_bytes() const;  // about how long it is
    };

    std::vector<Column> columns;
    std::vector<Cube> cubes;

    int32_t raw_size() const;
};

// ---- The rest of the world ---------------------------------------------------------------------------------------------------------------------------

// The sound of something no other packet tells of.
struct SoundEventS2C {
    enum : int8_t { BLOCK = 0, ENTITY = 1 };
    static constexpr int32_t MAX_EVENT = 32;

    int8_t subject = BLOCK;
    int32_t subject_id = 0;  // a block or a type of entity
    std::string event;
    double x = 0, y = 0, z = 0;
};

struct TimeSetC2S {
    int64_t ticks = 0;
};
struct TimeSyncS2C {
    int64_t ticks = 0;
    float speed = 1;
    bool frozen = false;
};

// Modes are SBG_WEATHER_*; a number that is none reads as SBG_WEATHER_AUTO.
struct WeatherSetC2S {
    int32_t mode = SBG_WEATHER_AUTO;
    bool world = false;  // everywhere, or around the player
};
struct WeatherSyncS2C {
    double seconds = 0;
    int32_t mode = SBG_WEATHER_AUTO;
    std::vector<sbg_weather_zone> zones;
};

struct CheatsSetC2S {
    bool enabled = false;
};
struct CheatsStateS2C {
    bool enabled = false;
};
struct PvpStateS2C {
    bool enabled = false;
};

// What the goblins nearby are up to, as cards to show. Not active: show none any more.
struct GoblinWatchS2C {
    static constexpr int32_t MAX_CARDS = 32;  // more are left out, as are rows; longer texts are cut
    static constexpr int32_t MAX_ROWS = 64;
    static constexpr int32_t MAX_TEXT = 96;

    struct Row {
        bool section = false;  // a heading: a label alone
        std::string label;
        std::string value;
        int32_t tone = 0;  // 0 plain, 1 good, 2 a warning, 3 bad, 4 dim
    };
    struct Card {
        std::string title;
        std::vector<Row> rows;
    };

    bool active = false;
    std::vector<Card> cards;
};

}  // namespace stonebreak::net
