// The files of players by their names. Names are UTF-16: each unit that is no small letter or digit has its own letters in the file's name.
#pragma once

#include <optional>
#include <string>
#include <string_view>

namespace stonebreak::saves {

std::string encoded_name(std::u16string_view name);
std::u16string decoded_name(std::string_view encoded);  // throws Error for what encoded_name never makes
// The name of the file without .json; nobody has the file of an empty name.
std::string file_of_player(std::u16string_view name);
// What it was while two players could share one (#335).
std::string old_file_of_player(const std::optional<std::u16string_view>& name);

}  // namespace stonebreak::saves
