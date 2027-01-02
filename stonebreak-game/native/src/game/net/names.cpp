#include "game/net/names.hpp"

#include "game/java.hpp"

#include "mason/host/utf8.hpp"

#include <algorithm>

namespace stonebreak::net {

namespace {

bool allowed(char c) { return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_' || c == '.' || c == '-'; }

}  // namespace

bool valid_player_name(std::string_view name) {
    return !name.empty() && name.size() <= MAX_PLAYER_NAME && name.front() != ' ' && name.back() != ' ' && name.find("  ") == std::string_view::npos
           && std::ranges::all_of(name, [](char c) { return c == ' ' || allowed(c); });
}

std::string fitting_player_name(std::string_view name) {
    std::string out;
    for (const char c : name) {
        if (out.size() >= MAX_PLAYER_NAME) break;
        if (allowed(c) || (c == ' ' && !out.empty() && out.back() != ' ')) out += c;
    }
    const std::string_view name_left = java::strip(out);
    return std::string(name_left.empty() ? DEFAULT_PLAYER_NAME : name_left);
}

int32_t stable_player_id(std::string_view name) {
    uint32_t h = 0x811C9DC5;
    for (const char16_t unit : mason::host::to_utf16(name)) {
        h ^= unit;
        h *= 0x01000193;
    }
    h &= 0x7FFFFFFF;
    return h == 0 ? 1 : static_cast<int32_t>(h);
}

}  // namespace stonebreak::net
