// How a creature flies. Two things keep it out of the land: the route, planned over coarse cells of air, leads round what would take ten seconds to fly
// past; and a look at a few columns ahead lifts it over what those cells are too coarse for. Without a route the look ahead does all of it.
#include "game/java_math.hpp"
#include "game/minds/around.hpp"
#include "game/minds/mind.hpp"

#include <cmath>
#include <limits>
#include <string>

namespace stonebreak::minds {

using living::Entity;

namespace {

constexpr float kNoHeading = 0.01f;     // squared: nearer than that a point gives no direction
constexpr float kLookEvery = 0.5f;
constexpr int32_t kSamples = 3;
constexpr float kAroundDegrees = 25.0f, kAroundSeconds = 1.5f;
constexpr float kLeastPace = 0.35f;     // what one that banks keeps of its speed, however far it still has to turn
constexpr float kPopAfter = 0.8f;       // pressed against something for so long it goes straight up, so much faster than it climbs
constexpr float kPopFactor = 1.6f;

constexpr int32_t kCell = 4;            // of the air it routes through, so its route is that far from everything
constexpr float kPlanRange = 112.0f;    // within the loaded world, and far enough to see a mountain as one
constexpr float kPlanAgainAfter = 32.0f;
constexpr float kAskAgain = 1.5f, kNoWayRest = 3.0f, kRefusedRest = 0.5f;
constexpr int32_t kGoalSnap = 2;
constexpr cn_limits kSearch = {3000, std::numeric_limits<float>::max(), 1.25f, 0};
constexpr int64_t kFloor = -384 + 1, kCeiling = 640 - 2;

[[noreturn]] void failed(const char* what) { throw Error(std::string(what) + ": " + cn_last_error()); }

double larger(double a, double b) { return a >= b ? a : b; }

void turn_about(Vec3f& way, float degrees) {
    const double radians = java::to_radians(static_cast<double>(degrees));
    const auto cos = static_cast<float>(java::cos(radians)), sin = static_cast<float>(java::sin(radians));
    way = {way.x * cos - way.z * sin, 0, way.x * sin + way.z * cos};
}

// Along the ground.
Vec3f heading(const Vec3d& from, const Vec3d& to) { return {static_cast<float>(to.x - from.x), 0, static_cast<float>(to.z - from.z)}; }

}  // namespace

Wings::Wings(Entity& self, sbg_mind_state& state, const sbg_wings& wings)
    : self_(self), s_(state), w_(wings), frame_(self.place().ground()), land_(kNoHeight) {
    cn_air_agent_desc d{};
    // It likes to stay as high as it cruises, rather sinks than climbs, and would sooner not go where nothing is loaded.
    d.profile = {kCell, 0.35f, 0.5f, 0.15f, 1, 0.75f, 0, kFloor, kCeiling};
    d.limits = kSearch;
    d.plan_range = kPlanRange;
    d.replan_travel = kPlanAgainAfter;
    d.replan_interval = kAskAgain;
    d.no_path_retry = kNoWayRest;
    d.saturated_retry = kRefusedRest;
    d.waypoint_radius = kCell;
    d.goal_radius = kCell * 1.5f;
    d.goal_snap_cells = kGoalSnap;
    const Vec3d p = frame_.in(self_.at());
    agent_.reset(cn_air_agent_create(&d, frame_.at, p.x, p.y, p.z));
    if (agent_ == nullptr) failed("cn_air_agent_create");
    view_.route_status = CN_ROUTE_NONE;
}

void Wings::frame() {
    if (!frame_.follow(self_.place().ground())) return;
    if (cn_air_agent_set_origin(agent_.get(), frame_.at[0], frame_.at[1], frame_.at[2]) != CN_OK) failed("cn_air_agent_set_origin");
    route.changed([&](double* xyz, int32_t cap, int32_t* complete) { return cn_air_agent_path(agent_.get(), xyz, cap, complete); }, frame_.at);
}

void Wings::seen() {
    if (view_.path_version != route_version_) {
        route_version_ = view_.path_version;
        route.changed([&](double* xyz, int32_t cap, int32_t* complete) { return cn_air_agent_path(agent_.get(), xyz, cap, complete); }, frame_.at);
    }
    s_.air_follows = view_.status == CN_AGENT_FOLLOWING && view_.cursor < view_.path_points ? 1 : 0;
    s_.air_point = view_.cursor;
    s_.air_goal_set = view_.has_goal;
    if (view_.has_goal != 0) {
        const Vec3d g = frame_.out(view_.goal_x, view_.goal_y, view_.goal_z);
        s_.air_goal[0] = g.x;
        s_.air_goal[1] = g.y;
        s_.air_goal[2] = g.z;
    }
}

void Wings::plan_at(double height) {
    frame();
    cn_air_agent_set_cruise(agent_.get(), height - static_cast<double>(frame_.at[1]));
}

void Wings::cruise(double height) {
    s_.cruise = height;
    plan_at(height);
}

void Wings::begin() {
    look_in_ = around_for_ = stuck_for_ = 0;
    around_side_ = 0;
    land_ = kNoHeight;
    end();
}

void Wings::end() {
    const std::shared_ptr<Paths> paths = self_.place().paths(true);
    if (cn_air_agent_stop(agent_.get(), paths != nullptr ? paths->world() : nullptr, &view_) != CN_OK) failed("cn_air_agent_stop");
    seen();
}

// ---- One tick of it -------------------------------------------------------------------------------------------------------------------------

void Wings::face(const Vec3f& way, float seconds) {
    sbg_entity_state& s = self_.s;
    s.yaw = cn_steer_turn(s.yaw, cn_steer_yaw_for(way.x, way.z), w_.turn * seconds);
}

void Wings::bank(Vec3f& way, float turn, float seconds) {
    sbg_entity_state& s = self_.s;
    const float yaw = cn_steer_yaw_for(way.x, way.z);
    s.yaw = cn_steer_turn(s.yaw, yaw, turn * seconds);
    const auto pace = static_cast<float>(java::cos(java::to_radians(static_cast<double>(cn_steer_yaw_error(s.yaw, yaw)))));
    way = self_.front() * java::max(kLeastPace, pace);
}

void Wings::to(const Vec3d& point, float speed, float seconds) {
    const Vec3d me = self_.at();
    sbg_entity_state& s = self_.s;
    Vec3f way = heading(me, point);
    if (way.length_squared() > kNoHeading) {
        way = way.normalized();
        if (w_.banks != 0) {
            bank(way, w_.turn, seconds);
        } else {
            face(way, seconds);
        }
        s.vx = way.x * speed;
        s.vz = way.z * speed;
    } else {
        s.vx = s.vz = 0;
    }
    const auto dy = static_cast<float>(point.y - me.y);
    s.vy = java::max(-w_.sink, java::min(w_.climb, dy * 2.0f));
}

// The height it cruises at, or what the land ahead wants.
double Wings::clear_height() const { return larger(s_.cruise, land_); }

Vec3d Wings::way(const Vec3d& goal, float seconds) {
    // Planned at the height it needs: the one it set out with may be in a hill by now, and the search would be busy with getting the goal out of there.
    plan_at(clear_height());
    const Vec3d g = frame_.in(goal);
    if (cn_air_agent_move_to(agent_.get(), g.x, g.y, g.z, &view_) != CN_OK) failed("cn_air_agent_move_to");
    seen();
    const Vec3d me = frame_.in(self_.at());
    const std::shared_ptr<Paths> paths = self_.place().paths(true);
    if (cn_air_agent_tick(agent_.get(), paths != nullptr ? paths->world() : nullptr, me.x, me.y, me.z, seconds, &view_) != CN_OK) failed("cn_air_agent_tick");
    seen();
    double out[3] = {0, 0, 0};
    if (cn_air_agent_steer_target(agent_.get(), me.x, me.y, me.z, out) != CN_OK) failed("cn_air_agent_steer_target");
    return frame_.out(out[0], out[1], out[2]);
}

void Wings::along(const Vec3d& goal, float speed, float seconds) {
    const Vec3d next = way(goal, seconds);
    over_land(next, s_.air_follows != 0, speed, seconds);
}

void Wings::straight(const Vec3d& point, float speed, float seconds) { over_land(point, false, speed, seconds); }

void Wings::over_land(Vec3d point, bool routed, float speed, float seconds) {
    look_in_ -= seconds;
    around_for_ -= seconds;
    if (look_in_ <= 0) {
        look_in_ = kLookEvery;
        look_ahead(point, speed, routed);  // where it goes now, which on a detour is not where it wants to
    }
    if (routed) {
        point.y = larger(point.y + load_, land_);  // never lower than the route
    } else {
        point.y = clear_height();
        const Vec3d me = self_.at();
        Vec3f way = heading(me, point);
        if (around_for_ > 0 && way.length_squared() > kNoHeading) {
            way = way.normalized();
            turn_about(way, kAroundDegrees * static_cast<float>(around_side_));
            point.x = me.x + way.x * w_.ahead;
            point.z = me.z + way.z * w_.ahead;
        }
    }
    to(point, speed, seconds);
}

void Wings::look_ahead(const Vec3d& point, float speed, bool routed) {
    const Vec3d me = self_.at();
    Vec3f way = heading(me, point);
    if (way.length_squared() < kNoHeading) {
        land_ = kNoHeight;
        return;
    }
    way = way.normalized();
    const float clearance = w_.clearance + load_;
    double land = kNoHeight, first = kNoHeight;
    float first_at = 0;
    for (int32_t i = 1; i <= kSamples; ++i) {
        const float far = w_.ahead * static_cast<float>(i) / static_cast<float>(kSamples);
        const double top = peak_at(me, way, far);
        if (top == kNoHeight) continue;
        land = larger(land, top + clearance);
        if (first == kNoHeight) {
            first = top;
            first_at = far;
        }
    }
    land_ = land;
    // A route knows the way round already, and two that swerve would fight each other.
    if (routed || first == kNoHeight) return;
    const double wants = (first + clearance) - me.y;
    const float can = first_at * (w_.climb / java::max(0.1f, speed));
    if (wants > can) go_around(me, way);
}

// To the side where the land is lower.
void Wings::go_around(const Vec3d& from, const Vec3f& way) {
    Vec3f left = way, right = way;
    turn_about(left, kAroundDegrees);
    turn_about(right, -kAroundDegrees);
    const double on_left = peak_at(from, left, w_.ahead), on_right = peak_at(from, right, w_.ahead);
    around_side_ = on_left <= on_right ? 1 : -1;
    around_for_ = kAroundSeconds;
}

double Wings::peak_at(const Vec3d& from, const Vec3f& way, float distance) const {
    const living::Place& place = self_.place();
    const double x = from.x + way.x * distance, z = from.z + way.z * distance;
    double top = peak(place, x, z, from.y);
    const float side = w_.half_span;
    if (side > 0) top = larger(top, larger(peak(place, x - way.z * side, z + way.x * side, from.y), peak(place, x + way.z * side, z - way.x * side, from.y)));
    return top;
}

// It slides along walls, so it can end up pressed against one: it climbs, turns to the better side, and after a while goes straight up, or back when
// there is something over it. And its route was wrong about this bit of sky.
void Wings::free(float seconds) {
    if (self_.s.blocked_across == 0) {
        stuck_for_ = java::max(0, stuck_for_ - seconds * 2.0f);
        return;
    }
    if (stuck_for_ == 0) {
        const std::shared_ptr<Paths> paths = self_.place().paths(true);
        if (cn_air_agent_replan(agent_.get(), paths != nullptr ? paths->world() : nullptr, &view_) != CN_OK) failed("cn_air_agent_replan");
        seen();
    }
    stuck_for_ += seconds;
    const Vec3d me = self_.at();
    sbg_entity_state& s = self_.s;
    s.vy = java::max(s.vy, w_.climb);
    land_ = larger(land_, me.y + w_.clearance);  // or it would stop climbing before it looks ahead again
    if (around_for_ <= 0) {
        const Vec3f way = {s.vx, 0, s.vz};
        if (way.length_squared() > kNoHeading) go_around(me, way.normalized());
    }
    if (stuck_for_ > kPopAfter) {
        if (s.blocked_up != 0) {
            s.vx = -s.vx;
            s.vz = -s.vz;
        } else {
            s.vy = w_.climb * kPopFactor;
        }
    }
}

}  // namespace stonebreak::minds
