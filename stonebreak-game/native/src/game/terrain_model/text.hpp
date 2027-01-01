// Numbers and texts the way the Java of the terrain model had them, where game/java.hpp and java_math.hpp do not say it already.
#pragma once

#include <cstdint>
#include <optional>
#include <string>
#include <string_view>
#include <vector>

namespace stonebreak::terrain {

std::string fixed(double v, int decimals);  // String.format("%.1f"): rounds the shortest digits that name the number, halves up
std::optional<int64_t> parse_long(std::string_view s);     // Long.parseLong
std::optional<int64_t> decode_long(std::string_view s);    // Long.decode: 0x10, #10 and 010 too
std::vector<std::string_view> lines(std::string_view s);   // String.lines
std::string json_text(std::string_view s);                 // in quotes; only quotes and backslashes are escaped

}  // namespace stonebreak::terrain
