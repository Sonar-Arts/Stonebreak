// The game's library in a program of its own: the engine and the land's generator behind it, and the game's files, from folders.
//
//     Runtime runtime({.resources = {"resources"}, .worldgen = "libstonebreak_worldgen.so"});
//     sbg_content* content = runtime.content();   // loaded
//     ... each tick: runtime.update();            // files that changed, when they are watched
//
// It talks to the library through its C headers only.
#pragma once

#include "stonebreak/content.h"

#include <filesystem>
#include <memory>
#include <string>
#include <vector>

namespace stonebreak::program {

struct RuntimeOptions {
    std::vector<std::filesystem::path> resources;  // later ones over earlier ones
    std::filesystem::path worldgen;
    std::filesystem::path engine;  // empty: the one the program is linked to
    int threads = 4;
};

class Runtime {
public:
    explicit Runtime(const RuntimeOptions& options);  // throws std::runtime_error with what is missing
    ~Runtime();
    Runtime(const Runtime&) = delete;
    Runtime& operator=(const Runtime&) = delete;

    sbg_content* content() const;
    void update();  // one thread

private:
    struct Inside;
    std::unique_ptr<Inside> in_;
};

// A function of a library that is opened here and stays open.
const void* function_of(const std::filesystem::path& library, const char* name);

}  // namespace stonebreak::program
