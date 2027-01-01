#include "game/generation/versions.hpp"

#include "game/java.hpp"

#include <algorithm>

namespace stonebreak::generation {

namespace {

constexpr std::array<double, 5> KNOTS{600.0, 2000.0, 60.0, 150.0, 300.0};

// 1:4's bands with the rates of the shallows and the shelf times `rate`. The deep's is chosen so that the deepest trench stays over the floor.
constexpr SeaBands sea(double rate, double deep) { return {4.0 * rate, -24.0, 12.0, 6.0 * rate, -300.0, 150.0, deep, 10.0}; }

constexpr Scale SCALE_TABLE[SCALES] = {
    {60.0, {48.0, 16.0, 24.0, 38.0}, KNOTS, sea(1.0, 32.0)},
    {30.0, {24.0, 8.0, 12.0, 19.0}, KNOTS, sea(0.5, 32.0)},
    // A quarter of 1:4's rates up to 2 km, then up to 32 metres a block, so that the summits stay under the top of the world.
    {15.0, {12.0, 4.0, 6.85, 32.0}, {600.0, 2600.0, 60.0, 150.0, 1000.0}, sea(0.25, 48.0)},
};

constexpr Layout LAYOUT_TABLE[LAYOUTS] = {{"belts", "Belts"}, {"zones", "Zones"}, {"latitude", "Latitude"}};

constexpr Features FEATURE_TABLE[FEATURES] = {
    {0, 0, 0, 0, 0, 0, 0},
    {1, 1, 1, 0, 0, 0, 0},
    {2, 1, 1, 1, 0, 0, 0},
    {3, 1, 1, 1, 1, 0, 0},
    {4, 1, 1, 1, 1, 1, 0},
    {5, 1, 1, 1, 1, 1, 1},
};

constexpr Shape SHAPE_TABLE[SHAPES] = {{1, 1, 0, 0}, {2, 2, 1, 1}, {3, 2, 1, 1}};

template <class T, size_t N>
const T& pick(const T (&table)[N], int32_t index, int32_t otherwise) {
    return table[static_cast<size_t>(index >= 0 && index < static_cast<int32_t>(N) ? index : otherwise)];
}

}  // namespace

const Scale& scale(int32_t scale) { return pick(SCALE_TABLE, scale, DEFAULT_SCALE); }

Curve curve(int32_t of_scale, int32_t number) {
    const Scale& s = scale(of_scale);
    Curve c{.number = number == OLDEST_CURVE ? OLDEST_CURVE : CURRENT_CURVE,
            .rates = s.rates,
            .knots = s.knots,
            .shelf_rate = 0.0,
            .shelf_base = s.sea.shelf_base,
            .shelf_blend = s.sea.shelf_blend,
            .shallow_rate = 0.0,
            .shallow_base = s.sea.shallow_base,
            .shallow_blend = s.sea.shallow_blend};
    if (c.number == OLDEST_CURVE) return c;
    c.rates[0] = s.sea.deep_rate;
    c.knots[2] = s.sea.shore_blend;
    c.shelf_rate = s.sea.shelf_rate;
    c.shallow_rate = s.sea.shallow_rate;
    return c;
}

const Layout& layout(int32_t layout) { return pick(LAYOUT_TABLE, layout, DEFAULT_LAYOUT); }

std::optional<int32_t> parse_layout(std::string_view text) {
    const std::string_view word = java::trim(text);
    for (int32_t i = 0; i < LAYOUTS; i++) {
        // Label and name are the same word.
        if (java::equals_ignore_case(word, layout(i).value)) return i;
    }
    return std::nullopt;
}

const Features& features(int32_t number) { return pick(FEATURE_TABLE, number, CURRENT_FEATURES); }

const Shape& shape(int32_t number) { return pick(SHAPE_TABLE, number - 1, CURRENT_SHAPE - 1); }

std::optional<int32_t> parse_curve(std::string_view text) {
    const std::string_view word = java::trim(text);
    const auto known = [](int32_t number) { return number >= OLDEST_CURVE && number <= CURVES ? std::optional(number) : std::nullopt; };
    if (const auto number = java::parse_int(word)) return known(*number);
    for (int32_t number = 1; number <= CURVES; number++) {
        if (java::equals_ignore_case(word, "V" + std::to_string(number))) return number;
    }
    return std::nullopt;
}

std::optional<int32_t> parse_type(std::string_view name) {
    const std::string_view word = java::trim(name);
    if (java::equals_ignore_case(word, "STANDARD")) return SBG_TERRAIN_STANDARD;
    if (java::equals_ignore_case(word, "DIFFUSION")) return SBG_TERRAIN_MODEL;  // what the model was when worlds began to say it
    return std::nullopt;
}

std::string model_path(std::string_view path) {
    std::string kept(java::trim(path));
    std::ranges::replace(kept, '\\', '/');
    return kept;
}

std::string model_title(std::string_view path, std::string_view content_id) {
    if (path.ends_with('/')) path.remove_suffix(1);
    const size_t slash = path.rfind('/');
    std::string title(slash == std::string_view::npos ? path : path.substr(slash + 1));
    return content_id.empty() ? title : title + " (" + std::string(content_id.substr(0, 12)) + ")";
}

}  // namespace stonebreak::generation
