#include "game/java.hpp"

#include <algorithm>
#include <charconv>
#include <cmath>
#include <limits>

namespace stonebreak::java {

namespace {

char low(char c) { return c >= 'A' && c <= 'Z' ? static_cast<char>(c + 32) : c; }
char high(char c) { return c >= 'a' && c <= 'z' ? static_cast<char>(c - 32) : c; }

template <class Cut>
std::string_view cut(std::string_view s, const Cut& goes) {
    while (!s.empty() && goes(static_cast<unsigned char>(s.front()))) s.remove_prefix(1);
    while (!s.empty() && goes(static_cast<unsigned char>(s.back()))) s.remove_suffix(1);
    return s;
}

// The shortest digits that read back as the same number, set the way Java sets them.
template <class T>
std::string number(T v) {
    if (std::isnan(v)) return "NaN";
    if (std::isinf(v)) return v < 0 ? "-Infinity" : "Infinity";
    if (v == 0) return std::signbit(v) ? "-0.0" : "0.0";
    char text[64];
    auto end = std::to_chars(text, text + sizeof text, v, std::chars_format::scientific).ptr;
    // Where one digit is enough Java still gives the best two, which are others for the smallest numbers: 4.9E-324.
    if (std::abs(v) < std::numeric_limits<T>::min() && std::find(text, end, '.') == end) end = std::to_chars(text, text + sizeof text, v, std::chars_format::scientific, 1).ptr;
    std::string_view s(text, static_cast<size_t>(end - text));
    std::string out;
    if (s.front() == '-') {
        out = "-";
        s.remove_prefix(1);
    }
    const size_t e = s.find('e');
    std::string digits(1, s[0]);
    if (e > 2) digits += s.substr(2, e - 2);
    int exponent = 0;
    const std::string_view power = s.substr(e + 1);
    std::from_chars(power.data() + (power.front() == '+' ? 1 : 0), power.data() + power.size(), exponent);
    const T size = std::abs(v);
    if (size >= T(1e-3) && size < T(1e7)) {
        if (exponent < 0) return out + "0." + std::string(static_cast<size_t>(-exponent - 1), '0') + digits;
        const auto whole = static_cast<size_t>(exponent) + 1;
        if (digits.size() < whole) digits.append(whole - digits.size(), '0');
        return out + digits.substr(0, whole) + "." + (digits.size() > whole ? digits.substr(whole) : "0");
    }
    return out + digits.substr(0, 1) + "." + (digits.size() > 1 ? digits.substr(1) : "0") + "E" + std::to_string(exponent);
}

}  // namespace

std::string_view trim(std::string_view s) {
    return cut(s, [](unsigned char c) { return c <= ' '; });
}

std::string_view strip(std::string_view s) {
    return cut(s, [](unsigned char c) { return c == ' ' || (c >= 9 && c <= 13) || (c >= 28 && c <= 31); });
}

std::string lower(std::string_view s) {
    std::string out(s);
    std::transform(out.begin(), out.end(), out.begin(), low);
    return out;
}

std::string upper(std::string_view s) {
    std::string out(s);
    std::transform(out.begin(), out.end(), out.begin(), high);
    return out;
}

bool equals_ignore_case(std::string_view a, std::string_view b) { return a.size() == b.size() && compare_ignore_case(a, b) == 0; }

int compare_ignore_case(std::string_view a, std::string_view b) {
    for (size_t i = 0; i < a.size() && i < b.size(); i++) {
        const int d = static_cast<unsigned char>(low(a[i])) - static_cast<unsigned char>(low(b[i]));
        if (d != 0) return d;
    }
    return a.size() < b.size() ? -1 : a.size() > b.size() ? 1 : 0;
}

std::vector<std::string_view> split_all(std::string_view s, char separator) {
    std::vector<std::string_view> out;
    while (true) {
        const size_t at = s.find(separator);
        out.push_back(s.substr(0, at));
        if (at == std::string_view::npos) return out;
        s.remove_prefix(at + 1);
    }
}

std::vector<std::string_view> split(std::string_view s, char separator) {
    std::vector<std::string_view> out = split_all(s, separator);
    if (out.size() == 1) return out;
    while (!out.empty() && out.back().empty()) out.pop_back();
    return out;
}

std::optional<int32_t> parse_int(std::string_view s) {
    if (s.size() > 1 && s.front() == '+') {
        s.remove_prefix(1);
        if (s.front() == '-') return std::nullopt;
    }
    int32_t v = 0;
    const auto [end, error] = std::from_chars(s.data(), s.data() + s.size(), v);
    if (error != std::errc() || end != s.data() + s.size()) return std::nullopt;
    return v;
}

std::optional<float> parse_float(std::string_view s) {
    s = trim(s);
    if (s.size() > 1 && s.front() == '+' && s[1] != '-') s.remove_prefix(1);
    if (!s.empty() && (s.back() == 'f' || s.back() == 'F' || s.back() == 'd' || s.back() == 'D') && !s.ends_with("inf")) s.remove_suffix(1);
    if (s == "NaN") return std::numeric_limits<float>::quiet_NaN();
    if (s == "Infinity") return std::numeric_limits<float>::infinity();
    if (s == "-Infinity") return -std::numeric_limits<float>::infinity();
    for (const char c : s) {
        if ((c < '0' || c > '9') && c != '.' && c != '-' && c != '+' && c != 'e' && c != 'E') return std::nullopt;
    }
    float v = 0;
    const auto [end, error] = std::from_chars(s.data(), s.data() + s.size(), v);
    if (end != s.data() + s.size() || error == std::errc::invalid_argument) return std::nullopt;
    if (error == std::errc::result_out_of_range) {  // Java rounds it to the end of the range
        double wide = 0;
        std::from_chars(s.data(), s.data() + s.size(), wide);
        return std::abs(wide) > 1 || (s.find("e-") == std::string_view::npos && s.find("E-") == std::string_view::npos) ? std::copysign(std::numeric_limits<float>::infinity(), s.front() == '-' ? -1.0f : 1.0f)
                                                                             : std::copysign(static_cast<float>(wide), s.front() == '-' ? -1.0f : 1.0f);
    }
    return v;
}

std::string to_string(float v) { return number(v); }
std::string to_string(double v) { return number(v); }

int32_t to_int(double v) {
    if (std::isnan(v)) return 0;
    if (v >= 2147483647.0) return std::numeric_limits<int32_t>::max();
    if (v <= -2147483648.0) return std::numeric_limits<int32_t>::min();
    return static_cast<int32_t>(v);
}

int32_t round(float v) { return to_int(std::floor(static_cast<double>(v) + 0.5)); }

int32_t add(int32_t a, int32_t b) { return static_cast<int32_t>(static_cast<uint32_t>(a) + static_cast<uint32_t>(b)); }

int32_t floor_mod(int32_t a, int32_t b) {
    const int32_t r = a % b;
    return r != 0 && (r < 0) != (b < 0) ? r + b : r;
}

}  // namespace stonebreak::java
