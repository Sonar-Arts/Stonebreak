// The holders of a world: when they come and go, what is written of them into the world, and what they do by themselves.
//
// Any thread may come in. The maps are locked for the moment of a look or a change and never while the world or the host is called, which may come
// back in. The world itself is its own thread's, so what writes into it is called from there.
#pragma once

#include "game/containers/holders.hpp"
#include "game/world/world.hpp"

#include <array>
#include <atomic>
#include <map>
#include <memory>
#include <mutex>
#include <set>
#include <utility>
#include <string>
#include <vector>

namespace stonebreak {

// By place: bottom up, then along z, then along x.
template <class T>
class HolderMap {
public:
    using Ref = std::shared_ptr<T>;

    explicit HolderMap(int64_t& version) : version_(version) {}

    Ref find(const Pos& p) const {
        const std::lock_guard lock(mutex_);
        const auto it = map_.find(p);
        return it == map_.end() ? nullptr : it->second;
    }
    // Puts `made` there unless there is one, and returns the one that is there.
    Ref add(const Ref& made) {
        const std::lock_guard lock(mutex_);
        const auto [it, added] = map_.try_emplace(made->pos, made);
        if (added) changed();
        return it->second;
    }
    // Returns the one that was there.
    Ref replace(const Ref& made) {
        const std::lock_guard lock(mutex_);
        changed();
        Ref& at = map_[made->pos];
        return std::exchange(at, made);
    }
    Ref take(const Pos& p) {
        const std::lock_guard lock(mutex_);
        const auto it = map_.find(p);
        if (it == map_.end()) return nullptr;
        Ref out = std::move(it->second);
        map_.erase(it);
        changed();
        return out;
    }
    // A walk that lets others add and remove meanwhile: the first one, and the one after a place.
    Ref first() const {
        const std::lock_guard lock(mutex_);
        return map_.empty() ? nullptr : map_.begin()->second;
    }
    Ref after(const Pos& p) const {
        const std::lock_guard lock(mutex_);
        const auto it = map_.upper_bound(p);
        return it == map_.end() ? nullptr : it->second;
    }
    std::vector<Ref> in(const CubePos& cube) const {
        std::vector<Ref> out;
        const std::lock_guard lock(mutex_);
        for (auto it = map_.lower_bound(lowest(cube)); it != map_.end() && it->first.y >> 5 == cube.y; ++it) {
            if (it->first.cube() == cube) out.push_back(it->second);
        }
        return out;
    }
    void remove(const CubePos& cube) {
        const std::lock_guard lock(mutex_);
        for (auto it = map_.lower_bound(lowest(cube)); it != map_.end() && it->first.y >> 5 == cube.y;) {
            if (it->first.cube() == cube) {
                it = map_.erase(it);
                changed();
            } else {
                ++it;
            }
        }
    }
    std::vector<Ref> all() const {
        std::vector<Ref> out;
        const std::lock_guard lock(mutex_);
        out.reserve(map_.size());
        for (const auto& [at, holder] : map_) out.push_back(holder);
        return out;
    }

private:
    static Pos lowest(const CubePos& cube) { return {INT64_MIN, cube.y << 5, INT64_MIN}; }
    void changed() { std::atomic_ref(version_).fetch_add(1, std::memory_order_release); }

    mutable std::mutex mutex_;
    std::map<Pos, Ref> map_;
    int64_t& version_;  // others read it without the lock
};

class Containers final : public CubeKeepers {
public:
    static constexpr int32_t kKinds = SBG_OLD_WORKBENCH;  // those a world has

    Containers(const Content& content, World* world, std::shared_ptr<const Smelter> smelter, const sbg_containers_host& host);

    void attach();
    void close();

    void installed(Cube& cube) override;
    void leaving(Cube& cube) override;
    void stays(Cube& cube) override;
    void gone(const CubePos& cube) override;
    void flush(Cube& cube) override;
    void freeze();

    void tick(float seconds);

    World::CubeRef cube(const CubePos& at) const { return open_world().cube(at); }
    const int64_t* versions() const { return versions_.data(); }
    std::vector<std::shared_ptr<Holder>> all(int32_t kind) const;
    std::shared_ptr<Holder> find(int32_t kind, const Pos& p) const;
    std::shared_ptr<Holder> need(int32_t kind, const Pos& p);

    void placed(int32_t kind, const Pos& p);
    void broken(int32_t kind, const Pos& p, const double* near);
    void persist(int32_t kind, const Pos& p);
    bool cook(const Pos& p, int32_t item);

    void view_chest(const Pos& p, int32_t player, bool open);
    void leave_chests(int32_t player);
    int32_t viewers(const Pos& p) const;

private:
    // The world while it is open.
    World* world() const { return world_.load(std::memory_order_acquire); }
    World& open_world() const;

    bool write(const Pos& p, const std::string& state);
    void announce(Furnace& furnace, const std::string& state);
    void write_fire(const Fire& fire);
    void fire_out(const Pos& p);
    void freeze(Cube& cube);
    void find_fires(Cube& cube);
    void find_furnaces(const Cube& cube);
    void find_grids(const Cube& cube, int32_t kind);
    void lower_lids(const Cube& cube);
    void keep_grids(const CubePos& cube, int32_t kind);
    void tick_furnaces();
    void tick_fires(float seconds);

    HolderMap<Grid>& grids(int32_t kind) { return kind == SBG_CHEST ? chests_ : racks_; }
    const HolderMap<Grid>& grids(int32_t kind) const { return kind == SBG_CHEST ? chests_ : racks_; }

    void changed(int32_t kind, const Pos& p, const std::string& state) const;
    void drop(const Pos& p, double up, const ItemStack& stack, const double* near) const;
    void camps(int32_t what, const CubePos& cube) const;
    void camp(const Pos& p, const char* old) const;

    const Content& content_;
    std::atomic<World*> world_;
    std::shared_ptr<const Smelter> smelter_;  // null: nothing smelts
    sbg_containers_host host_;
    std::atomic<bool> closed_{false};
    bool attached_ = false;

    std::array<int64_t, kKinds> versions_{};
    HolderMap<Furnace> furnaces_{versions_[SBG_FURNACE]};
    HolderMap<Grid> chests_{versions_[SBG_CHEST]};
    HolderMap<Grid> racks_{versions_[SBG_MEAT_RACK]};
    HolderMap<Fire> fires_{versions_[SBG_CAMPFIRE]};

    mutable std::mutex viewers_mutex_;
    std::map<Pos, std::set<int32_t>> viewers_;  // who looks into each chest
};

}  // namespace stonebreak

struct sbg_containers {
    stonebreak::Containers it;
};
