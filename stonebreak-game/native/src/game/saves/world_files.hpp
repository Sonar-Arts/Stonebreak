// The folder of a world: which file is which, and what happens when one cannot be read.
#pragma once

#include "game/saves/records.hpp"

#include <filesystem>
#include <optional>
#include <string>
#include <string_view>

namespace stonebreak::saves {

struct Opened {
    int32_t outcome = SBG_NOT_OPENED;
    std::optional<WorldRecord> world;
    std::optional<PlayerRecord> player;
    std::optional<std::string> error;
    std::optional<std::string> world_notice;
    std::optional<std::string> player_notice;
};

// Keeps nothing but the path, so there may be any number of them for a world.
class WorldFiles {
public:
    explicit WorldFiles(std::filesystem::path folder) : folder_(std::move(folder)) {}

    void write(const WorldRecord& world) const;
    // A world that begins: all that its land depends on, for good, and its first record. Before anything else of it: what has cubes and no record is not
    // opened any more.
    void begin(const WorldRecord& world) const;
    void write(const PlayerRecord& player) const;
    Opened open(LocalTime now) const;

    // Everybody but the host. No name is an empty one.
    using Name = std::optional<std::u16string_view>;
    void write_player(const Name& name, std::string_view bytes) const;
    std::optional<std::string> read_player(const Name& name) const;
    std::filesystem::path set_player_aside(const Name& name) const;  // where it is now, below the folder

    static bool has_store_files(const std::filesystem::path& folder);
    // Chunks of the first format: 16 x 16 columns, which nothing reads any more.
    static bool has_old_chunks(const std::filesystem::path& folder);

private:
    std::filesystem::path player_file(const Name& name) const;
    std::optional<std::filesystem::path> there(const Name& name) const;
    bool anything_saved() const;

    std::optional<WorldRecord> read_world(const char* file) const;
    void open_record(Opened& o) const;
    void from_creation(Opened& o, const std::string& why, const std::optional<std::string>& aside) const;
    void accept(Opened& o, WorldRecord world) const;
    void open_player(Opened& o, LocalTime now) const;

    std::filesystem::path folder_;
};

// Each user's own folder; `instead` when it is not blank.
std::filesystem::path save_folder(int32_t which, std::string_view instead, const std::optional<std::string>& home);

}  // namespace stonebreak::saves
