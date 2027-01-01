// One creature's mind: what it chooses, how it gets where it wants to (stonebreak/minds.h says the rest).
#pragma once

#include "game/living/entity.hpp"
#include "game/minds/paths.hpp"
#include "game/minds/roster.hpp"

#include <algorithm>
#include <memory>
#include <mutex>
#include <optional>
#include <vector>

namespace stonebreak::minds {

// What is done once and then held.
bool once(int32_t behaviour);

// The walk a creature is capable of: a creature that can jump higher plans ways another will not.
sbg_walk walk_of(const living::Entity& e, bool at_home);

// The way of an agent of the engine, as it was when it changed last: other threads draw it.
class Route {
public:
    template <class Read>  // (double* xyz, int32_t cap, int32_t* complete) -> points
    void changed(const Read& read, const int64_t origin[3]);
    int32_t give(double* xyz, int32_t cap, int32_t* complete) const;

private:
    mutable std::mutex mutex_;
    std::vector<double> points_;
    int32_t complete_ = 0;
};

template <class Read>
void Route::changed(const Read& read, const int64_t origin[3]) {
    int32_t complete = 0;
    std::vector<double> points(static_cast<size_t>(std::max(0, read(nullptr, 0, &complete))) * 3);
    if (!points.empty()) read(points.data(), static_cast<int32_t>(points.size() / 3), &complete);
    for (size_t i = 0; i < points.size(); ++i) points[i] += static_cast<double>(origin[i % 3]);
    const std::lock_guard lock(mutex_);
    points_ = std::move(points);
    complete_ = points_.empty() ? 0 : complete;
}

// An agent measures from one point, which is always that of the physics.
struct Frame {
    int64_t at[3] = {0, 0, 0};
    explicit Frame(const cp_world* physics) { follow(physics); }
    bool follow(const cp_world* physics);  // whether it moved
    Vec3d in(const Vec3d& p) const { return {p.x - static_cast<double>(at[0]), p.y - static_cast<double>(at[1]), p.z - static_cast<double>(at[2])}; }
    Vec3d out(double x, double y, double z) const { return {x + static_cast<double>(at[0]), y + static_cast<double>(at[1]), z + static_cast<double>(at[2])}; }
};

// On the ground: how it turns and hops, and the way it walks.
class Legs {
public:
    Legs(living::Entity& self, sbg_mind_state& state, float turn, float hop_speed, float hop_seconds);

    void walk(const sbg_walk& walk);
    bool walks() const { return agent_ != nullptr; }

    void rest(float seconds);
    void go(float x, float z, float speed, float seconds, bool hops);
    bool rise();
    void halt();

    void go_to(const Vec3d& goal, float near, float speed);
    void stay();
    void walk_on(float seconds);

    Route route;

private:
    cn_body body(const cp_world* physics) const;
    void apply(const cn_apply& what);
    void frame(const cp_world* physics);
    void seen();
    void forget();
    cn_ground_agent& agent() const;

    struct Free {
        void operator()(cn_steering* s) const { cn_steering_destroy(s); }
        void operator()(cn_ground_agent* a) const { cn_ground_agent_destroy(a); }
    };
    living::Entity& self_;
    sbg_mind_state& s_;
    std::unique_ptr<cn_steering, Free> steering_;
    std::unique_ptr<cn_ground_agent, Free> agent_;
    std::optional<Frame> frame_;
    cn_agent_view view_{};
    int32_t route_version_ = 0;
    std::optional<int32_t> judged_version_;
    std::optional<Vec3d> judged_goal_;  // what the last route was planned for
};

// In the air: the way round a mountain is the route's, what to do about a tree is decided by a look ahead.
class Wings {
public:
    Wings(living::Entity& self, sbg_mind_state& state, const sbg_wings& wings);

    void cruise(double height);
    void load(float hangs) { load_ = hangs; }
    void begin();
    void end();

    void face(const Vec3f& way, float seconds);
    void bank(Vec3f& way, float turn, float seconds);
    void to(const Vec3d& point, float speed, float seconds);
    Vec3d way(const Vec3d& goal, float seconds);
    void along(const Vec3d& goal, float speed, float seconds);
    void straight(const Vec3d& point, float speed, float seconds);
    void free(float seconds);

    Route route;

private:
    void plan_at(double height);
    void over_land(Vec3d point, bool routed, float speed, float seconds);
    void look_ahead(const Vec3d& point, float speed, bool routed);
    void go_around(const Vec3d& from, const Vec3f& way);
    double peak_at(const Vec3d& from, const Vec3f& way, float distance) const;
    double clear_height() const;
    void frame();
    void seen();

    struct Free {
        void operator()(cn_air_agent* a) const { cn_air_agent_destroy(a); }
    };
    living::Entity& self_;
    sbg_mind_state& s_;
    const sbg_wings w_;
    Frame frame_;
    std::unique_ptr<cn_air_agent, Free> agent_;
    cn_agent_view view_{};
    int32_t route_version_ = 0;

    double land_;            // the height the land ahead wants
    float load_ = 0;
    float look_in_ = 0;
    float around_for_ = 0;
    int32_t around_side_ = 0;
    float stuck_for_ = 0;
};

class Mind {
public:
    Mind(living::Entity* self, std::shared_ptr<Roster> roster);
    Mind(const Mind&) = delete;
    Mind& operator=(const Mind&) = delete;

    sbg_mind_state s{};

    living::Entity& self() const;
    Roster* roster() const;
    void watch(std::shared_ptr<Roster> roster) { roster_ = std::move(roster); }

    void steer(float turn, float hop_speed, float hop_seconds);
    void walk(const sbg_walk* walk);
    void fly(const sbg_wings& wings);
    void behave(const sbg_mind_host& host, const sbg_behaviour* all, int32_t count);

    Legs& legs() const;
    Wings& wings() const;
    const Route* route(bool air) const;

    void tick(float seconds);
    void choose(float seconds);
    void hurt(float damage);
    void stop();
    int32_t leader() const;
    bool does(int32_t which) const;
    int32_t doing(int32_t* out, int32_t cap) const;

    std::optional<sbg_seen> target() const;
    bool alerted() const;
    bool sees_target(const Vec3d& eye, bool through_leaves) const;
    bool hurt_target(float amount, float knockback) const;
    void blame(const std::optional<Vec3d>& at);
    std::optional<Vec3d> threat(uint32_t types, float scan, float range);
    float face(const Vec3d* point, float turn);
    void turn(float x, float z, float turn, float seconds) const;
    float turn_left(float x, float z) const;
    bool close_in(const Vec3d* point, float distance, float speed, bool holding);

private:
    static int32_t ask(void* mind, int32_t what, int32_t which, float seconds, float* out);
    int32_t target_id() const;
    float chance() const;
    float far_from(const Vec3d* point) const;

    struct Free {
        void operator()(cb_scheduler* scheduler) const { cb_scheduler_destroy(scheduler); }
    };
    living::Entity* const self_;
    std::shared_ptr<Roster> roster_;
    std::unique_ptr<Legs> legs_;
    std::unique_ptr<Wings> wings_;
    sbg_mind_host host_{};
    std::unique_ptr<cb_scheduler, Free> choice_;
    std::vector<int32_t> by_urgency_;

    living::Ref feared_;  // it may have left the world since it was seen
    std::optional<float> fear_again_;
};

}  // namespace stonebreak::minds

struct sbg_mind {
    std::shared_ptr<stonebreak::minds::Mind> mind;
};
