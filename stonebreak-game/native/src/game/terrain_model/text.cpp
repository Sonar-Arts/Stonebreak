#include "game/terrain_model/text.hpp"

#include <charconv>
#include <cmath>
#include <system_error>

namespace stonebreak::terrain {

std::string fixed(double v, int decimals) {
    if (std::isnan(v)) return "NaN";
    if (std::isinf(v)) return v < 0 ? "-Infinity" : "Infinity";
    char shortest[64];
    const auto end = std::to_chars(shortest, shortest + sizeof shortest, std::abs(v), std::chars_format::scientific).ptr;
    const std::string_view s(shortest, static_cast<size_t>(end - shortest));
    const size_t e = s.find('e');
    std::string digits(1, s[0]);
    if (e > 2) digits += s.substr(2, e - 2);
    int exponent = 0;
    std::from_chars(s.data() + e + (s[e + 1] == '+' ? 2 : 1), s.data() + s.size(), exponent);

    // As an integer of the last decimal.
    const int kept = exponent + 1 + decimals;
    std::string whole;
    if (kept >= 0) {
        whole = digits.substr(0, static_cast<size_t>(kept));
        const bool up = static_cast<size_t>(kept) < digits.size() && digits[static_cast<size_t>(kept)] >= '5';
        whole.append(static_cast<size_t>(kept) - whole.size(), '0');
        if (up) {
            size_t i = whole.size();
            while (i > 0 && whole[i - 1] == '9') whole[--i] = '0';
            if (i == 0) whole.insert(whole.begin(), '1');
            else whole[i - 1]++;
        }
    }
    const auto after = static_cast<size_t>(decimals);
    if (whole.size() <= after) whole.insert(0, after + 1 - whole.size(), '0');
    std::string out = std::signbit(v) ? "-" : "";
    out += whole.substr(0, whole.size() - after);
    if (after > 0) out += "." + whole.substr(whole.size() - after);
    return out;
}

namespace {

std::optional<int64_t> parse(std::string_view s, int base) {
    if (s.size() > 1 && s.front() == '+') {
        s.remove_prefix(1);
        if (s.front() == '-') return std::nullopt;
    }
    int64_t v = 0;
    const auto [end, error] = std::from_chars(s.data(), s.data() + s.size(), v, base);
    if (error != std::errc() || end != s.data() + s.size()) return std::nullopt;
    return v;
}

}  // namespace

std::optional<int64_t> parse_long(std::string_view s) { return parse(s, 10); }

std::optional<int64_t> decode_long(std::string_view s) {
    std::string sign;
    if (!s.empty() && (s.front() == '-' || s.front() == '+')) {
        if (s.front() == '-') sign = "-";
        s.remove_prefix(1);
    }
    int base = 10;
    if (s.starts_with("0x") || s.starts_with("0X")) {
        base = 16;
        s.remove_prefix(2);
    } else if (s.starts_with('#')) {
        base = 16;
        s.remove_prefix(1);
    } else if (s.size() > 1 && s.front() == '0') {
        base = 8;
        s.remove_prefix(1);
    }
    if (s.empty() || s.front() == '-' || s.front() == '+') return std::nullopt;
    return parse(sign + std::string(s), base);
}

std::vector<std::string_view> lines(std::string_view s) {
    std::vector<std::string_view> out;
    while (!s.empty()) {
        const size_t at = s.find_first_of("\r\n");
        out.push_back(s.substr(0, at));
        if (at == std::string_view::npos) break;
        s.remove_prefix(at + (s.substr(at).starts_with("\r\n") ? 2 : 1));
    }
    return out;
}

std::string json_text(std::string_view s) {
    std::string out = "\"";
    for (const char c : s) {
        if (c == '\\' || c == '"') out += '\\';
        out += c;
    }
    return out + "\"";
}

}  // namespace stonebreak::terrain
