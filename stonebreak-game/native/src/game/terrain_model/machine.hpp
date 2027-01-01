// The machine the game runs on, through its host: what was set for this run, programs, downloads, and whether it can run the terrain model.
#pragma once

#include "game/terrain_model/files.hpp"
#include "stonebreak/terrain_model.h"

#include <functional>
#include <mutex>
#include <optional>
#include <string>
#include <string_view>
#include <vector>

namespace stonebreak::terrain {

inline constexpr const char* MODEL_NAME = "DaedalusTGM-Exp";

struct Specs {
    std::optional<std::string> gpu;
    int64_t vram_mib = -1;
    int64_t ram_mib = -1;
    int32_t cpus = 0;
    std::string text() const;
};
struct Verdict {
    bool enough = false;
    std::string reason;  // what is missing
    Specs specs;
};

// Of the lines "name, MiB" nvidia-smi writes the card the terrain would use: the only one, or with several the second, for the first draws the game.
void pick_gpu(const std::vector<std::string_view>& lines, Specs& into);
Verdict judge(const Specs& specs);
std::string disabled_text(const Verdict& v);

class Machine {
public:
    explicit Machine(const sbg_model_host& host);

    std::optional<std::string> property(const std::string& name) const;
    std::string property(const std::string& name, const char* otherwise) const { return property(name).value_or(otherwise); }
    std::optional<std::string> filled(const std::string& name) const;  // one that is not blank
    bool is(const std::string& name, std::string_view value) const;    // in any case
    int64_t number(const std::string& name, int64_t otherwise) const;  // Long.getLong

    // What the program wrote, line by line, when it ended well. `why` says why it could not be started.
    std::optional<std::vector<std::string>> run(const std::vector<std::string>& command, int32_t seconds, std::string& why) const;
    // The server's answer. Throws Error when there was none.
    int32_t download(const std::string& url, int32_t connect_seconds, int32_t seconds, const std::function<bool(std::string_view)>& take) const;
    sbg_tile_maker maker() const;  // throws Error

    std::optional<files::Path> engine() const;  // the library the model runs on, or what was set instead
    std::optional<files::Path> terrain_library() const { return terrain_; }

    // Whether the terrain model can run here at all. Asked once.
    const Verdict& verdict() const;

private:
    const sbg_model_host host_;
    std::optional<files::Path> engine_, terrain_;
    mutable std::once_flag judged_;
    mutable Verdict verdict_;
};

// The folders of the checkout the game runs in.
class Places {
public:
    explicit Places(const Machine& machine) : machine_(machine) {}
    files::Path root() const;  // the working folder, or the nearest one above it with the model's project
    files::Path project() const;
    files::Path models() const { return root() / "Models"; }
    files::Path logs() const;
    files::Path tools() const { return models() / "tools"; }
    files::Path kernels() const { return models() / "kernel_cache"; }
    files::Path tiles() const { return models() / "tile_cache"; }

private:
    files::Path from_root(const std::string& property, const std::string& otherwise) const;
    const Machine& machine_;
};

}  // namespace stonebreak::terrain
