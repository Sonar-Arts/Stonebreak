// Files of a save: whole or not at all, and never lost.
#pragma once

#include "game/error.hpp"

#include <filesystem>
#include <string>
#include <string_view>

namespace stonebreak::saves {

// A file that was read and makes no sense. One that could not be read is a plain Error: it may be fine, so it stays where it is.
class Unreadable : public Error {
public:
    using Error::Error;
};

std::filesystem::path path_of(std::string_view utf8);
std::string utf8_of(const std::filesystem::path& path);

std::string read_file(const std::filesystem::path& file);
// Beside it first, then in its place; makes the folder. `durable`: also after a power cut.
void replace_file(const std::filesystem::path& file, std::string_view bytes, bool durable);
// <name>.corrupt, or <name>.corrupt.1 and on past earlier ones. Returns where it is now.
std::filesystem::path set_aside(const std::filesystem::path& file);

}  // namespace stonebreak::saves
