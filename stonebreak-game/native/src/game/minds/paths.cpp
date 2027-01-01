#include "game/minds/paths.hpp"

#include "game/error.hpp"

#include <algorithm>
#include <string>

namespace stonebreak::minds {

cn_ground_profile profile(const sbg_walk& w) {
    return {w.height, w.around, w.step, w.climb, w.climb_out, w.fall, w.swims != 0 ? 1 : 0, w.wade_cost, w.swim_cost, w.step_cost, w.jump_cost, w.fall_cost};
}

Paths::Paths(cp_world* physics, int64_t min_y, int64_t max_y) : physics_(physics) {
    cn_world_desc d{};
    d.physics = physics;
    d.solid_mask = SBG_STOPS_MOB;
    d.fluid_mask = SBG_FLUID_WATER;
    d.max_in_flight = SBG_PATHS_MOST;
    d.min_y = min_y;
    d.max_y = max_y;
    world_.reset(cn_world_create(&d));
    if (world_ == nullptr) throw Error(std::string("cn_world_create: ") + cn_last_error());
    same_frame();
}

// Positions handed to the physics, to the searches and to those who walk are all measured from one point.
void Paths::same_frame() {
    int64_t want[3] = {0, 0, 0}, have[3] = {0, 0, 0};
    if (cp_get_origin(physics_, want) != CP_OK || cn_world_get_origin(world_.get(), have) != CN_OK || std::equal(want, want + 3, have)) return;
    if (cn_world_set_origin(world_.get(), want[0], want[1], want[2]) != CN_OK) throw Error(std::string("cn_world_set_origin: ") + cn_last_error());
}

cn_world* Paths::world() {
    if (ended()) throw Error("no routes are searched here any more");
    same_frame();
    return world_.get();
}

void Paths::step() {
    if (cn_world_step(world(), SBG_PATHS_BUDGET) < 0) throw Error(std::string("cn_world_step: ") + cn_last_error());
}

void Paths::end() {
    const std::lock_guard lock(ending_);
    world_.reset();
}

void Paths::load(sbg_paths_load& out) const {
    out = {};
    const std::lock_guard lock(ending_);
    if (ended()) return;
    cn_stats s{};
    cn_stats_get(world_.get(), &s);
    out = {s.submitted, s.rejected, s.completed, s.failed, s.partial, s.search_nanos, s.in_flight, 0};
}

}  // namespace stonebreak::minds
