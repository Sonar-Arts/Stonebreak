// What Java does with texts and numbers, for data and saves that were written against it. Upper and lower case are ASCII's: every id, state and
// name of the game is.
#pragma once

#include <cstdint>
#include <optional>
#include <string>
#include <string_view>
#include <vector>

namespace stonebreak::java {

std::string_view trim(std::string_view s);   // String.trim: everything up to and with the space
std::string_view strip(std::string_view s);  // String.strip: white space
inline bool blank(std::string_view s) { return strip(s).empty(); }

std::string lower(std::string_view s);
std::string upper(std::string_view s);
bool equals_ignore_case(std::string_view a, std::string_view b);
int compare_ignore_case(std::string_view a, std::string_view b);  // String.CASE_INSENSITIVE_ORDER

// String.split of one plain character: no empty parts at the end, and one part for a text without the separator.
std::vector<std::string_view> split(std::string_view s, char separator);
// The same with limit -1: every part.
std::vector<std::string_view> split_all(std::string_view s, char separator);

std::optional<int32_t> parse_int(std::string_view s);  // Integer.parseInt; nothing where it throws
std::optional<float> parse_float(std::string_view s);  // Float.parseFloat of a plain decimal
std::string to_string(float v);                        // Float.toString
std::string to_string(double v);                       // Double.toString

int32_t to_int(double v);     // the cast (int): clamps, and NaN is 0
int32_t round(float v);       // Math.round
int32_t add(int32_t a, int32_t b);  // wraps
int32_t floor_mod(int32_t a, int32_t b);

}  // namespace stonebreak::java
