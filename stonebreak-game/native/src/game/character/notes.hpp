// What a player knows of creatures.
#pragma once

#include <map>
#include <optional>
#include <set>
#include <string>
#include <string_view>
#include <vector>

namespace stonebreak::character {

class Discoveries {
public:
    void see(int32_t type, std::string_view variant);
    bool seen(int32_t type, std::string_view variant) const;
    void find_weakness(int32_t type) { weaknesses_.insert(type); }
    bool weakness(int32_t type) const { return weaknesses_.contains(type); }
    void clear();
    void put(int32_t type, const std::vector<std::string>& variants);
    // Null for a type nobody noted anything of.
    const std::vector<const char*>* variants(int32_t type) const;

private:
    struct Seen {
        std::set<std::string, std::less<>> names;
        std::vector<const char*> rows;  // of names
    };
    static void add(Seen& to, std::string name);

    std::map<int32_t, Seen> seen_;
    std::set<int32_t> weaknesses_;
};

}  // namespace stonebreak::character

struct sbg_discoveries {
    stonebreak::character::Discoveries it;
};
