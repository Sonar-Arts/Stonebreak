#include "game/saves/player_names.hpp"

#include "game/error.hpp"

#include <algorithm>
#include <charconv>
#include <cstdint>

namespace stonebreak::saves {

namespace {

bool small(char16_t c) { return (c >= u'a' && c <= u'z') || (c >= u'0' && c <= u'9') || c == u'-'; }
bool capital(char16_t c) { return c >= u'A' && c <= u'Z'; }

// Character.isWhitespace.
bool white(char16_t c) {
    return c == u' ' || (c >= 9 && c <= 13) || (c >= 28 && c <= 31) || c == 0x1680 || (c >= 0x2000 && c <= 0x200A && c != 0x2007) || c == 0x2028 || c == 0x2029 || c == 0x205F
           || c == 0x3000;
}

}  // namespace

std::string encoded_name(std::u16string_view name) {
    constexpr std::string_view kHex = "0123456789abcdef";
    std::string out;
    for (const char16_t c : name) {
        if (small(c)) {
            out += static_cast<char>(c);
        } else if (capital(c)) {
            out += '_';
            out += static_cast<char>(c - u'A' + u'a');
        } else if (c == u'_') {
            out += "__";
        } else {
            out += "_.";
            for (int shift = 12; shift >= 0; shift -= 4) out += kHex[static_cast<size_t>(c >> shift & 15)];
        }
    }
    return out;
}

std::u16string decoded_name(std::string_view encoded) {
    std::u16string out;
    for (size_t i = 0; i < encoded.size(); i++) {
        if (encoded[i] != '_') {
            out += static_cast<char16_t>(static_cast<unsigned char>(encoded[i]));
            continue;
        }
        if (++i >= encoded.size()) throw Error("dangling escape in '" + std::string(encoded) + "'");
        const char next = encoded[i];
        if (next >= 'a' && next <= 'z') {
            out += static_cast<char16_t>(next - 'a' + 'A');
        } else if (next == '_') {
            out += u'_';
        } else {
            uint16_t unit = 0;
            const char* from = encoded.data() + i + 1;
            if (next != '.' || i + 4 >= encoded.size() || std::from_chars(from, from + 4, unit, 16).ptr != from + 4) throw Error("bad escape in '" + std::string(encoded) + "'");
            out += static_cast<char16_t>(unit);
            i += 4;
        }
    }
    return out;
}

std::string file_of_player(std::u16string_view name) { return '@' + encoded_name(name); }

std::string old_file_of_player(const std::optional<std::u16string_view>& name) {
    if (!name || std::all_of(name->begin(), name->end(), white)) return "_anonymous";
    std::string out;
    for (size_t i = 0; i < name->size() && out.size() < 64; i++) {
        const char16_t c = (*name)[i];
        const bool stays = small(c) || capital(c) || c == u'_' || c == u'.';
        out += stays ? static_cast<char>(c) : '_';
        // Both halves of a pair were one character to it.
        if (c >= 0xD800 && c < 0xDC00 && i + 1 < name->size() && (*name)[i + 1] >= 0xDC00 && (*name)[i + 1] < 0xE000) i++;
    }
    return out;
}

}  // namespace stonebreak::saves
