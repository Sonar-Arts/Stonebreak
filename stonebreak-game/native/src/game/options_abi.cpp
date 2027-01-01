// stonebreak/options.h
#include "game/abi.hpp"
#include "game/options.hpp"

using namespace stonebreak;

int32_t sbg_settings(const sbg_setting** out) {
    const auto all = options::settings();
    if (out != nullptr) *out = all.data();
    return static_cast<int32_t>(all.size());
}
int32_t sbg_resolutions(const int32_t** out) {
    const auto all = options::resolutions();
    if (out != nullptr) *out = &all.front().width;
    return static_cast<int32_t>(all.size());
}
int32_t sbg_resolution_index(int32_t width, int32_t height) {
    int32_t i = 0;
    for (const options::Size& s : options::resolutions()) {
        if (s.width == width && s.height == height) return i;
        i++;
    }
    return -1;
}

int32_t sbg_terrain_scale_name(int32_t scale, int32_t described, char* out, int32_t cap) {
    return abi::guard(SBG_ERROR, [&] { return abi::give(std::string_view(options::scale_name(scale, described != 0)), out, cap); });
}
int32_t sbg_terrain_scale_parse(const char* text) {
    return abi::guard(SBG_ERROR, [&] { return options::parse_scale(abi::view(text)).value_or(SBG_NONE); });
}
int32_t sbg_terrain_scale_next(int32_t scale) { return (scale + 1) % SBG_TERRAIN_SCALES; }

float sbg_ease(int32_t easing, float t) {
    return abi::guard(t, [&] { return options::ease(easing, t); });
}
