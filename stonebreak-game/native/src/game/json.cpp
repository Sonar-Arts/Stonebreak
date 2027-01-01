#include "game/json.hpp"

#include "game/error.hpp"
#include "game/java.hpp"

#include <algorithm>
#include <charconv>
#include <cmath>
#include <limits>
#include <system_error>

namespace stonebreak {

namespace {

const Json kMissing;
constexpr int kDeepest = 200;
// What Jackson allows.
constexpr int kDeepestFirst = 1000;
constexpr size_t kLongestNumber = 1000;

// -?(0|[1-9][0-9]*)([.][0-9]+)?([eE][+-]?[0-9]+)?
bool strict_number(std::string_view n) {
    const auto digits = [&] {
        const size_t size = std::min(n.find_first_not_of("0123456789"), n.size());
        n.remove_prefix(size);
        return size > 0;
    };
    if (n.size() > kLongestNumber) return false;
    if (n.starts_with('-')) n.remove_prefix(1);
    if (!digits()) return false;
    if (n.starts_with('.')) {
        n.remove_prefix(1);
        if (!digits()) return false;
    }
    if (n.starts_with('e') || n.starts_with('E')) {
        n.remove_prefix(1);
        if (n.starts_with('+') || n.starts_with('-')) n.remove_prefix(1);
        if (!digits()) return false;
    }
    return n.empty();
}

}  // namespace

class JsonParser {
public:
    explicit JsonParser(std::string_view text, bool first = false) : text_(text), first_(first) {}

    Json first() {
        space();
        return at_ == text_.size() ? Json() : value(1);
    }

    Json all() {
        Json v = value(0);
        space();
        if (at_ != text_.size()) fail("more after the end");
        return v;
    }

private:
    [[noreturn]] void fail(const std::string& what) const { throw Error("JSON, at byte " + std::to_string(at_) + ": " + what); }

    void space() {
        while (at_ < text_.size() && (text_[at_] == ' ' || text_[at_] == '\n' || text_[at_] == '\r' || text_[at_] == '\t')) at_++;
    }

    bool take(char c) {
        space();
        if (at_ >= text_.size() || text_[at_] != c) return false;
        at_++;
        return true;
    }

    void expect(char c) {
        if (!take(c)) fail(std::string("expected '") + c + "'");
    }

    bool word(std::string_view w) {
        if (!text_.substr(at_).starts_with(w)) return false;
        at_ += w.size();
        return true;
    }

    Json value(int depth) {
        if (!first_ && depth > kDeepest) fail("too deep");
        space();
        if (at_ >= text_.size()) fail("it ends early");
        Json v;
        const char c = text_[at_];
        if (first_ && depth > kDeepestFirst && (c == '{' || c == '[')) fail("too deep");
        if (c == '{') {
            at_++;
            v.kind_ = Json::Kind::Object;
            while (!take('}')) {
                if (!v.members_.empty()) expect(',');
                space();
                std::string name = text(true);
                expect(':');
                Json member = value(depth + 1);
                bool there = false;
                for (auto& [n, old] : v.members_) {
                    if (n != name) continue;
                    old = std::move(member);  // the last one counts
                    there = true;
                    break;
                }
                if (!there) v.members_.emplace_back(std::move(name), std::move(member));
            }
        } else if (c == '[') {
            at_++;
            v.kind_ = Json::Kind::Array;
            while (!take(']')) {
                if (!v.items_.empty()) expect(',');
                v.items_.push_back(value(depth + 1));
            }
        } else if (c == '"') {
            v.kind_ = Json::Kind::Text;
            v.text_ = text();
        } else if (word("true")) {
            v.kind_ = Json::Kind::Bool;
            v.bool_ = true;
        } else if (word("false")) {
            v.kind_ = Json::Kind::Bool;
        } else if (word("null")) {
            v.kind_ = Json::Kind::Null;
        } else {
            number(v);
        }
        return v;
    }

