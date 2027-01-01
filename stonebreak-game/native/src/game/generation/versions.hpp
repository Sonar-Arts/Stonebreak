// What a world's land is made with, chosen when the world is made and kept with it for ever: an old world that went on with new rules would have a
// seam where its explored land ends. Numbers are what saves and the handshake have.
#pragma once

#include "stonebreak/generation.h"

#include <array>
#include <cstdint>
#include <optional>
#include <string>
#include <string_view>

namespace stonebreak::generation {

// ---- Scale and height curve ---------------------------------------------------------------------------------------------------------------------

inline constexpr int32_t SCALES = 3;  // 1:4, 1:2, 1:1
inline constexpr int32_t DEFAULT_SCALE = 0;

// The sea's bands from the waterline down, each with its metres per block, where it ends and how wide it blends: shallows, shelf, the deep.
struct SeaBands {
    double shallow_rate, shallow_base, shallow_blend;
    double shelf_rate, shelf_base, shelf_blend;
    double deep_rate;
    double shore_blend;
};

struct Scale {
    double metres;                // that a block is wide
    std::array<double, 4> rates;  // metres per block of height: ocean, lowland, midland, highland
    std::array<double, 5> knots;  // metres: the lowland's top, the highland's base, half the width of the blends at shore, midland and highland
    SeaBands sea;                 // from the second curve on
};
const Scale& scale(int32_t scale);  // one that is none counts as 1:4

// Height curves, by their numbers. The first has the ocean's rate right up to the shore; the second the sea's bands.
inline constexpr int32_t CURVES = 2;
inline constexpr int32_t CURRENT_CURVE = 2;
inline constexpr int32_t OLDEST_CURVE = 1;  // of worlds saved without one

struct Curve {
    int32_t number;
    std::array<double, 4> rates;  // as in Scale
    std::array<double, 5> knots;
    double shelf_rate, shelf_base, shelf_blend;  // a rate of 0: no such band
    double shallow_rate, shallow_base, shallow_blend;
};
Curve curve(int32_t scale, int32_t number);  // a number that is none counts as the current one

// ---- Climate ------------------------------------------------------------------------------------------------------------------------------------

inline constexpr int32_t LAYOUTS = 3;
inline constexpr int32_t DEFAULT_LAYOUT = 0;
struct Layout {
    std::string_view value;  // the terrain model's word for it
    std::string_view label;
};
const Layout& layout(int32_t layout);  // one that is none counts as belts
std::optional<int32_t> parse_layout(std::string_view text);

// ---- Features and the Standard shape --------------------------------------------------------------------------------------------------------------

using Features = sbg_features;
inline constexpr int32_t FEATURES = 6;
inline constexpr int32_t CURRENT_FEATURES = 5;
const Features& features(int32_t number);  // a number that is none counts as the current one

using Shape = sbg_shape_version;
inline constexpr int32_t SHAPES = 3;
inline constexpr int32_t CURRENT_SHAPE = 3;
const Shape& shape(int32_t number);  // a number that is none counts as the current one

// ---- As they are written ----------------------------------------------------------------------------------------------------------------------------

std::optional<int32_t> parse_curve(std::string_view text);  // "2" or "V2"
std::optional<int32_t> parse_type(std::string_view name);   // SBG_TERRAIN_*, by the names saves have
std::string model_path(std::string_view path);
std::string model_title(std::string_view path, std::string_view content_id);

}  // namespace stonebreak::generation
