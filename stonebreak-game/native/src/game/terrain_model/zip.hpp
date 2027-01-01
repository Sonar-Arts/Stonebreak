// As much of zip as a Python wheel needs: stored and deflated files, no encryption, no zip64.
#pragma once

#include "game/terrain_model/files.hpp"

#include <functional>
#include <optional>
#include <string>
#include <string_view>

namespace stonebreak::terrain {

// Writes each file of the archive that `where` names a place for. Throws Error for a broken one; a file that is no archive has no files.
void unzip(const files::Path& archive, const std::function<std::optional<files::Path>(std::string_view name)>& where);

// Gives what it makes of deflated bytes to `out`, part by part.
void inflate(std::string_view deflated, const std::function<void(std::string_view)>& out);

}  // namespace stonebreak::terrain
