// The figures of a running game: their files as assets, and who is in the catalog.
#pragma once

#include "game/figures/figure.hpp"
#include "game/figures/mob_body.hpp"
#include "game/figures/player_body.hpp"

#include "mason/host/assets.hpp"

#include <atomic>
#include <map>
#include <memory>
#include <mutex>
#include <string>
#include <string_view>
#include <utility>
#include <vector>

namespace stonebreak {

class Content;

class Figures {
public:
    using Loaded = std::shared_ptr<const Figure>;
    using Catalog = std::vector<std::pair<std::string, Loaded>>;  // path and figure

    // The registry's assets live in `assets`, which goes after this.
    Figures(mason::host::Assets& assets, const Content& content);
    Figures(const Figures&) = delete;
    Figures& operator=(const Figures&) = delete;

    const mason::host::AssetType<Loaded>& type() const { return figures_; }
    const mason::host::AssetType<Catalog>& catalog_type() const { return catalogs_; }

    // Whom to ask for models from now on. Before the first figure.
    void read_models_by(ModelReader reader) { models_ = std::move(reader); }
    Loaded read(std::string_view bytes, const std::string& called) const { return Figure::read(bytes, called, models_); }

    // Waits while it loads; stays loaded from then on. Throws mason::host::Error when it cannot be loaded.
    Loaded at(const std::string& path);

    int32_t take();
    Loaded of(std::string_view id) const;  // null: it is not in the catalog
    void forget();
    int32_t version() const { return version_; }
    bool changed() const { return changed_; }  // files were reloaded since the last forget

    // The player character, checked against its skeleton.
    Loaded player();

    // An .omanimgraph by its path, with a '/' in front or not.
    std::shared_ptr<const Graph> graph(std::string path);
    // The player's graph over the player; the same one until figures are forgotten.
    std::shared_ptr<const PlayerGraph> player_graph();
    // Throws Error when its character names no graph, or `clips_of` is nobody.
    std::shared_ptr<const MobGraph> mob_graph(const Loaded& figure, int32_t type, const sbg_mob_ride& ride);

private:
    mason::host::Assets& assets_;
    ModelReader models_ = read_model;
    mason::host::AssetType<Loaded> figures_;
    mason::host::AssetType<Catalog> catalogs_;
    mason::host::AssetType<std::shared_ptr<const Graph>> graphs_;
    std::atomic<int32_t> version_{0};
    std::atomic<bool> changed_{false};

    mutable std::mutex mutex_;  // for the rest; not held while something loads
    std::map<std::string, mason::host::Asset<Loaded>> held_;
    std::map<std::string, mason::host::Asset<std::shared_ptr<const Graph>>> held_graphs_;
    mason::host::Asset<Catalog> held_catalog_;
    std::map<std::string, Loaded, std::less<>> by_id_;
    Loaded player_;
    std::shared_ptr<const PlayerGraph> player_graph_;
};

}  // namespace stonebreak
