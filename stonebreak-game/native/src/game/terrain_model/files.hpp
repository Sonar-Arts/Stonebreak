// Files and their names. Names are UTF-8 outside, and are shown the way Java shows a path: no doubled separators and none at the end.
#pragma once

#include <cstdint>
#include <filesystem>
#include <optional>
#include <string>
#include <string_view>
#include <vector>

namespace stonebreak::terrain::files {

using Path = std::filesystem::path;

Path path(std::string_view utf8);
std::string text(const Path& p);
Path normal(const Path& p);  // absolute, without . and ..
bool inside(const Path& p, const Path& folder);  // by whole names

bool is_file(const Path& p);
bool is_folder(const Path& p);
bool exists(const Path& p);
int64_t size(const Path& p);  // throws Error, as the two below
int64_t modified_ms(const Path& p);
void set_modified_ms(const Path& p, int64_t ms);

std::optional<std::string> read(const Path& p);  // nothing when it cannot be
void write(const Path& p, std::string_view bytes);
void make_folders(const Path& p);
void move_over(const Path& from, const Path& to);  // replaces what is there
void remove_tree(const Path& p);

std::vector<Path> list(const Path& folder);  // throws Error when it cannot be read; in the order of their names

}  // namespace stonebreak::terrain::files
