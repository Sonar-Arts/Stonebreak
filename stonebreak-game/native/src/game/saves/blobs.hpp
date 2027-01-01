// What scripts keep with a world, a player or an entity: bytes by name.
#pragma once

#include <cstdint>
#include <map>
#include <optional>
#include <string>
#include <string_view>

namespace stonebreak::saves {

class Blobs {
public:
    // The text a save has: name=base64;name=base64. An entry that is none is left out, with a warning.
    static Blobs read(std::string_view text);
    std::string text() const;  // by name; empty for none

    // 1 .. 64 letters, digits and ._:/-
    static bool is_name(std::string_view name);

    const std::string* find(std::string_view name) const;
    void put(std::string_view name, std::string bytes);  // throws Error for a bad name
    void remove(std::string_view name);
    bool empty() const { return all_.empty(); }
    const std::map<std::string, std::string, std::less<>>& all() const { return all_; }

    bool operator==(const Blobs&) const = default;

private:
    std::map<std::string, std::string, std::less<>> all_;
};

}  // namespace stonebreak::saves
