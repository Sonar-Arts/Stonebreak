// How a creature gets about on the ground. The rules of turning, hopping and following a route are the engine's (cenda/nav.h); here are the numbers
// of this game, the body as the engine sees it, and what the engine decided is done to it.
#include "game/java_math.hpp"
#include "game/living/types.hpp"
#include "game/minds/around.hpp"
#include "game/minds/mind.hpp"

#include <algorithm>
#include <cmath>
#include <limits>
#include <string>

namespace stonebreak::minds {

using living::Entity;

namespace {

constexpr float kFar = std::numeric_limits<float>::max();

constexpr float kJumpRest = 1.0f;
constexpr float kStrokeRest = 0.35f;     // getting out over a bank takes several
constexpr float kLookAhead = 0.15f;      // past its front
constexpr float kFootLift = 0.1f;        // one that stands exactly on a border is in the upper cell
constexpr int32_t kShoreCells = 3;

constexpr float kAskAgain = 1.0f;
constexpr float kNoWayRest = 3.0f;       // asking again rarely helps
constexpr float kRefusedRest = 0.5f;     // who made it busy is soon gone
constexpr float kGoalDrift = 2.0f;
constexpr float kPointRadius = 0.7f;
constexpr float kPointSlack = 1.6f;      // in a hop it is over its route for a moment
constexpr float kStuckSpeed = 0.15f, kStuckSeconds = 1.5f;
constexpr float kRiseMargin = 0.05f, kJumpFrom = 1.5f;
// About 30 blocks over rough land. After that a part of the way is a better answer than a longer search. Height counts as well as distance, so that a
// cave under its feet does not make it look at all the land over it.
constexpr cn_limits kSearch = {600, kFar, 1.1f, CN_LIMITS_VERTICAL_BOUND};
constexpr int32_t kDown = 4, kUp = 2;

[[noreturn]] void failed(const char* what) { throw Error(std::string(what) + ": " + cn_last_error()); }

}  // namespace

// ---- What it can walk -----------------------------------------------------------------------------------------------------------------------

sbg_walk walk_of(const Entity& e, bool at_home) {
    // It leaves the ground going forward and has to get all of its feet onto the ledge: not everything a jump reaches can be planned with.
    constexpr float kOfJump = 0.8f, kMostClimb = 1.5f;
    constexpr float kFall = 3.0f, kSwimmerFall = 5.0f;  // less than hurts a player
    // So wide that it needs room at its sides. The cow, 1.3 wide, goes where players expect it to fit.
    constexpr float kWide = 2.0f;
    const sbg_entity_state& s = e.s;
    sbg_walk w{};
    w.height = s.leg_height + s.height;
    w.around = java::max(s.width, s.length) > kWide ? 1 : 0;
    w.step = s.max_step_up;
    w.climb = java::max(w.step, java::min(kMostClimb, e.jump_height() * kOfJump));
    w.climb_out = java::max(w.climb, e.stroke_height() * kOfJump);
    // What glides takes any drop it can float down.
    const float glides = s.glide_sink > 0 ? s.max_glide_drop : 0;
    w.fall = java::max(at_home ? kSwimmerFall : kFall, glides);
    // Everybody can swim: one that fell into a lake has to find a way out. The others go round it as long as they can.
    w.swims = 1;
    w.wade_cost = at_home ? 1.0f : 3.0f;
    w.swim_cost = at_home ? 1.2f : 8.0f;
    w.step_cost = 0.5f;
    w.jump_cost = 2.0f;
    w.fall_cost = glides > 0 ? 0.1f : at_home ? 0.2f : 0.5f;
    return w;
}

// ---- Routes as others see them --------------------------------------------------------------------------------------------------------------

int32_t Route::give(double* xyz, int32_t cap, int32_t* complete) const {
    const std::lock_guard lock(mutex_);
    const auto n = static_cast<int32_t>(points_.size() / 3);
    if (xyz != nullptr && cap > 0) std::copy_n(points_.data(), static_cast<size_t>(std::min(n, cap)) * 3, xyz);
    if (complete != nullptr) *complete = complete_;
    return n;
}

bool Frame::follow(const cp_world* physics) {
    int64_t now[3] = {0, 0, 0};
    if (physics != nullptr && cp_get_origin(physics, now) != CP_OK) return false;
    if (std::equal(now, now + 3, at)) return false;
    std::copy(now, now + 3, at);
    return true;
}

// ---- Steering -------------------------------------------------------------------------------------------------------------------------------

Legs::Legs(Entity& self, sbg_mind_state& state, float turn, float hop_speed, float hop_seconds) : self_(self), s_(state) {
    const cn_steering_desc d = {turn,       hop_speed,  hop_seconds, kJumpRest, kStrokeRest, kLookAhead, kFootLift, kShoreCells, SBG_STOPS_MOB,
                                // What steps up a whole block never hops one.
                                self.s.max_step_up};
    steering_.reset(cn_steering_create(&d));
    if (steering_ == nullptr) failed("cn_steering_create");
}

cn_body Legs::body(const cp_world* physics) const {
    const sbg_entity_state& s = self_.s;
    const living::Origin o = physics == nullptr ? living::Origin() : living::Origin(physics);
    cn_body b{};
    b.x = s.x - o.x;
    b.y = s.y - o.y;
    b.z = s.z - o.z;
    b.yaw = s.yaw;
    b.leg_height = s.leg_height;
    b.half_width = s.width * 0.5f;
    b.half_length = s.length * 0.5f;
    b.move_speed = s.move_speed;
    b.speed_multiplier = self_.speed_factor();
    // Its speed along the ground is set anew each tick, so this is where water slows it.
    b.water_speed_factor = s.in_water != 0 ? living::water_slows(s.submersion) : 1.0f;
    b.swim_stroke_reach = self_.stroke_height();
    b.flags = (s.on_ground != 0 ? CN_BODY_ON_GROUND : 0U) | (s.in_water != 0 ? CN_BODY_IN_WATER : 0U) | (s.glide_sink > 0 ? CN_BODY_GLIDING : 0U);
    return b;
}

void Legs::apply(const cn_apply& what) {
    if ((what.apply & CN_APPLY_YAW) != 0) self_.s.yaw = what.yaw;
    if ((what.apply & CN_APPLY_SWIM_UP) != 0) self_.swim_up();
    if ((what.apply & CN_APPLY_JUMP) != 0) self_.jump();
    if ((what.apply & CN_APPLY_VELOCITY) != 0) {
        self_.s.vx = what.vx;
        self_.s.vz = what.vz;
    }
}

void Legs::rest(float seconds) {
    if (cn_steering_tick(steering_.get(), self_.s.on_ground != 0 ? 1 : 0, seconds) != CN_OK) failed("cn_steering_tick");
}

void Legs::go(float x, float z, float speed, float seconds, bool hops) {
    cp_world* const physics = self_.place().ground();
    const cn_body b = body(physics);
    cn_apply what{};
    if (cn_steering_steer(steering_.get(), physics, &b, x, z, speed, seconds, hops ? 1 : 0, &what) != CN_OK) failed("cn_steering_steer");
    apply(what);
}

bool Legs::rise() {
    const cn_body b = body(self_.place().ground());
    cn_apply what{};
    const bool rose = cn_steering_request_jump(steering_.get(), &b, &what) == 1;
    apply(what);
    return rose;
}

void Legs::halt() { self_.s.vx = self_.s.vz = 0; }

// ---- Walking --------------------------------------------------------------------------------------------------------------------------------

void Legs::walk(const sbg_walk& walk) {
    cn_ground_agent_desc d{};
    d.profile = profile(walk);
    d.limits = kSearch;
    d.snap_down = kDown;
    d.snap_up = kUp;
    d.repath_interval = kAskAgain;
    d.no_path_retry = kNoWayRest;
    d.saturated_retry = kRefusedRest;
    d.goal_drift = kGoalDrift;
    d.waypoint_radius = kPointRadius;
    d.waypoint_vertical_slack = kPointSlack;
    d.stuck_speed = kStuckSpeed;
    d.stuck_seconds = kStuckSeconds;
    d.jump_rise_margin = kRiseMargin;
    d.jump_approach = kJumpFrom;
    frame_.emplace(self_.place().ground());
    const Vec3d p = frame_->in(self_.at());
    agent_.reset(cn_ground_agent_create(&d, frame_->at, p.x, p.y, p.z));
    if (agent_ == nullptr) failed("cn_ground_agent_create");
    view_ = {};
    view_.route_status = CN_ROUTE_NONE;
    route_version_ = 0;
    judged_version_.reset();
    forget();
}

cn_ground_agent& Legs::agent() const {
    if (agent_ == nullptr) throw Error("this mind cannot walk");
    return *agent_;
}

void Legs::frame(const cp_world* physics) {
    if (!frame_->follow(physics)) return;
    if (cn_ground_agent_set_origin(agent_.get(), frame_->at[0], frame_->at[1], frame_->at[2]) != CN_OK) failed("cn_ground_agent_set_origin");
    route.changed([&](double* xyz, int32_t cap, int32_t* complete) { return cn_ground_agent_path(agent_.get(), xyz, cap, complete); }, frame_->at);
}

void Legs::seen() {
    if (view_.path_version != route_version_) {
        route_version_ = view_.path_version;
        route.changed([&](double* xyz, int32_t cap, int32_t* complete) { return cn_ground_agent_path(agent_.get(), xyz, cap, complete); }, frame_->at);
    }
    s_.walk = view_.status;
    s_.walk_point = view_.cursor;
    s_.walk_goal_set = view_.has_goal;
    if (view_.has_goal != 0) {
        const Vec3d g = frame_->out(view_.goal_x, view_.goal_y, view_.goal_z);
        s_.walk_goal[0] = g.x;
        s_.walk_goal[1] = g.y;
        s_.walk_goal[2] = g.z;
    }
}

void Legs::forget() {
    s_.way = SBG_WAY_NONE;
    judged_goal_.reset();
}

void Legs::go_to(const Vec3d& goal, float near, float speed) {
    cn_ground_agent& a = agent();
    // What the last route came to says nothing about another place.
    if (judged_goal_ && distance(*judged_goal_, goal) > static_cast<double>(kGoalDrift)) forget();
    frame(self_.place().ground());
    const Vec3d g = frame_->in(goal);
    if (cn_ground_agent_move_to(&a, g.x, g.y, g.z, near, speed, &view_) != CN_OK) failed("cn_ground_agent_move_to");
    seen();
}

void Legs::stay() {
    cn_ground_agent& a = agent();
    const std::shared_ptr<Paths> paths = self_.place().paths(true);
    cn_apply what{};
    if (cn_ground_agent_stop(&a, paths != nullptr ? paths->world() : nullptr, &what, &view_) != CN_OK) failed("cn_ground_agent_stop");
    seen();
    apply(what);
    forget();
    judged_version_ = view_.path_version;
}

void Legs::walk_on(float seconds) {
    cn_ground_agent& a = agent();
    cp_world* const physics = self_.place().ground();
    frame(physics);
    const std::shared_ptr<Paths> paths = self_.place().paths(true);
    const cn_body b = body(physics);
    cn_apply what{};
    if (cn_ground_agent_tick(&a, steering_.get(), paths != nullptr ? paths->world() : nullptr, physics, &b, seconds, &what, &view_) != CN_OK) {
        failed("cn_ground_agent_tick");
    }
    seen();
    apply(what);
    // Once for each route, when it comes: it is gone as soon as it has been walked.
    if (judged_version_ == view_.path_version) return;
    judged_version_ = view_.path_version;
    if (view_.route_status == CN_ROUTE_NONE) return;
    s_.way = view_.route_status;
    if (view_.has_goal != 0) judged_goal_ = frame_->out(view_.goal_x, view_.goal_y, view_.goal_z);
}

}  // namespace stonebreak::minds