    void number(Json& v) {
        const size_t from = at_;
        bool real = false;
        while (at_ < text_.size()) {
            const char c = text_[at_];
            if (c == '.' || c == 'e' || c == 'E') real = true;
            else if ((c < '0' || c > '9') && c != '-' && c != '+') break;
            at_++;
        }
        const std::string_view n = text_.substr(from, at_ - from);
        const std::string_view digits = n.substr(n.starts_with('-') ? 1 : 0);
        if (first_ && !strict_number(n)) fail("no number");
        if (digits.empty() || digits[0] < '0' || digits[0] > '9' || (digits.size() > 1 && digits[0] == '0' && digits[1] >= '0' && digits[1] <= '9')) {
            fail("no value");
        }
        if (!real) {
            const auto [end, error] = std::from_chars(n.data(), n.data() + n.size(), v.integer_);
            if (error == std::errc() && end == n.data() + n.size()) {
                v.kind_ = Json::Kind::Integer;
                return;
            }
            if (error != std::errc::result_out_of_range || end != n.data() + n.size()) fail("no number");
            // Larger than any number of ours: as an integer it is its lowest bits, as Java has it.
            uint64_t bits = 0;
            for (const char c : digits) bits = bits * 10 + static_cast<uint64_t>(c - '0');
            v.integer_ = static_cast<int64_t>(n.front() == '-' ? 0 - bits : bits);
            v.text_ = n;
            std::from_chars(n.data(), n.data() + n.size(), v.real_);
            v.kind_ = Json::Kind::Integer;
            return;
        }
        const auto [end, error] = std::from_chars(n.data(), n.data() + n.size(), v.real_);
        if (end != n.data() + n.size() || error == std::errc::invalid_argument) fail("no number");
        if (error == std::errc::result_out_of_range) {
            v.real_ = n.find("e-") != std::string_view::npos || n.find("E-") != std::string_view::npos ? 0.0 : std::numeric_limits<double>::infinity();
            if (n.front() == '-') v.real_ = -v.real_;
        }
        v.kind_ = Json::Kind::Real;
    }

    uint32_t code() {
        uint32_t v = 0;
        if (at_ + 4 > text_.size()) fail("a broken \\u");
        const auto [end, error] = std::from_chars(text_.data() + at_, text_.data() + at_ + 4, v, 16);
        if (error != std::errc() || end != text_.data() + at_ + 4) fail("a broken \\u");
        at_ += 4;
        return v;
    }

    static void append(std::string& out, uint32_t p) {
        const auto byte = [&](uint32_t b) { out += static_cast<char>(static_cast<unsigned char>(b)); };
        if (p < 0x80) {
            byte(p);
        } else if (p < 0x800) {
            byte(0xC0 | p >> 6);
            byte(0x80 | (p & 63));
        } else if (p < 0x10000) {
            byte(0xE0 | p >> 12);
            byte(0x80 | (p >> 6 & 63));
            byte(0x80 | (p & 63));
        } else {
            byte(0xF0 | p >> 18);
            byte(0x80 | (p >> 12 & 63));
            byte(0x80 | (p >> 6 & 63));
            byte(0x80 | (p & 63));
        }
    }

    std::string text(bool name = false) {
        if (at_ >= text_.size() || text_[at_] != '"') fail("expected a text");
        at_++;
        std::string out;
        while (true) {
            if (at_ >= text_.size()) fail("a text without an end");
            char c = text_[at_++];
            if (c == '"') return out;
            if (static_cast<unsigned char>(c) < 0x20) fail("a control character in a text");
            if (c != '\\') {
                out += c;
                continue;
            }
            if (at_ >= text_.size()) fail("a text without an end");
            c = text_[at_++];
            switch (c) {
                case '"': case '\\': case '/': out += c; break;
                case 'b': out += '\b'; break;
                case 'f': out += '\f'; break;
                case 'n': out += '\n'; break;
                case 'r': out += '\r'; break;
                case 't': out += '\t'; break;
                case 'u': {
                    uint32_t p = code();
                    if (first_ && p >= 0xD800 && p < 0xE000) {
                        const size_t after = at_;
                        uint32_t low = 0;
                        if (p < 0xDC00 && text_.substr(at_, 2) == "\\u") {
                            at_ += 2;
                            low = code();
                        }
                        if (low < 0xDC00 || low >= 0xE000) {
                            if (name) fail("half of a surrogate pair in a name");
                            at_ = after;
                            out += '?';
                            break;
                        }
                        append(out, 0x10000 + ((p - 0xD800) << 10) + (low - 0xDC00));
                        break;
                    }
                    if (p >= 0xD800 && p < 0xDC00 && text_.substr(at_, 2) == "\\u") {
                        at_ += 2;
                        p = 0x10000 + ((p - 0xD800) << 10) + (code() - 0xDC00);
                    }
                    append(out, p);
                    break;
                }
                default: fail("an unknown escape");
            }
        }
    }

