// A player's body: one graph poses every one of them, here, at other players', as a decoy and in menus.
#pragma once

#include "game/figures/graph.hpp"
#include "game/vec.hpp"
#include "stonebreak/figures.h"

#include <array>
#include <cstdint>
#include <limits>
#include <memory>
#include <vector>

namespace stonebreak {

// What every player's body shares. A slot has the clip of the same name; one without a clip shows the rest pose, and the log says so: the graph has to
// fall back to clips there are.
class PlayerGraph {
public:
    // Throws Error when the figure has no character that fits.
    PlayerGraph(std::shared_ptr<const Figure> figure, std::shared_ptr<const Graph> graph);

    struct Gesture {
        std::shared_ptr<const Clip> body, view;  // null: that one does not show
    };

    const std::shared_ptr<const Figure>& figure() const { return figure_; }
    const Graph& graph() const { return *graph_; }
    // `bare` leaves the slots empty: the graph over the rest pose.
    std::unique_ptr<GraphBody> body(bool bare) const;
    const Gesture& gesture(size_t g) const { return gestures_[g]; }
    // How long the loop is in which something held is swung, 0 for what is not.
    float swing_seconds(int32_t held_kind) const;
    bool footsteps() const { return footsteps_; }       // the clips say when a foot lands; else the walk's phase does
    bool first_person() const { return first_person_; }  // its owner can see it from its own eyes

    int32_t speed, grounded, in_water, seated, sleeping, flying, crouched, attacking, held_kind, action, bow_draw, gait_rate, first_person_weight, action_hold,
        punch_left;
    int32_t gait, look_at, cast_slot, view_cast_slot, head;
    Vec3f head_rest;  // where the head is before the first pose

private:
    std::shared_ptr<const Figure> figure_;
    std::shared_ptr<const Graph> graph_;
    Clips clips_;
    std::array<Gesture, SBG_GESTURES> gestures_;
    bool footsteps_ = false, first_person_ = false;
};

class PlayerBody {
public:
    PlayerBody(std::shared_ptr<const PlayerGraph> kind, bool bare);

    // Time goes on; every `interval`th call poses, with the time since the last one. Answers SBG_BODY_*.
    int32_t update(float seconds, const sbg_pose_inputs& in, int32_t interval, float* skin, float* world);
    // What the clips of the last pose said should happen, in order; the texts stay until the next one.
    const std::vector<const char*>& events() const { return events_; }

    GraphBody& graph() { return *body_; }
    const PlayerGraph& kind() const { return *kind_; }
    bool posed() const { return posed_; }

private:
    void swing(float seconds, bool runs, const sbg_pose_inputs& in);
    void gesture(int32_t next);
    void play(int32_t slot, int32_t montage, bool loops);
    bool pose(const sbg_pose_inputs& in, float* skin, float* world);  // whether a foot landed
    void aim_head(const sbg_pose_inputs& in);
    bool walk_plants();

    struct Montages {
        int32_t body = -1, view = -1;
    };

    std::shared_ptr<const PlayerGraph> kind_;
    std::unique_ptr<GraphBody> body_;
    std::array<Montages, SBG_GESTURES> montages_;
    std::vector<const char*> events_;
    Vec3f head_;

    float waiting_ = 0;  // seconds not posed yet
    int32_t calls_ = 0;
    bool posed_ = false;
    // What was true in a call that did not pose must not be missed.
    bool attack_seen_ = false, hold_seen_ = false;
    float hold_ = 0;  // how long the punches still go on after the last swing
    float since_swing_ = std::numeric_limits<float>::max();
    int32_t combo_ = 0;  // swings in a row: the second, fourth.. is the left fist's
    bool was_attacking_ = false, parity_ = false;
    // The loop of something held, which ends where it began.
    bool looping_ = false;
    int32_t loop_kind_ = 0;
    float loop_time_ = 0, loop_ends_ = -1;
    int32_t gesture_ = SBG_GESTURE_NONE;
    bool walking_ = false;
    double walked_ = 0;
};

}  // namespace stonebreak
