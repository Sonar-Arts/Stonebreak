#include "game/figures/figures.hpp"

#include "game/content.hpp"
#include "game/error.hpp"

namespace stonebreak {

using mason::host::Load;

namespace {

// Creatures, and vehicles (the dinghy).
constexpr const char* kFolders[] = {"/sbe/Mobs", "/sbe/Vehicles"};

}  // namespace

Figures::Figures(mason::host::Assets& assets, const Content& content)
    : assets_(assets),
      figures_(assets.type<Loaded>("figure", [this, sbos = content.sbo_type()](Load& load) -> Loaded {
          // The same file the block or item is made of.
          if (load.id().ends_with(".sbo")) return Figure::of(*load.require(sbos, load.id()), load.id(), models_, true);
          return Figure::read(load.read(load.id()), load.id(), models_, true);
      })),
      catalogs_(assets.type<Catalog>("figure catalog", [figures = figures_](Load& load) {
          Catalog all;
          for (const char* folder : kFolders) {
              const std::vector<std::string> files = load.list(folder, ".sbe");
              for (const std::string& file : files) load.prepare(figures, file);
              for (const std::string& file : files) {
                  try {
                      all.emplace_back(file, *load.require(figures, file));
                  } catch (const mason::host::Error& e) {
                      log::error(file + " left out of " + folder + ": " + e.what());
                  }
              }
          }
          return all;
      })),
      graphs_(assets.type<std::shared_ptr<const Graph>>("animation graph", [](Load& load) { return Graph::read(load.read(load.id()), load.id()); })) {
    assets.on_reload(figures_, std::function<void(const std::string&, const Loaded*, const Loaded&)>([this](const auto&, const auto*, const auto&) { changed_ = true; }));
    assets.on_reload(catalogs_, std::function<void(const std::string&, const Catalog*, const Catalog&)>([this](const auto&, const auto*, const auto&) { changed_ = true; }));
}

namespace {

// The value of an asset that stays held from the first time on.
template <class T>
T held(std::mutex& mutex, std::map<std::string, mason::host::Asset<T>>& all, mason::host::Assets& assets, const mason::host::AssetType<T>& type,
       const std::string& path) {
    mason::host::Asset<T>* asset = nullptr;
    {
        const std::lock_guard lock(mutex);
        asset = &all[path];
        if (!*asset) *asset = assets.acquire(type, path);
    }
    return *asset->get();  // stays where it is: nobody takes one out of the map
}

}  // namespace

Figures::Loaded Figures::at(const std::string& path) { return held(mutex_, held_, assets_, figures_, path); }

std::shared_ptr<const Graph> Figures::graph(std::string path) {
    if (!path.starts_with('/')) path.insert(path.begin(), '/');
    return held(mutex_, held_graphs_, assets_, graphs_, path);
}

int32_t Figures::take() {
    {
        const std::lock_guard lock(mutex_);
        if (!held_catalog_) held_catalog_ = assets_.acquire(catalogs_, SBG_FIGURES);
    }
    const std::shared_ptr<const Catalog> all = held_catalog_.get();
    decltype(by_id_) now;
    for (const auto& [path, figure] : *all) now.insert_or_assign(figure->id, figure);
    const auto count = static_cast<int32_t>(now.size());
    {
        const std::lock_guard lock(mutex_);
        by_id_.swap(now);
    }
    forget();
    return count;
}

Figures::Loaded Figures::of(std::string_view id) const {
    const std::lock_guard lock(mutex_);
    const auto it = by_id_.find(id);
    return it == by_id_.end() ? nullptr : it->second;
}

void Figures::forget() {
    Loaded player;  // these go after the lock
    std::shared_ptr<const PlayerGraph> graph;
    const std::lock_guard lock(mutex_);
    player.swap(player_);
    graph.swap(player_graph_);
    changed_ = false;
    version_++;
}

Figures::Loaded Figures::player() {
    {
        const std::lock_guard lock(mutex_);
        if (player_) return player_;
    }
    const Loaded loaded = at(SBG_PLAYER_FIGURE);
    (void)loaded->fitting_character();
    const std::lock_guard lock(mutex_);
    if (!player_) player_ = loaded;
    return player_;
}

namespace {

std::string graph_of(const Figure& figure) {
    std::string path = figure.character().graph();
    if (path.empty()) throw Error(figure.called() + ": its character names no animation graph (.omchar animGraph)");
    return path;
}

}  // namespace

std::shared_ptr<const PlayerGraph> Figures::player_graph() {
    {
        const std::lock_guard lock(mutex_);
        if (player_graph_) return player_graph_;
    }
    const Loaded who = player();
    const auto made = std::make_shared<const PlayerGraph>(who, graph(graph_of(*who)));
    const std::lock_guard lock(mutex_);
    if (!player_graph_) player_graph_ = made;
    return player_graph_;
}

std::shared_ptr<const MobGraph> Figures::mob_graph(const Loaded& figure, int32_t type, const sbg_mob_ride& ride) {
    (void)figure->fitting_character();
    MobGraph::Ride r{nullptr, ride.walk, ride.run};
    if (ride.clips_of != nullptr) {
        const Loaded theirs = player();
        r.clips = std::string_view(theirs->id) == ride.clips_of ? theirs : of(ride.clips_of);
        if (!r.clips) throw Error(std::string("clip source ") + ride.clips_of + " not found");
    }
    return std::make_shared<const MobGraph>(figure, graph(graph_of(*figure)), type, std::move(r));
}

}  // namespace stonebreak
