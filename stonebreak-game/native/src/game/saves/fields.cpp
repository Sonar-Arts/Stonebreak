#include "game/saves/fields.hpp"

#include "game/error.hpp"
#include "game/saves/text.hpp"

#include <algorithm>

namespace stonebreak::saves {

namespace {

constexpr size_t kNone = std::string_view::npos;

bool digit(char c) { return c >= '0' && c <= '9'; }

std::string_view past_space(std::string_view s) {
    while (!s.empty() && space(s.front())) s.remove_prefix(1);
    return s;
}

// Past white space, `c`, and white space again; nothing when `c` is not there.
std::optional<std::string_view> past(std::string_view s, char c) {
    s = past_space(s);
    if (!s.starts_with(c)) return std::nullopt;
    return past_space(s.substr(1));
}

size_t decimal_in(std::string_view s) {
    size_t n = digits_in(s, true);
    if (n == 0) return 0;
    if (s.substr(n).starts_with('.')) {
        const size_t more = digits_in(s.substr(n + 1), false);
        if (more > 0) n += 1 + more;
    }
    if (n < s.size() && (s[n] == 'e' || s[n] == 'E')) {
        const size_t sign = n + 1 < s.size() && (s[n + 1] == '+' || s[n + 1] == '-') ? 1 : 0;
        const size_t more = digits_in(s.substr(n + 1 + sign), false);
        if (more > 0) n += 1 + sign + more;
    }
    return n;
}

std::optional<std::string_view> between(std::string_view s, char open, char close, bool empty) {
    if (!s.starts_with(open)) return std::nullopt;
    const size_t end = s.find(close, 1);
    if (end == kNone || (end == 1 && !empty)) return std::nullopt;
    return s.substr(1, end - 1);
}

std::optional<std::string_view> some(std::string_view s, size_t n) { return n == 0 ? std::nullopt : std::optional(s.substr(0, n)); }

// The digits, points and minus signs that "x": or "y": is followed by.
std::string_view loose_number(std::string_view s, std::string_view name) {
    if (!s.starts_with(name)) return {};
    const auto value = past(s.substr(name.size()), ':');
    if (!value) return {};
    return value->substr(0, std::min(value->size(), value->find_first_not_of("-.0123456789")));
}

}  // namespace

size_t digits_in(std::string_view s, bool minus) {
    const size_t from = minus && s.starts_with('-') ? 1 : 0;
    size_t n = from;
    while (n < s.size() && digit(s[n])) n++;
    return n == from ? 0 : n;
}

size_t list_in(std::string_view s) {
    const auto inside = between(s, '[', ']', true);
    return inside ? inside->size() + 2 : 0;
}

template <class Value>
auto Fields::find(std::string_view key, const Value& value) const -> decltype(value(std::string_view())) {
    const std::string name = '"' + std::string(key) + '"';
    for (size_t at = text_.find(name); at != kNone; at = text_.find(name, at + 1)) {
        if (const auto rest = past(text_.substr(at + name.size()), ':')) {
            if (auto found = value(*rest)) return found;
        }
    }
    return std::nullopt;
}

bool Fields::mentions(std::string_view key) const { return text_.find('"' + std::string(key) + '"') != kNone; }

std::optional<std::string_view> Fields::text(std::string_view key) const {
    return find(key, [](std::string_view s) { return between(s, '"', '"', false); });
}
std::optional<std::string_view> Fields::any_text(std::string_view key) const {
    return find(key, [](std::string_view s) { return between(s, '"', '"', true); });
}
std::optional<std::string_view> Fields::digits(std::string_view key) const {
    return find(key, [](std::string_view s) { return some(s, digits_in(s, true)); });
}
std::optional<std::string_view> Fields::decimal(std::string_view key) const {
    return find(key, [](std::string_view s) { return some(s, decimal_in(s)); });
}
std::optional<bool> Fields::flag(std::string_view key) const {
    return find(key, [](std::string_view s) { return s.starts_with("true") ? std::optional(true) : s.starts_with("false") ? std::optional(false) : std::nullopt; });
}

std::optional<std::array<std::string_view, 3>> Fields::xyz(std::string_view key) const {
    return find(key, [](std::string_view s) -> std::optional<std::array<std::string_view, 3>> {
        std::array<std::string_view, 3> out;
        constexpr std::string_view kNames[] = {"\"x\"", "\"y\"", "\"z\""};
        for (size_t i = 0; i < 3; i++) {
            const auto name = past(s, i == 0 ? '{' : ',');
            if (!name || !name->starts_with(kNames[i])) return std::nullopt;
            const auto value = past(name->substr(3), ':');
            if (!value) return std::nullopt;
            const size_t n = decimal_in(*value);
            if (n == 0) return std::nullopt;
            out[i] = value->substr(0, n);
            s = value->substr(n);
        }
        return out;
    });
}

std::optional<std::array<std::string_view, 2>> Fields::xy(std::string_view key) const {
    // What ends with the same brace as one that had nothing has nothing either: a report full of them would be read again for each.
    const char* looked_to = nullptr;
    return find(key, [&](std::string_view s) -> std::optional<std::array<std::string_view, 2>> {
        if (!s.starts_with('{') || (looked_to != nullptr && s.data() < looked_to)) return std::nullopt;
        const std::string_view in = s.substr(1, std::min(s.size(), s.find('}')) - 1);
        looked_to = in.data() + in.size();
        // The last "y" there is, and the last "x" that has one after it and something between the two.
        std::string_view y;
        size_t y_at = in.rfind("\"y\"");
        for (; y_at != kNone && (y = loose_number(in.substr(y_at), "\"y\"")).empty(); y_at = y_at == 0 ? kNone : in.rfind("\"y\"", y_at - 1)) {
        }
        if (y_at == kNone) return std::nullopt;
        for (size_t x_at = in.rfind("\"x\""); x_at != kNone && x_at > 0; x_at = in.rfind("\"x\"", x_at - 1)) {
            const std::string_view x = loose_number(in.substr(x_at), "\"x\"");
            if (x.empty()) continue;
            const auto from = static_cast<size_t>(x.data() - in.data());
            if (from + 1 >= y_at) continue;
            return std::array{x.substr(0, std::min(x.size(), y_at - from - 1)), y};
        }
        return std::nullopt;
    });
}

std::optional<std::string_view> Fields::object(std::string_view key) const {
    return find(key, [](std::string_view s) { return between(s, '{', '}', true); });
}
std::optional<std::string_view> Fields::filled_object(std::string_view key) const {
    return find(key, [](std::string_view s) { return between(s, '{', '}', false); });
}
std::optional<std::string_view> Fields::list(std::string_view key) const {
    return find(key, [](std::string_view s) { return between(s, '[', ']', true); });
}
std::optional<std::string_view> Fields::filled_list(std::string_view key) const {
    return find(key, [](std::string_view s) { return between(s, '[', ']', false); });
}

namespace {

template <class T>
T need(const std::optional<T>& value, std::string_view key) {
    if (!value) throw Error("Missing or invalid key: " + std::string(key));
    return *value;
}

}  // namespace

std::string Fields::need_text(std::string_view key) const { return std::string(need(text(key), key)); }
int64_t Fields::need_long(std::string_view key) const { return to_long(need(digits(key), key)); }
double Fields::need_double(std::string_view key) const { return parse_double(need(decimal(key), key)).value_or(0); }
int32_t Fields::whole(std::string_view key, int32_t otherwise) const {
    const auto v = digits(key);
    return v ? to_int(*v) : otherwise;
}
int64_t Fields::whole_long(std::string_view key, int64_t otherwise) const {
    const auto v = digits(key);
    return v ? to_long(*v) : otherwise;
}

void each_named(std::string_view s, const std::function<size_t(std::string_view)>& value, const std::function<void(std::string_view, std::string_view)>& take) {
    for (size_t open = s.find('"'); open != kNone;) {
        const size_t close = s.find('"', open + 1);
        if (close == kNone) return;
        const auto rest = close == open + 1 ? std::nullopt : past(s.substr(close + 1), ':');
        const size_t n = rest ? value(*rest) : 0;
        if (n == 0) {
            open = close;  // it may open the next one
            continue;
        }
        take(s.substr(open + 1, close - open - 1), rest->substr(0, n));
        open = s.find('"', static_cast<size_t>(rest->data() - s.data()) + n);
    }
}

void each_quoted(std::string_view s, bool empty, const std::function<void(std::string_view)>& take) {
    for (size_t open = s.find('"'); open != kNone;) {
        const size_t close = s.find('"', open + 1);
        if (close == kNone) return;
        if (close == open + 1 && !empty) {
            open = close;
            continue;
        }
        take(s.substr(open + 1, close - open - 1));
        open = s.find('"', close + 1);
    }
}

}  // namespace stonebreak::saves
