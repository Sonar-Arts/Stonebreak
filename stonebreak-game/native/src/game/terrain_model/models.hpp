// The models on this machine, and which of them a world runs: the one it was made with, as long as that is here.
#pragma once

#include "game/terrain_model/machine.hpp"

namespace stonebreak::terrain {

// Java's TerrainModelRef.
struct ModelRef {
    std::string path;        // the folder, from the model's project or absolute
    std::string content_id;  // of a release: what is in it, wherever it lies. "" for a folder that is none
    ModelRef(std::string_view path, std::string_view content_id);
    bool is_release() const { return !content_id.empty(); }
    std::string display_name() const;
};

class Models {
public:
    Models(const Machine& machine, const Places& places) : machine_(machine), places_(places) {}

    std::string default_path() const;  // what new worlds get
    files::Path folder(const std::string& path) const;
    // As it is now. The path is not checked.
    ModelRef ref_of(const std::string& path) const;

    // Why it cannot run and what to do about it, or nothing. Says it of models whose files are still Git LFS pointers too.
    std::optional<std::string> problem(const std::string& path) const;
    void need(const std::string& path) const;  // throws TileError with it

    struct Choice {
        std::string path;
        bool own;
        std::optional<std::string> notice;  // for the player, when it is not the world's own
    };
    Choice resolve(const ModelRef& world) const;

private:
    std::string content_id(const files::Path& folder) const;
    bool same(const ModelRef& ref, const std::string& path) const;
    std::string notice(const ModelRef& ref, const std::string& running, const std::string& why) const;
    std::optional<std::string> find_release(const std::string& content_id) const;
    const Machine& machine_;
    const Places& places_;
};

}  // namespace stonebreak::terrain
