// Creatures' bodies: those under an animation graph, and those that show one clip after the other.
#pragma once

#include "game/figures/graph.hpp"
#include "stonebreak/figures.h"

#include <array>
#include <cstdint>
#include <functional>
#include <memory>
#include <optional>
#include <string>

namespace stonebreak {

// What every body of one kind of creature shares: its graph, which its character names, the clips in the graph's slots, and its own clips that do not
// loop (attacks), which are played over them while what it does lasts.
class MobGraph {
public:
    struct Ride {
        std::shared_ptr<const Figure> clips;  // whose clips are in the slots, turned into this body's; null: its own
        float walk = 1, run = 2;              // its paces, as multiples of its move speed
    };
    // Throws Error when the figure has no character that fits, no default look, or the graph no walk.
    MobGraph(std::shared_ptr<const Figure> figure, std::shared_ptr<const Graph> graph, int32_t type, Ride ride);

    const std::shared_ptr<const Figure>& figure() const { return figure_; }
    const Ride& ride() const { return ride_; }
    const Graph& graph() const { return *graph_; }
    std::unique_ptr<GraphBody> body() const;
    const std::array<std::shared_ptr<const Clip>, SBG_MOB_BEHAVIOURS>& montages() const { return montages_; }

    int32_t speed = -1, grounded = -1, in_water = -1, gait_rate = -1, montage_slot = -1;
    // The graph's speed for its walk and its run, and how fast these clips carry this body at rate 1.
    float walk_point = 0, run_point = 0, walk_natural = 0, run_natural = 0;

private:
    // The caller's; null when the clips are its own.
    cc_retargeter* new_retargeter() const;

    std::shared_ptr<const Figure> figure_;
    std::shared_ptr<const Graph> graph_;
    Ride ride_;
    Clips clips_;
    std::array<std::shared_ptr<const Clip>, SBG_MOB_BEHAVIOURS> montages_;
};

class MobBody {
public:
    explicit MobBody(std::shared_ptr<const MobGraph> kind);

    void update(const sbg_mob_step& step, float* skin, float* world);
    GraphBody& graph() { return *body_; }
    float speed_param() const { return speed_param_; }
    float gait_rate() const { return gait_rate_; }

private:
    float param_of(float speed, float move_speed) const;
    float rate_of(float speed, float param, float body_scale) const;
    void show(int32_t behaviour);

    std::shared_ptr<const MobGraph> kind_;
    std::unique_ptr<GraphBody> body_;
    std::array<int32_t, SBG_MOB_BEHAVIOURS> montages_{};
    int32_t behaviour_ = SBG_NONE;
    bool playing_ = false;
    float speed_param_ = 0, gait_rate_ = 0;
};

// Clips that run into each other instead of cutting: at a change the pose it was in and the way it was moving fade into the new clip.
class ClipBody {
public:
    ClipBody(std::shared_ptr<const Figure> figure, std::string_view look, float fade_seconds);

    // To `clip_time` of the clip of a state; no state, or one without a clip, is at rest.
    void update(float seconds, const std::optional<std::string_view>& state, float clip_time, float* skin, float* world);

private:
    std::shared_ptr<const Figure> figure_;
    float fade_;
    Owned<cr_poses, cr_poses_destroy> poses_;
    Owned<cr_inertia, cr_inertia_destroy> inertia_;
    std::optional<std::string> state_;
    bool posed_ = false;
};

}  // namespace stonebreak
