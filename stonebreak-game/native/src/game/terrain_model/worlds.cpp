#include "game/terrain_model/worlds.hpp"

#include "game/generation/versions.hpp"
#include "game/java.hpp"

#include <algorithm>
#include <cmath>

namespace stonebreak::terrain {

namespace {

constexpr double kModelMetres = 30.0;  // that one of its pixels is wide

int32_t or_default(int32_t v, int32_t otherwise, int32_t count) { return v >= 0 && v < count ? v : otherwise; }
int32_t scale_of(int32_t v) { return or_default(v, generation::DEFAULT_SCALE, generation::SCALES); }
int32_t layout_of(int32_t v) { return or_default(v, generation::DEFAULT_LAYOUT, generation::LAYOUTS); }
int32_t curve_of(int32_t v) { return v >= 1 && v <= generation::CURVES ? v : generation::CURRENT_CURVE; }

}  // namespace

int32_t world_number(int32_t scale, int32_t layout, int32_t curve) {
    return ((curve_of(curve) - 1) * generation::LAYOUTS + layout_of(layout)) * generation::SCALES + scale_of(scale);
}

std::string world_config(int32_t scale, int32_t layout, int32_t curve) {
    const generation::Curve c = generation::curve(scale_of(scale), curve_of(curve));
    const double metres = generation::scale(scale_of(scale)).metres;
    const double pixels = metres / kModelMetres;
    std::string out = "{";
    const auto field = [&](const char* name, const std::string& value) { out += std::string(out.size() > 1 ? "," : "") + "\"" + name + "\":" + value; };
    const auto number = [&](const char* name, double value) { field(name, java::to_string(value)); };
    field("world_height", std::to_string(SBG_MAX_Y));
    field("min_y", std::to_string(SBG_MIN_Y));
    field("sea_level", std::to_string(SBG_SEA_LEVEL));
    number("horizontal_m", metres);
    field("downscale", pixels == std::rint(pixels) ? std::to_string(java::to_int(pixels)) : java::to_string(pixels));
    field("tile_size", std::to_string(SBG_TILE_SIZE));
    number("ocean_m_per_block", c.rates[0]);
    number("lowland_m_per_block", c.rates[1]);
    number("midland_m_per_block", c.rates[2]);
    number("highland_m_per_block", c.rates[3]);
    number("lowland_top_m", c.knots[0]);
    number("highland_base_m", c.knots[1]);
    number("shore_blend_m", c.knots[2]);
    number("midland_blend_m", c.knots[3]);
    number("highland_blend_m", c.knots[4]);
    field("climate_layout", "\"" + std::string(generation::layout(layout_of(layout)).value) + "\"");
    field("curve_version", std::to_string(c.number));
    number("shelf_m_per_block", c.shelf_rate);
    number("shelf_base_m", c.shelf_base);
    number("shelf_blend_m", c.shelf_blend);
    number("shallow_m_per_block", c.shallow_rate);
    number("shallow_base_m", c.shallow_base);
    number("shallow_blend_m", c.shallow_blend);
    return out + "}";
}

std::vector<std::string> world_configs() {
    std::vector<std::string> out;
    for (int32_t c = 1; c <= generation::CURVES; c++) {
        for (int32_t l = 0; l < generation::LAYOUTS; l++) {
            for (int32_t s = 0; s < generation::SCALES; s++) out.push_back(world_config(s, l, c));
        }
    }
    return out;
}

sbg_tile_rule beach(int32_t scale, int32_t curve) {
    constexpr double wide = 60.0, high = 30.0;
    if (scale < 0 || curve_of(curve) == generation::OLDEST_CURVE) return {1, 8, 0, 0, 0};
    const generation::Scale& s = generation::scale(scale_of(scale));
    const auto round = [](double v) { return java::to_int(std::floor(v + 0.5)); };
    return {std::max(1, round(wide / s.metres)), std::max(2, round(high / s.rates[1])), 1, 0, 0};
}

}  // namespace stonebreak::terrain
