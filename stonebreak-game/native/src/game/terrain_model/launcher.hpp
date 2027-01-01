// Opens the model: which files, which card, how much memory.
#pragma once

#include "game/terrain_model/models.hpp"
#include "game/terrain_model/nvrtc.hpp"
#include "game/terrain_model/service.hpp"

namespace stonebreak::terrain {

int32_t lanes_for(int64_t vram_mib, int64_t ram_mib);
int64_t host_cache_for(int64_t ram_mib);  // bytes
int64_t parse_bytes(const std::string& s);  // "8G", "512m", "1.5K"; throws Error

class Launcher {
public:
    Launcher(const Machine& machine, const Places& places, const Models& models, const Nvrtc& nvrtc, std::function<std::string()> model)
        : machine_(machine), places_(places), models_(models), nvrtc_(nvrtc), model_(std::move(model)) {}

    std::string model() const { return model_(); }
    files::Path exported() const;  // where its networks are
    int32_t device() const;        // of CUDA; throws TileError

    struct Opened {
        std::unique_ptr<Maker> maker;
        std::string export_key;
        int32_t device;
    };
    Opened open() const;                     // loads the networks, compiles nothing yet; throws TileError
    std::shared_ptr<Service> start() const;  // throws TileError

    int32_t lanes() const;
    int64_t host_cache_bytes() const;
    int64_t pool_keep_bytes() const;
    int64_t disk_cache_bytes() const;

private:
    int64_t megabytes(const std::string& property, int64_t otherwise) const;
    const Machine& machine_;
    const Places& places_;
    const Models& models_;
    const Nvrtc& nvrtc_;
    const std::function<std::string()> model_;
};

}  // namespace stonebreak::terrain
