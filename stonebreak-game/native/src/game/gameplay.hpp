// The game's data in an .sbo, read from the JSON Open Mason writes into it. What it means is decided where it is used: tools (tools.hpp), drops,
// shapes, held items, and the crafting that is still Java's.
#pragma once

#include "game/arena.hpp"
#include "game/json.hpp"
#include "stonebreak/content.h"

#include <memory>
#include <optional>
#include <string>
#include <string_view>

namespace stonebreak {

// The plain struct of the header, with the memory behind it.
struct Gameplay : sbg_gameplay {
    Arena arena;
};

namespace gameplay {

// Lenient: a malformed part counts as not there, a bad row is left out, and the log says so. Throws Error when `root` is no object.
std::unique_ptr<Gameplay> read(const Json& root);
// One "held" object. Throws Error when it is malformed.
std::unique_ptr<Gameplay> read_held(const Json& held);

int32_t parse_tier(std::string_view text);  // -1: neither a number nor a tier's name
std::string tier_name(int32_t tier);
std::optional<std::string> material(std::string_view name);  // lower case; nothing for a blank one
std::string dictionary_name(std::string_view id);

}  // namespace gameplay

}  // namespace stonebreak
