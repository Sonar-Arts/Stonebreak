#include "game/saves/world_files.hpp"

#include "game/saves/files.hpp"
#include "game/saves/player_names.hpp"
#include "game/saves/text.hpp"

#include <cstdlib>

#if !defined(_WIN32)
#include <pwd.h>
#include <unistd.h>
#endif

namespace fs = std::filesystem;

namespace stonebreak::saves {

namespace {

constexpr const char* kMetadata = "metadata.json";
constexpr const char* kCreation = "world.json";
constexpr const char* kPlayer = "player.json";
constexpr const char* kPlayers = "players";
constexpr const char* kCubes = "cubes";
constexpr const char* kOldChunks = "chunks";

bool is_there(const fs::path& p) {
    std::error_code error;
    return fs::exists(p, error);
}
bool is_folder(const fs::path& p) {
    std::error_code error;
    return fs::is_directory(p, error);
}
bool is_file(const fs::path& p) {
    std::error_code error;
    return fs::is_regular_file(p, error);
}

// Whether `wanted` is true of a file in the folder or in one of its folders. Throws fs::filesystem_error.
template <class Wanted>
bool any_below(const fs::path& folder, const Wanted& wanted) {
    for (auto it = fs::recursive_directory_iterator(folder); it != fs::recursive_directory_iterator(); ++it) {
        if (it.depth() >= 1) it.disable_recursion_pending();
        if (is_file(it->path()) && wanted(it->path())) return true;
    }
    return false;
}

// The library's way to fail instead of the file system's.
template <class Body>
auto files(const Body& body) -> decltype(body()) {
    try {
        return body();
    } catch (const fs::filesystem_error& e) {
        throw Error(utf8_of(e.path1()) + ": " + e.code().message());
    }
}

}  // namespace

// ---- which worlds can be opened -----------------------------------------------------------------------------------------------------------------

bool WorldFiles::has_store_files(const fs::path& folder) {
    try {
        for (const auto& entry : fs::directory_iterator(folder / kCubes)) {
            if (is_file(entry.path())) return true;
        }
    } catch (const fs::filesystem_error&) {  // no such folder, or none of ours
    }
    return false;
}

bool WorldFiles::has_old_chunks(const fs::path& folder) {
    try {
        return is_folder(folder / kOldChunks) && any_below(folder / kOldChunks, [](const fs::path& p) { return utf8_of(p.filename()).ends_with(".sbc"); });
    } catch (const fs::filesystem_error&) {
        return false;
    }
}

std::optional<std::string> refusal(int32_t format, int64_t min_y, int64_t max_y, int32_t cube_edge, const std::string& folder) {
    const std::string because = "Incompatible version: ";
    if (format != SBG_SAVE_FORMAT) {
        return because + "this world was saved by " + (format < SBG_SAVE_FORMAT ? "an older" : "a newer") + " version of Stonebreak (save format " + std::to_string(format)
               + ") and cannot be opened by this one.";
    }
    if (min_y != SBG_MIN_Y || max_y != SBG_MAX_Y || cube_edge != SBG_SAVE_CUBE_EDGE) {
        return because + "this world was made with another world height (y " + std::to_string(min_y) + " to " + std::to_string(max_y) + ", cubes of " + std::to_string(cube_edge)
               + ") and cannot be opened.";
    }
    // Chunks and no cubes: an old world, whatever its record says.
    if (!folder.empty() && WorldFiles::has_old_chunks(path_of(folder)) && !is_folder(path_of(folder) / kCubes)) {
        return because + "this world holds chunk files of an older version of Stonebreak and cannot be opened by this one.";
    }
    return std::nullopt;
}

// ---- records --------------------------------------------------------------------------------------------------------------------------------------

void WorldFiles::write(const WorldRecord& world) const { replace_file(folder_ / kMetadata, world.text(), true); }
void WorldFiles::begin(const WorldRecord& world) const {
    replace_file(folder_ / kCreation, world.text(), true);
    write(world);
}
void WorldFiles::write(const PlayerRecord& player) const { replace_file(folder_ / kPlayer, player.text(), true); }

std::optional<WorldRecord> WorldFiles::read_world(const char* file) const {
    if (!is_there(folder_ / file)) return std::nullopt;
    const std::string bytes = read_file(folder_ / file);
    try {
        return WorldRecord::read(bytes);
    } catch (const Error& e) {
        throw Unreadable(std::string(file) + " is unreadable: " + e.what());
    }
}

// Whether there is more of this world than its metadata. Only without it a folder is a new world: else its first save would replace the old one.
bool WorldFiles::anything_saved() const {
    return files([&] {
        if (is_there(folder_ / kPlayer) || is_folder(folder_ / kPlayers)) return true;
        for (const auto& entry : fs::directory_iterator(folder_)) {
            if (utf8_of(entry.path().filename()).starts_with(std::string(kMetadata) + ".corrupt")) return true;
        }
        if (has_store_files(folder_)) return true;
        return is_folder(folder_ / kOldChunks) && any_below(folder_ / kOldChunks, [](const fs::path&) { return true; });
    });
}

Opened WorldFiles::open(LocalTime now) const {
    Opened o;
    try {
        open_record(o);
    } catch (const Error& e) {
        // Not even read: it may be there and fine, so nothing is touched.
        log::error(std::string("[LOAD] Failed: ") + e.what());
        o = Opened();
        o.error = std::string("World metadata could not be read (") + e.what() + "); the world was not opened.";
    }
    if (o.outcome == SBG_OPENED) open_player(o, now);
    return o;
}

void WorldFiles::open_record(Opened& o) const {
    try {
        if (auto world = read_world(kMetadata)) {
            accept(o, std::move(*world));
        } else if (anything_saved()) {
            from_creation(o, "metadata.json is missing but the world has saved data", std::nullopt);
        } else {
            o.outcome = SBG_NO_WORLD;
            o.error = "World metadata not found";
        }
    } catch (const Unreadable& broken) {
        log::error(std::string("[LOAD] ") + broken.what());
        std::string aside;
        try {
            aside = utf8_of(set_aside(folder_ / kMetadata).filename());
        } catch (const Error& e) {  // the next save would replace it
            o.error = std::string("World metadata is unreadable and could not be set aside (") + e.what() + "); the world was not opened.";
            return;
        }
        from_creation(o, broken.what(), aside);
    }
}

// The record of the world's making has all that its land depends on. What only the metadata had begins again.
void WorldFiles::from_creation(Opened& o, const std::string& why, const std::optional<std::string>& aside) const {
    const std::string kept = aside ? " (the damaged file was kept as " + *aside + ")" : "";
    std::optional<WorldRecord> world;
    try {
        world = read_world(kCreation);
    } catch (const Error& e) {
        o.error = "World metadata is lost" + kept + " and world.json cannot replace it (" + e.what() + "); the world was not opened.";
        return;
    }
    if (!world) {
        o.error = "World metadata is lost" + kept + " and there is no world.json to rebuild it from; the world was not opened.";
        return;
    }
    accept(o, std::move(*world));
    if (o.outcome != SBG_OPENED) return;
    o.world_notice = "This world's metadata could not be read" + kept
                     + "; it was rebuilt from world.json. The terrain is unchanged, but play time, world time, weather and world settings were reset.";
    log::error("[LOAD] " + why + ": " + *o.world_notice);
}

void WorldFiles::accept(Opened& o, WorldRecord world) const {
    if (auto why = refusal(world.format, world.min_y, world.max_y, world.cube_edge, utf8_of(folder_))) {
        log::error("[LOAD] " + *why);
        o.outcome = SBG_INCOMPATIBLE;
        o.error = std::move(why);
        return;
    }
    o.outcome = SBG_OPENED;
    o.world = std::move(world);
}

void WorldFiles::open_player(Opened& o, LocalTime now) const {
    try {
        if (is_there(folder_ / kPlayer)) o.player = PlayerRecord::read(read_file(folder_ / kPlayer), now);
        return;
    } catch (const Error& e) {
        log::error(std::string("[LOAD] player.json is unreadable: ") + e.what());
    }
    try {
        o.player_notice = "Your saved player data could not be read; it was kept as " + utf8_of(set_aside(folder_ / kPlayer).filename()) + " and you start fresh.";
    } catch (const Error& e) {
        o.player_notice = std::string("Your saved player data could not be read or set aside (") + e.what() + "); the next save will replace it.";
    }
    log::error("[LOAD] " + *o.player_notice);
}

// ---- everybody else's -----------------------------------------------------------------------------------------------------------------------------

fs::path WorldFiles::player_file(const Name& name) const { return folder_ / kPlayers / path_of(file_of_player(name.value_or(u"")) + ".json"); }

// Where a player's file is: the right one, or one from before. That one is looked for in the list of the folder, so that where Bob.json and
// bob.json are the same file bob does not get Bob's.
std::optional<fs::path> WorldFiles::there(const Name& name) const {
    fs::path file = player_file(name);
    if (is_there(file)) return file;
    const fs::path folder = folder_ / kPlayers;
    if (!is_folder(folder)) return std::nullopt;
    const std::string before = old_file_of_player(name) + ".json";
    return files([&]() -> std::optional<fs::path> {
        for (const auto& entry : fs::directory_iterator(folder)) {
            if (utf8_of(entry.path().filename()) == before && is_file(entry.path())) return entry.path();
        }
        return std::nullopt;
    });
}

void WorldFiles::write_player(const Name& name, std::string_view bytes) const { replace_file(player_file(name), bytes, true); }

std::optional<std::string> WorldFiles::read_player(const Name& name) const {
    const auto file = there(name);
    if (!file) return std::nullopt;
    const fs::path right = player_file(name);
    // No old one may stay, or it would come back once the new one is set aside.
    if (*file != right) files([&] { fs::rename(*file, right); });
    return read_file(right);
}

fs::path WorldFiles::set_player_aside(const Name& name) const { return fs::path(kPlayers) / set_aside(there(name).value_or(player_file(name))).filename(); }

// ---- where it all is ------------------------------------------------------------------------------------------------------------------------------

namespace {

std::optional<std::string> environment(const char* name) {
    const char* v = std::getenv(name);
    return v == nullptr || blank(v) ? std::nullopt : std::optional<std::string>(v);
}

fs::path home_of(const std::optional<std::string>& home) {
    if (home) return path_of(*home);
#if defined(_WIN32)
    return path_of(environment("USERPROFILE").value_or("."));
#else
    if (const auto set = environment("HOME")) return path_of(*set);
    const passwd* user = getpwuid(getuid());
    return user == nullptr ? fs::path(".") : path_of(user->pw_dir);
#endif
}

fs::path data_folder(std::string_view instead, const std::optional<std::string>& home) {
    if (!blank(instead)) return path_of(instead);
    constexpr const char* kName = "Stonebreak";
#if defined(_WIN32)
    if (const auto data = environment("APPDATA")) return path_of(*data) / kName;
    return home_of(home) / "AppData" / "Roaming" / kName;
#elif defined(__APPLE__)
    return home_of(home) / "Library" / "Application Support" / kName;
#else
    if (const auto data = environment("XDG_DATA_HOME")) return path_of(*data) / kName;
    return home_of(home) / ".local" / "share" / kName;
#endif
}

}  // namespace

fs::path save_folder(int32_t which, std::string_view instead, const std::optional<std::string>& home) {
    constexpr const char* kFolders[] = {"worlds", "backups", "menu-showcase"};  // backups are no worlds, and no part of one's size
    if (which < 0 || which > SBG_FOLDER_SHOWCASE) throw Error("no folder " + std::to_string(which));
    return data_folder(instead, home) / kFolders[which];
}

}  // namespace stonebreak::saves
