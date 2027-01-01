// Texts and numbers of save files, as the Java that wrote and read them first had them.
#pragma once

#include "game/json.hpp"

#include <cstdint>
#include <optional>
#include <string>
#include <string_view>

namespace stonebreak::saves {

// new String(bytes, UTF_8): every broken sequence becomes one U+FFFD, and what is broken is decided the way Java does.
std::string repaired(std::string_view utf8);

bool blank(std::string_view s);   // String.isBlank, with the white space of every script
inline bool space(char c) { return c == ' ' || (c >= '\t' && c <= '\r'); }  // \s of a pattern

// Between the quotes of a file of ours. Tabs and the rest stay as they are.
void escape(std::string& out, std::string_view s);

// Double.toString and Float.toString. The smallest numbers keep two digits where one would do: 4.9E-324.
std::string number(double v);
std::string number(float v);

// Double.parseDouble and Float.parseFloat of digits with a point and an exponent, nothing around them. Too large is infinite, too small is 0.
std::optional<double> parse_double(std::string_view s);
std::optional<float> parse_float(std::string_view s);

// Integer.parseInt and Long.parseLong; they throw Error with Java's words.
int32_t to_int(std::string_view digits);
int64_t to_long(std::string_view digits);
int64_t to_long(double v);  // the cast (long): clamps, and NaN is 0

std::string base64(std::string_view bytes);
std::optional<std::string> from_base64(std::string_view text);

// JSON on one line, as Jackson writes a tree.
std::string jackson(const Json& v);
void jackson_text(std::string& out, std::string_view s);  // a text or a name in it, with its quotes

}  // namespace stonebreak::saves
