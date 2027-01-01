#include "game/terrain_model/properties.hpp"

#include "game/error.hpp"

#include <cstdint>
#include <cstdio>
#include <ctime>

namespace stonebreak::terrain::properties {

namespace {

#if defined(_WIN32)
constexpr std::string_view kEnd = "\r\n";
#else
constexpr std::string_view kEnd = "\n";
#endif

bool space(char c) { return c == ' ' || c == '\t' || c == '\f'; }

void append(std::string& out, uint32_t p) {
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

// A key or a value with its escapes undone.
std::string plain(std::string_view s) {
    std::string out;
    uint32_t high = 0;  // the first half of a pair
    for (size_t i = 0; i < s.size(); i++) {
        uint32_t c = static_cast<unsigned char>(s[i]);
        if (c == '\\' && i + 1 < s.size()) {
            const char e = s[++i];
            c = e == 't' ? '\t' : e == 'r' ? '\r' : e == 'n' ? '\n' : e == 'f' ? '\f' : static_cast<unsigned char>(e);
            if (e == 'u') {
                c = 0;
                for (int k = 0; k < 4; k++) {
                    const char d = ++i < s.size() ? s[i] : '?';
                    const int v = d >= '0' && d <= '9' ? d - '0' : d >= 'a' && d <= 'f' ? d - 'a' + 10 : d >= 'A' && d <= 'F' ? d - 'A' + 10 : -1;
                    if (v < 0) throw Error("Malformed \\uxxxx encoding.");
                    c = c << 4 | static_cast<uint32_t>(v);
                }
            }
        } else if (c == '\\') {
            break;
        }
        if (c >= 0xD800 && c < 0xDC00) {
            high = c;
            continue;
        }
        if (high != 0 && c >= 0xDC00 && c < 0xE000) c = 0x10000 + ((high - 0xD800) << 10) + (c - 0xDC00);
        high = 0;
        append(out, c);
    }
    return out;
}

std::string escaped(std::string_view utf8, bool key) {
    std::string out;
    const auto unit = [&](uint32_t u) {
        char text[8];
        std::snprintf(text, sizeof text, "\\u%04X", u & 0xFFFFu);
        out += text;
    };
    for (size_t i = 0; i < utf8.size();) {
        const auto first = static_cast<unsigned char>(utf8[i]);
        const size_t n = first < 0x80 ? 1 : first < 0xE0 ? 2 : first < 0xF0 ? 3 : 4;
        uint32_t c = n == 1 ? first : first & (0x7Fu >> n);
        for (size_t k = 1; k < n && i + k < utf8.size(); k++) c = c << 6 | (static_cast<unsigned char>(utf8[i + k]) & 63u);
        switch (c) {
            case ' ': out += i == 0 || key ? "\\ " : " "; break;
            case '\t': out += "\\t"; break;
            case '\n': out += "\\n"; break;
            case '\r': out += "\\r"; break;
            case '\f': out += "\\f"; break;
            case '\\': case '=': case ':': case '#': case '!':
                out += '\\';
                out += static_cast<char>(c);
                break;
            default:
                if (c >= 0x20 && c <= 0x7E) {
                    out += static_cast<char>(c);
                } else if (c < 0x10000) {
                    unit(c);
                } else {
                    unit(0xD800 + ((c - 0x10000) >> 10));
                    unit(0xDC00 + ((c - 0x10000) & 0x3FF));
                }
        }
        i += n;
    }
    return out;
}

}  // namespace

Map parse(std::string_view s) {
    Map out;
    size_t at = 0;
    const auto skip_end = [&] { at += s.substr(at).starts_with("\r\n") ? 2u : 1u; };
    while (at < s.size()) {
        while (at < s.size() && (space(s[at]) || s[at] == '\r' || s[at] == '\n')) at++;
        // One logical line: an escaped end of line goes on with the next one.
        std::string line;
        bool any = false;
        while (at < s.size() && s[at] != '\r' && s[at] != '\n') {
            if (line.empty() && (s[at] == '#' || s[at] == '!')) {
                while (at < s.size() && s[at] != '\r' && s[at] != '\n') at++;
                break;
            }
            if (s[at] != '\\') {
                line += s[at++];
                continue;
            }
            at++;
            if (at >= s.size()) {
                any = true;
                break;
            }
            if (s[at] == '\r' || s[at] == '\n') {
                skip_end();
                while (at < s.size() && space(s[at])) at++;
                continue;
            }
            line += '\\';
            line += s[at++];
        }
        if (line.empty() && !any) continue;
        size_t key = 0;
        while (key < line.size() && !space(line[key]) && line[key] != '=' && line[key] != ':') key += line[key] == '\\' ? 2u : 1u;
        key = key < line.size() ? key : line.size();
        size_t value = key;
        while (value < line.size() && space(line[value])) value++;
        if (value < line.size() && (line[value] == '=' || line[value] == ':')) value++;
        while (value < line.size() && space(line[value])) value++;
        out[plain(std::string_view(line).substr(0, key))] = plain(std::string_view(line).substr(value));
    }
    return out;
}

std::string format(const Map& map, std::string_view comment) {
    const std::time_t now = std::time(nullptr);
    std::tm local{};
#if defined(_WIN32)
    localtime_s(&local, &now);
#else
    localtime_r(&now, &local);
#endif
    // In English whatever the machine speaks.
    constexpr const char* days[] = {"Sun", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat"};
    constexpr const char* months[] = {"Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"};
    char time[64], rest[64];
    std::strftime(time, sizeof time, "%d %H:%M:%S ", &local);
    std::strftime(rest, sizeof rest, "%Z %Y", &local);
    const std::string date = std::string(days[local.tm_wday]) + " " + months[local.tm_mon] + " " + time + rest;
    std::string out = "#" + std::string(comment) + std::string(kEnd) + "#" + date + std::string(kEnd);
    for (const auto& [key, value] : map) out += escaped(key, true) + "=" + escaped(value, false) + std::string(kEnd);
    return out;
}

}  // namespace stonebreak::terrain::properties
