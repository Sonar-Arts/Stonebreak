#include "game/saves/text.hpp"

#include "game/error.hpp"
#include "game/java.hpp"

#include <array>
#include <charconv>
#include <cmath>
#include <limits>
#include <system_error>

namespace stonebreak::saves {

void jackson_text(std::string& out, std::string_view s) {
    out += '"';
    for (const char c : s) {
        switch (c) {
            case '"': out += "\\\""; break;
            case '\\': out += "\\\\"; break;
            case '\b': out += "\\b"; break;
            case '\t': out += "\\t"; break;
            case '\n': out += "\\n"; break;
            case '\f': out += "\\f"; break;
            case '\r': out += "\\r"; break;
            default:
                if (static_cast<unsigned char>(c) < 0x20) {
                    out += "\\u00";
                    out += "0123456789ABCDEF"[c >> 4];
                    out += "0123456789ABCDEF"[c & 15];
                } else {
                    out += c;
                }
        }
    }
    out += '"';
}

namespace {

constexpr std::string_view kBroken = "\xEF\xBF\xBD";

bool follows(int b) { return (b & 0xC0) == 0x80; }

// How many bytes of a broken sequence go together. `s` starts with its first byte.
size_t broken3(const unsigned char* s) { return (s[0] == 0xE0 && (s[1] & 0xE0) == 0x80) || !follows(s[1]) ? 1 : 2; }
bool no_second4(int b1, int b2) { return (b1 == 0xF0 && (b2 < 0x90 || b2 > 0xBF)) || (b1 == 0xF4 && (b2 & 0xF0) != 0x80) || !follows(b2); }
size_t broken4(const unsigned char* s) {
    if (s[0] > 0xF4 || no_second4(s[0], s[1])) return 1;
    return follows(s[2]) ? 3 : 2;
}

// Whether a number outside the range is a small one: by the place of its first digit that is not 0.
bool tiny(std::string_view s) {
    int64_t place = 0, exponent = 0;
    bool point = false, started = false;
    size_t i = s.starts_with('-') ? 1 : 0;
    for (; i < s.size() && s[i] != 'e' && s[i] != 'E'; i++) {
        if (s[i] == '.') {
            point = true;
        } else if (s[i] == '0' && !started) {
            if (point) place--;
        } else {
            started = true;
            if (!point) place++;
        }
    }
    if (i < s.size()) {
        std::string_view e = s.substr(i + 1);
        const bool minus = e.starts_with('-');
        if (minus || e.starts_with('+')) e.remove_prefix(1);
        constexpr int64_t kFar = 1 << 30;
        if (std::from_chars(e.data(), e.data() + e.size(), exponent).ec != std::errc() || exponent > kFar) exponent = kFar;
        if (minus) exponent = -exponent;
    }
    return place + exponent <= 0;
}

template <class T>
std::optional<T> decimal(std::string_view s) {
    if (s.empty() || s.find_first_not_of("0123456789.-+eE") != std::string_view::npos) return std::nullopt;
    T v = 0;
    const auto [end, error] = std::from_chars(s.data(), s.data() + s.size(), v);
    if (end != s.data() + s.size() || error == std::errc::invalid_argument) return std::nullopt;
    if (error == std::errc::result_out_of_range) v = std::copysign(tiny(s) ? T(0) : std::numeric_limits<T>::infinity(), s.front() == '-' ? T(-1) : T(1));
    return v;
}

template <class T>
std::string written(T v) {
    if (v == 0 || !(std::abs(v) < std::numeric_limits<T>::min())) return java::to_string(v);
    char text[32];
    const auto end = std::to_chars(text, text + sizeof text, v, std::chars_format::scientific).ptr;
    const std::string_view s(text, static_cast<size_t>(end - text));
    if (s.find('.') != std::string_view::npos) return java::to_string(v);
    const auto two = std::to_chars(text, text + sizeof text, v, std::chars_format::scientific, 1).ptr;
    std::string out(text, static_cast<size_t>(two - text));
    out[out.find('e')] = 'E';
    return out;
}

template <class T>
T whole(std::string_view digits) {
    T v = 0;
    const auto [end, error] = std::from_chars(digits.data(), digits.data() + digits.size(), v);
    if (error != std::errc() || end != digits.data() + digits.size()) throw Error("For input string: \"" + std::string(digits) + "\"");
    return v;
}

constexpr std::string_view kDigits = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";

void write(std::string& out, const Json& v) {
    switch (v.kind()) {
        case Json::Kind::Object: {
            out += '{';
            bool first = true;
            for (const auto& [name, member] : v.members()) {
                if (!first) out += ',';
                first = false;
                jackson_text(out, name);
                out += ':';
                write(out, member);
            }
            out += '}';
            break;
        }
        case Json::Kind::Array: {
            out += '[';
            bool first = true;
            for (const Json& item : v.items()) {
                if (!first) out += ',';
                first = false;
                write(out, item);
            }
            out += ']';
            break;
        }
        case Json::Kind::Text: jackson_text(out, v.as_text()); break;
        case Json::Kind::Real:
            if (std::isfinite(v.as_double())) {
                out += number(v.as_double());
            } else {
                jackson_text(out, v.as_text());
            }
            break;
        default: out += v.as_text(); break;
    }
}

}  // namespace

std::string repaired(std::string_view utf8) {
    std::string out;
    out.reserve(utf8.size());
    const auto* s = reinterpret_cast<const unsigned char*>(utf8.data());
    const size_t n = utf8.size();
    for (size_t i = 0; i < n;) {
        const int b = s[i];
        size_t size = 0;
        if (b < 0x80) {
            size = 1;
        } else if (b >= 0xC2 && b <= 0xDF) {
            if (i + 1 < n && follows(s[i + 1])) {
                size = 2;
            } else {
                out += kBroken;
                i++;
                continue;
            }
        } else if (b >= 0xE0 && b <= 0xEF) {
            if (i + 2 < n) {
                const bool whole = !(b == 0xE0 && (s[i + 1] & 0xE0) == 0x80) && follows(s[i + 1]) && follows(s[i + 2]);
                if (!whole || (b == 0xED && s[i + 1] >= 0xA0)) {  // half of a pair is no character, and goes as a whole
                    out += kBroken;
                    i += whole ? 3 : broken3(s + i);
                    continue;
                }
                size = 3;
            } else {
                out += kBroken;
                if (i + 1 < n && ((b == 0xE0 && (s[i + 1] & 0xE0) == 0x80) || !follows(s[i + 1]))) {
                    i++;
                    continue;
                }
                break;
            }
        } else if (b >= 0xF0 && b <= 0xF7) {
            if (i + 3 < n) {
                const uint32_t point = (static_cast<uint32_t>(b & 7) << 18) | (static_cast<uint32_t>(s[i + 1] & 63) << 12) | (static_cast<uint32_t>(s[i + 2] & 63) << 6);
                if (!follows(s[i + 1]) || !follows(s[i + 2]) || !follows(s[i + 3]) || point < 0x10000 || point > 0x10FFFF) {
                    out += kBroken;
                    i += broken4(s + i);
                    continue;
                }
                size = 4;
            } else {
                out += kBroken;
                if (b > 0xF4 || (i + 1 < n && no_second4(b, s[i + 1]))) {
                    i++;
                    continue;
                }
                i += 2;
                if (i < n && !follows(s[i])) continue;
                break;
            }
        } else {
            out += kBroken;
            i++;
            continue;
        }
        out.append(utf8, i, size);
        i += size;
    }
    return out;
}

bool blank(std::string_view s) {
    while (!s.empty()) {
        const auto b = static_cast<unsigned char>(s.front());
        if (b == ' ' || (b >= 9 && b <= 13) || (b >= 28 && b <= 31)) {
            s.remove_prefix(1);
            continue;
        }
        if (s.size() < 3) return false;
        const uint32_t point = b < 0xE0 || b > 0xEF ? 0 : (static_cast<uint32_t>(b & 15) << 12) | (static_cast<uint32_t>(s[1] & 63) << 6) | static_cast<uint32_t>(s[2] & 63);
        const bool white = point == 0x1680 || (point >= 0x2000 && point <= 0x200A && point != 0x2007) || point == 0x2028 || point == 0x2029 || point == 0x205F || point == 0x3000;
        if (!white) return false;
        s.remove_prefix(3);
    }
    return true;
}

void escape(std::string& out, std::string_view s) {
    for (const char c : s) {
        switch (c) {
            case '\\': out += "\\\\"; break;
            case '"': out += "\\\""; break;
            case '\n': out += "\\n"; break;
            case '\r': out += "\\r"; break;
            default: out += c;
        }
    }
}

std::string number(double v) { return written(v); }
std::string number(float v) { return written(v); }

std::optional<double> parse_double(std::string_view s) { return decimal<double>(s); }
std::optional<float> parse_float(std::string_view s) { return decimal<float>(s); }

int32_t to_int(std::string_view digits) { return whole<int32_t>(digits); }
int64_t to_long(std::string_view digits) { return whole<int64_t>(digits); }
int64_t to_long(double v) {
    if (std::isnan(v)) return 0;
    if (v >= 9223372036854775807.0) return std::numeric_limits<int64_t>::max();
    if (v <= -9223372036854775808.0) return std::numeric_limits<int64_t>::min();
    return static_cast<int64_t>(v);
}

std::string base64(std::string_view bytes) {
    std::string out;
    out.reserve((bytes.size() + 2) / 3 * 4);
    for (size_t i = 0; i < bytes.size(); i += 3) {
        uint32_t v = 0;
        for (size_t k = 0; k < 3; k++) v = v << 8 | (i + k < bytes.size() ? static_cast<unsigned char>(bytes[i + k]) : 0u);
        for (size_t k = 0; k < 4; k++) out += i + k > bytes.size() ? '=' : kDigits[v >> (18 - 6 * k) & 63];
    }
    return out;
}

std::optional<std::string> from_base64(std::string_view text) {
    if (text.size() % 4 != 0) return std::nullopt;
    std::string out;
    out.reserve(text.size() / 4 * 3);
    for (size_t i = 0; i < text.size(); i += 4) {
        const bool last = i + 4 == text.size();
        const size_t digits = last && text.ends_with("==") ? 2 : last && text.ends_with('=') ? 3 : 4;
        uint32_t v = 0;
        for (size_t k = 0; k < 4; k++) {
            const size_t d = k < digits ? kDigits.find(text[i + k]) : 0;
            if (d == std::string_view::npos) return std::nullopt;
            v = v << 6 | static_cast<uint32_t>(d);
        }
        for (size_t k = 0; k + 1 < digits; k++) out += static_cast<char>(static_cast<unsigned char>(v >> (16 - 8 * k)));
    }
    return out;
}

std::string jackson(const Json& v) {
    std::string out;
    write(out, v);
    return out;
}

}  // namespace stonebreak::saves
