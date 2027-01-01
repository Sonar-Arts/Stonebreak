#include "game/dice.hpp"

#include "game/error.hpp"
#include "game/java.hpp"

#include <algorithm>
#include <cmath>

namespace stonebreak::dice {

namespace {

constexpr int32_t kSmallest = 4;
constexpr int32_t kBiggest = 12;

int32_t rolled(const sbg_dice& d, bool crit) { return crit ? d.count * 2 : d.count; }

std::string number(float v) { return v == std::nearbyint(v) ? std::to_string(java::to_int(v)) : java::to_string(v); }

size_t digits(std::string_view s, size_t from) {
    size_t n = 0;
    while (from + n < s.size() && s[from + n] >= '0' && s[from + n] <= '9') n++;
    return n;
}

void spaces(std::string_view s, size_t& at) {
    while (at < s.size() && (s[at] == ' ' || (s[at] >= '\t' && s[at] <= '\r'))) at++;
}

}  // namespace

sbg_dice make(int32_t count, int32_t sides, float bonus) {
    if (count < 0 || (count > 0 && sides < 1)) throw Error("invalid dice " + std::to_string(count) + "d" + std::to_string(sides));
    if (!std::isfinite(bonus) || (count == 0 && bonus < 0)) throw Error("invalid flat damage " + java::to_string(bonus));
    return {count, count == 0 ? 1 : sides, bonus};
}

sbg_dice parse(std::string_view notation) {
    const auto wrong = [&] { return Error("not dice (expected e.g. 1d8+1): '" + std::string(notation) + "'"); };
    const std::string text = java::lower(java::trim(notation));
    const std::string_view s = text;
    if (s.empty()) throw wrong();
    size_t at = 0;
    int32_t count = 0;
    int32_t sides = 1;
    bool dice = false;
    if (const size_t n = digits(s, 0); n >= 1 && n <= 3 && n < s.size() && s[n] == 'd') {
        const size_t m = std::min<size_t>(digits(s, n + 1), 4);
        if (m > 0) {
            dice = true;
            count = java::parse_int(s.substr(0, n)).value_or(0);
            sides = java::parse_int(s.substr(n + 1, m)).value_or(0);
            at = n + 1 + m;
        }
    }
    spaces(s, at);
    float bonus = 0;
    if (at < s.size()) {
        if (dice && s[at] != '+' && s[at] != '-') throw wrong();
        const size_t from = at;
        if (s[at] == '+' || s[at] == '-') at++;
        spaces(s, at);
        size_t n = digits(s, at);
        if (n == 0) throw wrong();
        at += n;
        if (at < s.size() && s[at] == '.') {
            n = digits(s, at + 1);
            if (n == 0) throw wrong();
            at += n + 1;
        }
        if (at != s.size()) throw wrong();
        std::string value(s.substr(from));
        std::erase(value, ' ');
        const auto v = java::parse_float(value);
        if (!v) throw wrong();
        bonus = *v;
    }
    return make(count, sides, bonus);
}

std::string to_string(const sbg_dice& d) {
    if (d.count == 0) return number(d.bonus);
    std::string out = std::to_string(d.count) + "d" + std::to_string(d.sides);
    if (d.bonus != 0) out += (d.bonus > 0 ? "+" : "-") + number(std::abs(d.bonus));
    return out;
}

sbg_dice closest(float average) {
    if (!(average > 0)) return flat(0);
    const float biggest = static_cast<float>(1 + kBiggest) / 2.0f;
    const float dice = average / biggest - 1e-3f;
    const int32_t count = std::max(1, java::to_int(std::ceil(static_cast<double>(dice))));
    const float sides = 2.0f * average / static_cast<float>(count) - 1.0f;
    const int64_t even = 2 * static_cast<int64_t>(java::round(sides / 2.0f));
    return make(count, static_cast<int32_t>(std::clamp<int64_t>(even, kSmallest, kBiggest)), 0);
}

sbg_dice plus(const sbg_dice& d, float bonus) { return make(d.count, d.sides, d.bonus + bonus); }

float roll(const sbg_dice& d, bool crit, const sbg_random& random) {
    float total = d.bonus;
    for (int32_t i = rolled(d, crit); i > 0; i--) total += static_cast<float>(1 + random.next_int(random.user, d.sides));
    return std::max(0.0f, total);
}

float most(const sbg_dice& d, bool crit) { return std::max(0.0f, static_cast<float>(rolled(d, crit) * d.sides) + d.bonus); }

float average(const sbg_dice& d) { return static_cast<float>(d.count * (1 + d.sides)) / 2.0f + d.bonus; }

}  // namespace stonebreak::dice
