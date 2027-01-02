// What the server is started with: the file server.json beside its worlds, and over that the command line. A new file is written with the usual values.
#pragma once

#include <cstdint>
#include <filesystem>
#include <optional>
#include <string>
#include <vector>

namespace stonebreak::program {

struct Config {
    std::filesystem::path data;       // where worlds/ and logs/ are
    std::filesystem::path resources;  // the game's files
    std::filesystem::path worldgen;
    std::string world = "world";
    std::optional<int64_t> seed;      // of a new world; none: by chance
    std::optional<int64_t> chance;    // tests: everything left to chance repeats
    std::string address;              // empty: all of this machine's
    int32_t port = 25565;
    int32_t view = 24;                // x 16 blocks
    int32_t connections = 64;
    int32_t connections_per_address = 8;
    int32_t hello_millis = 5000;
    int32_t silence_seconds = 30;
    int32_t keepalive_ticks = 100;
    int32_t outbound_kib = 16384;
    bool console = true;
    bool help = false;
};

// `home`: the folder of the program. Throws std::runtime_error with what is wrong with an argument or the file.
Config configure(const std::vector<std::string>& arguments, const std::filesystem::path& home);
std::string usage();

std::filesystem::path path_of(const std::string& utf8);
std::string text_of(const std::filesystem::path& path);

}  // namespace stonebreak::program
