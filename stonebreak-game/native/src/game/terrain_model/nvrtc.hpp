// The CUDA compiler the model's kernels are made with: one release of NVIDIA's for every machine, so that the same kernels, and so the same tiles,
// come out everywhere. A compiler that is installed on the machine is never used.
#pragma once

#include "game/terrain_model/machine.hpp"

#include <atomic>
#include <map>

namespace stonebreak::terrain {

inline constexpr const char* NVRTC_VERSION = "12.9.86";

using Pins = std::map<std::string, std::string>;  // file -> SHA-256

struct Wheel {
    std::string url;
    std::string sha256;
    int64_t size;
    std::string library;  // the one of its files the engine opens
    Pins files;
};
// NVIDIA's package for this system, none where there is none.
std::optional<Wheel> wheel_for(std::string_view os, std::string_view arch);

// Whether all of them are in the folder as they should be. One whose size and time are as noted in .verified is not read again.
bool verify(const files::Path& folder, const Pins& pins);
// Takes them out of the package, and puts the folder in its place only when they are right. Throws Error.
void unpack(const files::Path& wheel, const files::Path& folder, const Pins& pins);

class Nvrtc {
public:
    using Progress = std::function<void(const std::string& text, double fraction)>;
    using Note = std::function<void(const std::string& line)>;

    Nvrtc(const Machine& machine, const Places& places) : machine_(machine), places_(places) {}
    std::optional<files::Path> installed() const;
    // Downloads it when it is not here. Throws TileError.
    files::Path locate(const Note& note, const Progress& progress) const;
    void download(const Wheel& wheel, const files::Path& folder, const Note& note, const Progress& progress) const;  // throws Error

private:
    std::optional<files::Path> set() const;
    std::optional<Wheel> wheel() const { return wheel_for(machine_.property("os.name", ""), machine_.property("os.arch", "")); }
    files::Path folder() const { return places_.tools() / "nvrtc" / NVRTC_VERSION; }
    const Machine& machine_;
    const Places& places_;
    mutable std::atomic<bool> warned_{false};
};

}  // namespace stonebreak::terrain
