// Who searches routes for the creatures of a world: the engine's searches (cenda/nav.h) over the cells that bodies collide with, so that a route and who
// walks it cannot disagree about a block.
#pragma once

#include "game/engine.hpp"
#include "stonebreak/minds.h"

#include <memory>
#include <mutex>

namespace stonebreak::minds {

cn_ground_profile profile(const sbg_walk& walk);

class Paths {
public:
    Paths(cp_world* physics, int64_t min_y, int64_t max_y);
    Paths(const Paths&) = delete;
    Paths& operator=(const Paths&) = delete;

    // In the frame of the physics; fails once it has ended.
    cn_world* world();
    void step();
    void end();
    bool ended() const { return world_ == nullptr; }
    void load(sbg_paths_load& out) const;

private:
    void same_frame();

    struct Free {
        void operator()(cn_world* w) const { cn_world_destroy(w); }
    };
    cp_world* physics_;
    std::unique_ptr<cn_world, Free> world_;
    mutable std::mutex ending_;  // the load is asked for by other threads
};

}  // namespace stonebreak::minds

struct sbg_paths {
    std::shared_ptr<stonebreak::minds::Paths> paths;
};
