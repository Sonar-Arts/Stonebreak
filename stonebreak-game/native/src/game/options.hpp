// The player's settings as the game declares them, and the small choices that have names.
#pragma once

#include "stonebreak/options.h"

#include <optional>
#include <span>
#include <string>
#include <string_view>

namespace stonebreak::options {

// A native host gives them to a mason::host store; Java gives them to its own.
std::span<const sbg_setting> settings();

struct Size {
    int32_t width;
    int32_t height;
};
std::span<const Size> resolutions();

std::string scale_name(int32_t scale, bool described);
std::optional<int32_t> parse_scale(std::string_view text);

float ease(int32_t easing, float t);

}  // namespace stonebreak::options