    std::string_view text_;
    bool first_ = false;
    size_t at_ = 0;
};

Json Json::parse(std::string_view text) { return JsonParser(text).all(); }
Json Json::parse_first(std::string_view text) { return JsonParser(text, true).first(); }

const Json& Json::operator[](std::string_view name) const {
    for (const auto& [n, v] : members_) {
        if (n == name) return v;
    }
    return kMissing;
}

std::vector<const Json*> Json::elements() const {
    std::vector<const Json*> out;
    for (const Json& v : items_) out.push_back(&v);
    for (const auto& [n, v] : members_) out.push_back(&v);
    return out;
}

int32_t Json::as_int(int32_t otherwise) const {
    switch (kind_) {
        case Kind::Bool: return bool_ ? 1 : 0;
        case Kind::Integer: return static_cast<int32_t>(static_cast<uint64_t>(integer_) & 0xFFFFFFFFu);
        case Kind::Real: return java::to_int(real_);
        case Kind::Text: {
            const std::string_view s = java::trim(text_);
            if (s.empty()) return otherwise;
            // Anything that is not digits all the way is read as a decimal and cut.
            const std::string_view digits = s.substr(s.front() == '+' || s.front() == '-' ? 1 : 0);
            if (digits.find_first_not_of("0123456789") != std::string_view::npos || digits.empty()) {
                double v = 0;
                const std::string_view n = s.front() == '+' ? digits : s;
                const auto [end, error] = std::from_chars(n.data(), n.data() + n.size(), v);
                return error == std::errc() && end == n.data() + n.size() ? java::to_int(v) : otherwise;
            }
            return java::parse_int(s).value_or(otherwise);
        }
        default: return otherwise;
    }
}

double Json::as_double() const {
    switch (kind_) {
        case Kind::Bool: return bool_ ? 1 : 0;
        case Kind::Integer: return text_.empty() ? static_cast<double>(integer_) : real_;
        case Kind::Real: return real_;
        case Kind::Text: {
            std::string_view s = java::trim(text_);
            if (s == "INF" || s == "Infinity" || s == "+Infinity") return std::numeric_limits<double>::infinity();
            if (s == "-INF" || s == "-Infinity") return -std::numeric_limits<double>::infinity();
            if (s == "NaN") return std::numeric_limits<double>::quiet_NaN();
            if (s.starts_with('+')) s.remove_prefix(1);
            double v = 0;
            const auto [end, error] = std::from_chars(s.data(), s.data() + s.size(), v);
            return error == std::errc() && end == s.data() + s.size() && s.find_first_of("ni") == std::string_view::npos ? v : 0;
        }
        default: return 0;
    }
}

bool Json::as_bool() const {
    switch (kind_) {
        case Kind::Bool: return bool_;
        case Kind::Integer: return integer_ != 0 || !text_.empty();
        case Kind::Text: return java::trim(text_) == "true";
        default: return false;
    }
}

std::string Json::as_text() const {
    switch (kind_) {
        case Kind::Bool: return bool_ ? "true" : "false";
        case Kind::Integer: return text_.empty() ? std::to_string(integer_) : text_;
        case Kind::Real: return java::to_string(real_);
        case Kind::Text: return text_;
        case Kind::Null: return "null";
        default: return "";
    }
}

}  // namespace stonebreak
