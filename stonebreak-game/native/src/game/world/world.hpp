// A world: its cubes, every way a cell changes, and who hears of it (stonebreak/world.h says the rest).
#pragma once

#include "game/block_state.hpp"
#include "game/content.hpp"
#include "game/world/cube.hpp"
#include "game/world/growth.hpp"
#include "game/world/leaves.hpp"
#include "game/world/random.hpp"
#include "game/world/states.hpp"
#include "game/world/water.hpp"
#include "stonebreak/world.h"

#include "cenda/physics.h"
#include "cenda/voxel_world.h"

#include <atomic>
#include <functional>
#include <memory>
#include <shared_mutex>
#include <span>
#include <string>
#include <string_view>
#include <unordered_map>
#include <vector>

struct sbg_content;

namespace stonebreak {

// Blocks with something inside (containers/). Their part in a cube's coming and going is at fixed places between the other systems'.
class CubeKeepers {
public:
    virtual ~CubeKeepers() = default;
    virtual void installed(Cube& cube) = 0;
    virtual void leaving(Cube& cube) = 0;  // writes down what the cube's blocks hold, and lets go of camps at their fires
    virtual void stays(Cube& cube) = 0;
    virtual void gone(const CubePos& cube) = 0;
    virtual void flush(Cube& cube) = 0;  // before a save
};

class World {
public:
    using CubeRef = std::shared_ptr<Cube>;

    explicit World(const sbg_world_desc& desc);
    World(const World&) = delete;
    World& operator=(const World&) = delete;

    void close();
    bool closed() const { return closed_.load(std::memory_order_acquire); }
    bool decides() const { return mode_ != SBG_WORLD_CLIENT; }
    int32_t mode() const { return mode_; }

    sbg_content& handle() const { return handle_; }
    const Content& content() const { return content_; }
    const BlockNumbers& blocks() const { return content_.blocks; }
    uint32_t rules(int32_t block) const { return content_.rules(block); }
    bool solid(int32_t block) const {
        const sbg_block* b = content_.block(block);
        return b != nullptr && b->solid != 0;
    }
    WorldRandom& random() { return random_; }
    StateNames& states() const { return states_; }
    const sbg_world_host& host() const { return host_; }
    int64_t nanos() const { return host_.nanos(host_.user); }
    int64_t min_y() const { return min_y_; }
    int64_t max_y() const { return max_y_; }
    bool inside(int64_t y) const { return y >= min_y_ && y < max_y_; }
    cv_world* voxels() const { return voxels_; }
    cp_world* physics() const;
    void set_physics(cp_world* physics) { physics_.store(physics, std::memory_order_release); }

    // ---- Cells ------------------------------------------------------------------------------------------------------------------------------
    int32_t stored(const Pos& p) const { return closed() ? CV_ERR_MISSING : cv_get(voxels_, p.x, p.y, p.z); }  // negative: not known
    int32_t block(const Pos& p) const {  // air where nothing is known
        const int32_t id = stored(p);
        return id <= 0 || content_.block(id) == nullptr ? blocks().AIR : id;
    }
    // The same answer, without the land's generator: where nothing is loaded the other one makes the land to say that it is air. For places that a client
    // names, which may be anywhere: some packets would stop the thread that ticks.
    int32_t block_there(const Pos& p) const { return loaded(p) ? block(p) : blocks().AIR; }
    bool loaded(const Pos& p) const { return !closed() && inside(p.y) && has_cube(p.cube()); }
    bool known(const Pos& p) const { return stored(p) != CV_ERR_MISSING; }
    bool known(const Pos& low, const Pos& high) const;  // the y of the box lies in the world

    int32_t set(const Pos& p, int32_t block, bool player, const char* state, int32_t* before);
    bool set(const Pos& p, int32_t block) { return set(p, block, false, nullptr, nullptr) != SBG_SET_FAILED; }
    bool set_raw(const Pos& p, int32_t block);
    bool set_simulated(const Pos& p, int32_t block);
    void happened(int32_t what, const Pos& p, int32_t value) const { host_.happened(host_.user, what, p.x, p.y, p.z, value); }
    void broken(double x, double y, double z, int32_t block, const Text& state) const { host_.broken(host_.user, x, y, z, block, state ? state->c_str() : nullptr); }

    int32_t state_number(const Pos& p) const;
    Text state(const Pos& p) const;         // raw
    Text own_state(const Pos& p) const;     // the block's own: what blocks' rules read
    void set_state(const Pos& p, TextView state);
    void set_raw_state(const Pos& p, TextView state);
    void set_facing(const Pos& p, int32_t facing);
    void set_anim(const Pos& p, TextView anim);

    int32_t water(const Pos& p) const;
    bool set_water(const Pos& p, int32_t water);
    bool still_water(const Pos& p) const { return block(p) == blocks().WATER && level(water(p)) == SBG_WATER_SOURCE; }
    static int32_t level(int32_t water) { return water >= SBG_WATER_RIVER ? SBG_WATER_SOURCE : water; }

    int32_t snow(const Pos& p) const;
    void set_snow(const Pos& p, int32_t layers);

    // For the rules that take their cells from whoever calls them.
    const sbg_cells* cells() const { return &cells_; }
    std::vector<Pos> drop_torches(const Pos& p, bool gone);
    void touched(int32_t what, int64_t x, int64_t y, int64_t z) const;

    // ---- Cubes ------------------------------------------------------------------------------------------------------------------------------
    bool has_cube(const CubePos& c) const { return !closed() && cv_cube_exists(voxels_, c.x, c.y, c.z) == 1; }
    CubeRef cube(const CubePos& c) const;
    CubeRef need_cube(const CubePos& c);
    std::vector<CubeRef> cubes() const;  // in their order
    using StateVisit = std::function<void(const Pos&, const std::string& raw)>;
    void each_state(const Cube& cube, const StateVisit& visit) const;
    // The same with the blocks' own states; cells that have none are left out.
    void each_own_state(const Cube& cube, const StateVisit& visit) const;

    void stream(cv_stream* stream, const cv_budget& budget);
    void installed(const CubePos& c);
    void reload(const CubePos& c);
    void settle();
    void flush(bool closing);
    void keep(CubeKeepers* keepers) { keepers_ = keepers; }

    void tick(float seconds);

    Water flowing;
    Leaves leaves;
    Saplings saplings;
    Bushes bushes;
    Kelp kelp;
    Soil soil;
    Wheat wheat;

private:
    void changed_cell(const Pos& p, int32_t before, int32_t now);
    void clear_cell(const Pos& p, int32_t now);
    void set_meta(const Pos& p, const Text& before, const Text& next);
    void write_down(Cube& cube);
    void save_plants(const CubePos& c);
    void tell(int32_t what, const CubePos& c) const { host_.cube(host_.user, what, c.x, c.y, c.z); }
    void begin(const CubeRef& cube);
    void leaving(const CubePos& c);
    void stays(const CubePos& c);
    void gone(const CubePos& c);
    void changed(const CubePos& c);

    sbg_content& handle_;
    const Content& content_;
    StateNames& states_;
    cv_world* voxels_;
    int64_t min_y_;
    int64_t max_y_;
    int32_t mode_;
    sbg_world_host host_;
    WorldRandom random_;
    sbg_cells cells_;
    CubeKeepers* keepers_ = nullptr;
    std::atomic<bool> closed_{false};
    mutable std::atomic<cp_world*> physics_{nullptr};  // asked for when it is needed first
    bool sweeping_torches_ = false;

    mutable std::shared_mutex cubes_mutex_;
    mutable std::unordered_map<CubePos, CubeRef, PositionHash> cubes_;  // a detached world adds to it as it is read
};

// The layer of water of the voxel world: level 0..7 | falling 8 | source 16 | (a river's eighth of a turn + 1) << 5.
int32_t water_of(int32_t stored);
int32_t water_stored(int32_t water);
float water_height(int32_t level);

void physics_touched(cp_world* physics, int32_t what, int64_t x, int64_t y, int64_t z);

}  // namespace stonebreak

struct sbg_world : stonebreak::World {
    using World::World;
};

struct sbg_cube {
    stonebreak::World::CubeRef cube;
};
