// stonebreak/minds.h
#include "game/abi.hpp"
#include "game/minds/around.hpp"
#include "game/minds/mind.hpp"
#include "game/minds/senses.hpp"

#include <algorithm>
#include <string>

using namespace stonebreak;
using namespace stonebreak::minds;
using abi::guard;
using abi::need;

namespace {

template <class Body>
int32_t done(const Body& body) {
    return guard(SBG_ERROR, [&] {
        body();
        return SBG_OK;
    });
}
template <class Body>
int32_t whether(const Body& body) {
    return guard(SBG_ERROR, [&] { return body() ? 1 : 0; });
}

Vec3d vec(const double* v, const char* what) {
    need(v, what);
    return {v[0], v[1], v[2]};
}
void put(const Vec3d& v, double* out) {
    need(out, "room for the answer");
    out[0] = v.x;
    out[1] = v.y;
    out[2] = v.z;
}
template <class T>
bool put(const std::optional<T>& v, T* out) {
    if (v) need(out, "room for the answer") = *v;
    return v.has_value();
}

Roster& of(sbg_roster* r) { return *need(r, "roster").roster; }
Paths& of(sbg_paths* p) { return *need(p, "paths").paths; }
const living::Place& of(const sbg_place* p) { return need(p, "place"); }
Mind& of(sbg_mind* m) { return *need(m, "mind").mind; }
const Mind& of(const sbg_mind* m) { return *need(m, "mind").mind; }
Senses& of(sbg_senses* s) { return *need(s, "senses").senses; }
living::Entity& of(sbg_entity* e) { return need(e, "entity"); }

std::shared_ptr<Roster> kept(const sbg_roster* r) { return r == nullptr ? nullptr : r->roster; }

// One of the host's functions about a player, 0 without it.
template <class Function, class... Arguments>
int32_t host(sbg_roster* r, Function sbg_roster_host::*which, Arguments... arguments) {
    return guard(SBG_ERROR, [&] {
        const sbg_roster_host& h = of(r).host();
        return h.*which == nullptr ? 0 : living::asked((h.*which)(h.user, arguments...));
    });
}

}  // namespace

// ---- Noises ---------------------------------------------------------------------------------------------------------------------------------

float sbg_loud_reach(float loudness, float ears) { return loud_reach(loudness, ears); }
float sbg_loud_strength(float loudness, float distance, float ears) { return loud_strength(loudness, distance, ears); }
float sbg_loud_movement(int32_t stealthed, float stealth_loudness, int32_t sprinting, float speed, int32_t dodging) {
    const float moves = speed <= SBG_LOUD_STILL ? 0 : stealthed != 0 ? stealth_loudness : sprinting != 0 ? SBG_LOUD_SPRINT : SBG_LOUD_WALK;
    return dodging != 0 ? java::max(moves, SBG_LOUD_DODGE) : moves;
}
float sbg_loud_death(int32_t unaware) { return loud_death(unaware != 0); }
float sbg_stealth_factor(float points) { return stealth_factor(points); }

sbg_noises* sbg_place_noises(sbg_place* place) { return place == nullptr ? nullptr : static_cast<sbg_noises*>(place->noises()); }
sbg_noises* sbg_noises_create(const sbg_place_host* clock) {
    return guard(nullptr, [&] {
        if (need(clock, "clock").nanos == nullptr) throw Error("no clock");
        return new sbg_noises(*clock);
    });
}
void sbg_noises_destroy(sbg_noises* noises) { delete noises; }
int32_t sbg_noise_make(sbg_noises* noises, double x, double y, double z, float loudness, int64_t source) {
    return done([&] { need(noises, "noises").make({x, y, z}, loudness, source); });
}
int64_t sbg_noises_latest(const sbg_noises* noises) { return noises == nullptr ? 0 : noises->latest(); }
int32_t sbg_noises_since(sbg_noises* noises, int64_t number, sbg_noise* out, int32_t cap) {
    return guard(SBG_ERROR, [&] {
        int32_t n = 0;
        need(noises, "noises").since(number, [&](const sbg_noise& noise) {
            if (out != nullptr && n < cap) out[n] = noise;
            ++n;
        });
        return n;
    });
}

// ---- Players --------------------------------------------------------------------------------------------------------------------------------

sbg_roster* sbg_roster_create(const sbg_roster_host* host) {
    return guard(nullptr, [&] { return new sbg_roster{std::make_shared<Roster>(need(host, "host of the roster"))}; });
}
void sbg_roster_destroy(sbg_roster* roster) { delete roster; }
int32_t sbg_roster_set(sbg_roster* roster, const sbg_seen* all, int32_t count) {
    return done([&] {
        if (count < 0 || (count > 0 && all == nullptr)) throw Error("no players");
        of(roster).set(all, count);
    });
}
int32_t sbg_place_roster(sbg_place* place, sbg_roster* roster) {
    return done([&] { of(place).watch(kept(roster)); });
}
sbg_roster* sbg_roster_of(sbg_place* place) {
    return guard(nullptr, [&]() -> sbg_roster* {
        auto roster = of(place).roster_kept();
        return roster == nullptr ? nullptr : new sbg_roster{std::move(roster)};
    });
}
int32_t sbg_roster_nearest(sbg_roster* roster, const double from[3], sbg_seen* out) {
    return whether([&] { return put(of(roster).nearest(vec(from, "place")), out); });
}
int32_t sbg_roster_within(sbg_roster* roster, const double from[3], float radius, sbg_seen* out, int32_t cap) {
    return guard(SBG_ERROR, [&] {
        int32_t n = 0;
        of(roster).within(vec(from, "place"), radius, [&](const sbg_seen& s) {
            if (out != nullptr && n < cap) out[n] = s;
            ++n;
        });
        return n;
    });
}
int32_t sbg_roster_find(sbg_roster* roster, int32_t id, const double from[3], sbg_seen* out) {
    return whether([&] { return put(of(roster).find(id, vec(from, "place")), out); });
}
int32_t sbg_roster_sees(sbg_roster* roster, sbg_place* place, int32_t id, const double from[3], const double eye[3], int32_t through_leaves) {
    return whether([&] { return of(roster).sees(place, id, vec(from, "place"), vec(eye, "eye"), through_leaves != 0); });
}
void sbg_seen_look(const sbg_seen* seen, float out[3]) {
    if (seen == nullptr || out == nullptr) return;
    const double yaw = java::to_radians(static_cast<double>(seen->yaw)), pitch = java::to_radians(static_cast<double>(seen->pitch));
    const Vec3f look = Vec3f{static_cast<float>(java::cos(yaw) * java::cos(pitch)), static_cast<float>(java::sin(pitch)), static_cast<float>(java::sin(yaw) * java::cos(pitch))}.normalized();
    out[0] = look.x;
    out[1] = look.y;
    out[2] = look.z;
}
int32_t sbg_roster_hurt(sbg_roster* roster, int32_t id, const double from[3], float amount, float knockback) {
    return whether([&] { return of(roster).hurt(id, vec(from, "place"), amount, knockback); });
}
int32_t sbg_roster_hit_at(sbg_roster* roster, const double at[3], float margin, const sbg_blow* blow, int32_t owner) {
    return whether([&] { return of(roster).hit_at(vec(at, "place"), margin, need(blow, "blow"), owner); });
}
int32_t sbg_roster_ignite_at(sbg_roster* roster, const double at[3], float margin, float seconds, float per_second) {
    return whether([&] { return of(roster).ignite_at(vec(at, "place"), margin, seconds, per_second); });
}
int32_t sbg_roster_in_water(sbg_roster* roster, int32_t id) { return host(roster, &sbg_roster_host::in_water, id); }
int32_t sbg_roster_can_seize(sbg_roster* roster, int32_t id) { return host(roster, &sbg_roster_host::can_seize, id); }
int32_t sbg_roster_seize(sbg_roster* roster, int32_t id, int64_t captor) { return host(roster, &sbg_roster_host::seize, id, captor); }
int32_t sbg_roster_holds(sbg_roster* roster, int32_t id, int64_t captor) { return host(roster, &sbg_roster_host::holds, id, captor); }
int32_t sbg_roster_release(sbg_roster* roster, int32_t id, int64_t captor) { return host(roster, &sbg_roster_host::release, id, captor); }
int32_t sbg_roster_saves(sbg_roster* roster, int32_t id, int32_t dc) { return host(roster, &sbg_roster_host::saves, id, dc); }

// ---- What is around -------------------------------------------------------------------------------------------------------------------------

int32_t sbg_around_clear(sbg_place* place, const double eye[3], const double point[3], int32_t through_leaves) {
    return whether([&] { return clear(place, vec(eye, "eye"), vec(point, "point"), through_leaves != 0); });
}
float sbg_around_light(sbg_place* place, double x, double y, double z) {
    return guard(0.0f, [&] { return light(of(place), {x, y, z}); });
}
double sbg_around_ground(sbg_place* place, double x, double z, double y) {
    return guard(kNoHeight, [&] { return ground(of(place), x, z, y); });
}
double sbg_around_water(sbg_place* place, double x, double y, double z) {
    return guard(kNoHeight, [&] { return water(of(place), {x, y, z}); });
}
double sbg_around_peak(sbg_place* place, double x, double z, double y) {
    return guard(kNoHeight, [&] { return peak(of(place), x, z, y); });
}
double sbg_around_cover(sbg_place* place, double x, double y, double z, int32_t around) {
    return guard(y, [&] { return cover(of(place), {x, y, z}, around); });
}
int32_t sbg_around_free(sbg_place* place, double x, double y, double z, float around) {
    return whether([&] { return is_free(of(place), {x, y, z}, around); });
}

// ---- Routes ---------------------------------------------------------------------------------------------------------------------------------

int32_t sbg_entity_walk(const sbg_entity* entity, int32_t at_home, sbg_walk* out) {
    return done([&] { need(out, "room for the answer") = walk_of(need(entity, "entity"), at_home != 0); });
}
sbg_paths* sbg_place_paths(sbg_place* place, int32_t start) {
    return guard(nullptr, [&]() -> sbg_paths* {
        auto paths = of(place).paths(start != 0);
        return paths == nullptr ? nullptr : new sbg_paths{std::move(paths)};
    });
}
void sbg_place_paths_end(sbg_place* place) {
    if (place != nullptr) place->end_paths();
}
sbg_paths* sbg_paths_create(void* physics, int64_t min_y, int64_t max_y) {
    return guard(nullptr, [&] { return new sbg_paths{std::make_shared<Paths>(&need(static_cast<cp_world*>(physics), "physics"), min_y, max_y)}; });
}
void sbg_paths_destroy(sbg_paths* paths) { delete paths; }
void sbg_paths_end(sbg_paths* paths) {
    if (paths != nullptr) paths->paths->end();
}
int32_t sbg_paths_ended(const sbg_paths* paths) { return paths == nullptr || paths->paths->ended() ? 1 : 0; }
int32_t sbg_paths_step(sbg_paths* paths) {
    return done([&] { of(paths).step(); });
}
void sbg_paths_load_get(const sbg_paths* paths, sbg_paths_load* out) {
    if (paths != nullptr && out != nullptr) paths->paths->load(*out);
}
int32_t sbg_paths_cell(sbg_paths* paths, int64_t x, int64_t y, int64_t z, float* top) {
    return guard(SBG_ERROR, [&] { return static_cast<int32_t>(cn_cell(of(paths).world(), x, y, z, top)); });
}
int64_t sbg_way_ask(sbg_paths* paths, const sbg_way* way) {
    return guard(int64_t{SBG_ERROR}, [&] {
        const sbg_way& w = need(way, "way");
        cn_ground_query q{};
        std::copy(w.feet, w.feet + 3, q.feet);
        std::copy(w.goal, w.goal + 3, q.goal);
        q.goal_radius = w.within;
        q.snap_down = w.down;
        q.snap_up = w.up;
        q.profile = profile(w.walk);
        q.limits = {w.most, w.most_cost, w.haste, w.tall != 0 ? static_cast<int32_t>(CN_LIMITS_VERTICAL_BOUND) : 0};
        return cn_search_ground(of(paths).world(), &q);
    });
}
int32_t sbg_way_answer(sbg_paths* paths, int64_t question, sbg_way_found* out, double* xyz, int32_t cap) {
    return guard(SBG_ERROR, [&] {
        cn_world* const world = of(paths).world();
        cn_search_info info{};
        const int32_t answered = cn_search_poll(world, question, &info);
        if (answered < 0) throw Error("nobody asked for the way " + std::to_string(question));
        if (answered == 0) return 0;
        need(out, "room for the answer") = {info.status, info.points, info.expansions, info.cost};
        if (xyz != nullptr && cap > 0) cn_search_points(world, question, xyz, cap);
        return 1;
    });
}
int32_t sbg_way_forget(sbg_paths* paths, int64_t question) {
    return done([&] { cn_search_release(of(paths).world(), question); });
}
int32_t sbg_paths_reach(sbg_paths* paths, const double feet[3], int32_t down, int32_t up, int32_t radius, int32_t most, float most_cost, const sbg_walk* walk,
                        sbg_reached* out, int32_t cap) {
    return guard(SBG_ERROR, [&] {
        const Vec3d p = vec(feet, "feet");
        cn_reach_query q{};
        q.feet[0] = p.x;
        q.feet[1] = p.y;
        q.feet[2] = p.z;
        q.snap_down = down;
        q.snap_up = up;
        q.radius = radius;
        q.max_cells = most;
        q.max_cost = most_cost;
        q.profile = profile(need(walk, "walk"));
        static_assert(sizeof(sbg_reached) == sizeof(cn_reach_cell) && offsetof(sbg_reached, from) == offsetof(cn_reach_cell, parent) &&
                      offsetof(sbg_reached, cost) == offsetof(cn_reach_cell, cost) && offsetof(sbg_reached, y_feet) == offsetof(cn_reach_cell, surface));
        const int32_t n = cn_reach_ground(of(paths).world(), &q, reinterpret_cast<cn_reach_cell*>(out), cap);
        if (n < 0) throw Error(std::string("cn_reach_ground: ") + cn_last_error());
        return n;
    });
}

// ---- Senses ---------------------------------------------------------------------------------------------------------------------------------

void sbg_sharpness_plain(sbg_sharpness* out) {
    if (out != nullptr) *out = plain_sharpness();
}
int32_t sbg_sharpness_read(const void* json, int64_t size, sbg_sharpness* out, int32_t* named) {
    return done([&] {
        if (json == nullptr || size < 0) throw Error("no perception profiles");
        read_sharpness({static_cast<const char*>(json), static_cast<size_t>(size)}, &need(out, "room for them"), &need(named, "room for them"));
    });
}
sbg_senses* sbg_senses_create(sbg_entity* entity, const sbg_sharpness* sharpness, const sbg_senses_host* host, sbg_roster* roster, sbg_noises* noises) {
    return guard(nullptr, [&] { return new sbg_senses{std::make_shared<Senses>(of(entity), need(sharpness, "sharpness"), host, kept(roster), noises)}; });
}
void sbg_senses_destroy(sbg_senses* senses) { delete senses; }
const sbg_senses_state* sbg_senses_values(const sbg_senses* senses) { return senses == nullptr ? nullptr : &senses->senses->values(); }
int32_t sbg_senses_unaware(const sbg_senses* senses) { return senses != nullptr && senses->senses->unaware() ? 1 : 0; }
int32_t sbg_senses_tick(sbg_senses* senses, float seconds) {
    return done([&] { of(senses).tick(seconds); });
}
int32_t sbg_senses_attacked(sbg_senses* senses, const double from[3]) {
    return done([&] {
        const Vec3d p = from == nullptr ? Vec3d{} : vec(from, "place");
        of(senses).attacked(from == nullptr ? nullptr : &p);
    });
}
int32_t sbg_senses_told(sbg_senses* senses, const double at[3], int32_t player) {
    return done([&] { of(senses).told(vec(at, "place"), player); });
}
void sbg_senses_show(sbg_senses* senses, int32_t state) {
    if (senses != nullptr && state >= SBG_UNAWARE && state <= SBG_SEARCHING) senses->senses->show(state);
}
int32_t sbg_entity_notice(sbg_entity* entity, sbg_senses* senses) {
    return done([&] { of(entity).senses = senses == nullptr ? nullptr : senses->senses; });
}

// ---- A mind ---------------------------------------------------------------------------------------------------------------------------------

sbg_mind* sbg_mind_create(sbg_entity* entity, sbg_roster* roster) {
    return guard(nullptr, [&] { return new sbg_mind{std::make_shared<Mind>(entity, kept(roster))}; });
}
void sbg_mind_destroy(sbg_mind* mind) { delete mind; }
sbg_mind_state* sbg_mind_values(sbg_mind* mind) { return mind == nullptr ? nullptr : &mind->mind->s; }
int32_t sbg_mind_watch(sbg_mind* mind, sbg_roster* roster) {
    return done([&] { of(mind).watch(kept(roster)); });
}
int32_t sbg_mind_steer(sbg_mind* mind, float turn, float hop_speed, float hop_seconds) {
    return done([&] { of(mind).steer(turn, hop_speed, hop_seconds); });
}
int32_t sbg_mind_walk(sbg_mind* mind, const sbg_walk* walk) {
    return done([&] { of(mind).walk(walk); });
}
int32_t sbg_mind_wings(sbg_mind* mind, const sbg_wings* wings) {
    return done([&] { of(mind).fly(need(wings, "wings")); });
}
int32_t sbg_mind_behave(sbg_mind* mind, const sbg_mind_host* host, const sbg_behaviour* all, int32_t count) {
    return done([&] { of(mind).behave(need(host, "host of the mind"), all, count); });
}
int32_t sbg_entity_mind(sbg_entity* entity, sbg_mind* mind) {
    return done([&] { of(entity).mind = mind == nullptr ? nullptr : mind->mind; });
}
int32_t sbg_entity_think(sbg_entity* entity, float seconds) {
    return done([&] { of(entity).think(seconds); });
}
int32_t sbg_mind_tick(sbg_mind* mind, float seconds) {
    return done([&] { of(mind).tick(seconds); });
}
int32_t sbg_mind_choose(sbg_mind* mind, float seconds) {
    return done([&] { of(mind).choose(seconds); });
}
int32_t sbg_mind_walk_on(sbg_mind* mind, float seconds) {
    return done([&] { of(mind).legs().walk_on(seconds); });
}
int32_t sbg_mind_hurt(sbg_mind* mind, float damage) {
    return done([&] { of(mind).hurt(damage); });
}
int32_t sbg_mind_stop(sbg_mind* mind) {
    return done([&] { of(mind).stop(); });
}
int32_t sbg_mind_leader(const sbg_mind* mind) { return mind == nullptr ? SBG_NONE : mind->mind->leader(); }
int32_t sbg_mind_does(const sbg_mind* mind, int32_t which) { return mind != nullptr && mind->mind->does(which) ? 1 : 0; }
int32_t sbg_mind_doing(const sbg_mind* mind, int32_t* out, int32_t cap) { return mind == nullptr ? 0 : mind->mind->doing(out, cap); }
int32_t sbg_mob_once(int32_t behaviour) { return once(behaviour) ? 1 : 0; }

int32_t sbg_mind_target(sbg_mind* mind, double out[3]) {
    return whether([&] {
        const auto who = of(mind).target();
        if (who) put(Vec3d{who->x, who->y, who->z}, out);
        return who.has_value();
    });
}
int32_t sbg_mind_nearest(sbg_mind* mind, sbg_seen* out) {
    return whether([&] {
        Roster* const players = of(mind).roster();
        return players != nullptr && put(players->nearest(of(mind).self().at()), out);
    });
}
int32_t sbg_mind_alerted(const sbg_mind* mind) {
    return whether([&] { return of(mind).alerted(); });
}
int32_t sbg_mind_sees_target(sbg_mind* mind, const double eye[3], int32_t through_leaves) {
    return whether([&] { return of(mind).sees_target(vec(eye, "eye"), through_leaves != 0); });
}
int32_t sbg_mind_hurt_target(sbg_mind* mind, float amount, float knockback) {
    return whether([&] { return of(mind).hurt_target(amount, knockback); });
}
int32_t sbg_mind_blame(sbg_mind* mind, const double at[3]) {
    return done([&] { of(mind).blame(at == nullptr ? std::nullopt : std::optional(vec(at, "place"))); });
}
int32_t sbg_mind_threat(sbg_mind* mind, int32_t types, float scan, float range, double out[3]) {
    return whether([&] {
        const auto at = of(mind).threat(static_cast<uint32_t>(types), scan, range);
        if (at) put(*at, out);
        return at.has_value();
    });
}
float sbg_mind_face(sbg_mind* mind, const double* point, float turn) {
    return guard(SBG_FAR, [&] {
        const Vec3d p = point == nullptr ? Vec3d{} : vec(point, "point");
        return of(mind).face(point == nullptr ? nullptr : &p, turn);
    });
}
int32_t sbg_mind_turn(sbg_mind* mind, float x, float z, float turn, float seconds) {
    return done([&] { of(mind).turn(x, z, turn, seconds); });
}
float sbg_mind_turn_left(const sbg_mind* mind, float x, float z) {
    return guard(SBG_FAR, [&] { return of(mind).turn_left(x, z); });
}
int32_t sbg_mind_go(sbg_mind* mind, float x, float z, float speed, float seconds, int32_t hops) {
    return done([&] { of(mind).legs().go(x, z, speed, seconds, hops != 0); });
}
int32_t sbg_mind_halt(sbg_mind* mind) {
    return done([&] { of(mind).legs().halt(); });
}
int32_t sbg_mind_rise(sbg_mind* mind) {
    return whether([&] { return of(mind).legs().rise(); });
}
int32_t sbg_mind_rest(sbg_mind* mind, float seconds) {
    return done([&] { of(mind).legs().rest(seconds); });
}
int32_t sbg_mind_go_to(sbg_mind* mind, const double goal[3], float near, float speed) {
    return done([&] { of(mind).legs().go_to(vec(goal, "goal"), near, speed); });
}
int32_t sbg_mind_stay(sbg_mind* mind) {
    return done([&] { of(mind).legs().stay(); });
}
int32_t sbg_mind_close_in(sbg_mind* mind, const double* point, float distance, float speed, int32_t holding) {
    return whether([&] {
        const Vec3d p = point == nullptr ? Vec3d{} : vec(point, "point");
        return of(mind).close_in(point == nullptr ? nullptr : &p, distance, speed, holding != 0);
    });
}
int32_t sbg_mind_route(const sbg_mind* mind, int32_t air, double* xyz, int32_t cap, int32_t* complete) {
    const Route* const route = mind == nullptr ? nullptr : mind->mind->route(air != 0);
    return route == nullptr ? 0 : route->give(xyz, cap, complete);
}

// A route that found nothing, or looked at everything without finding the goal, says it at once. One that was too long is walked to its end and searched
// on from there: two ends in a row that are no nearer, and it is out of reach.
int32_t sbg_reach_lost(sbg_reach* reach, const sbg_mind* mind, float distance) {
    return whether([&] {
        sbg_reach& r = need(reach, "reach");
        const sbg_mind_state& s = of(mind).s;
        if (s.walk == SBG_WALK_NO_WAY || s.way == SBG_WAY_NO_FURTHER) return true;
        const bool there = s.way == SBG_WAY_NONE || s.way == SBG_WAY_FOUND;
        if ((s.walk != SBG_WALK_ARRIVED && s.walk != SBG_WALK_STUCK) || there) {
            r.at_end = 0;
            return false;
        }
        if (r.at_end == 0) {
            r.at_end = 1;
            if (distance < (r.ends == 0 ? SBG_FAR : r.nearest) - 1.0f) {
                r.nearest = distance;  // it got somewhere: the next search may finish it
                r.ends = 1;
            } else {
                if (r.ends == 0) r.nearest = SBG_FAR;
                ++r.ends;
            }
        }
        return r.ends >= 2;
    });
}

// ---- In the air -----------------------------------------------------------------------------------------------------------------------------

int32_t sbg_entity_glide(sbg_entity* entity, float seconds) {
    return done([&] { of(entity).glide(seconds); });
}
int32_t sbg_fly_begin(sbg_mind* mind) {
    return done([&] { of(mind).wings().begin(); });
}
int32_t sbg_fly_end(sbg_mind* mind) {
    return done([&] { of(mind).wings().end(); });
}
int32_t sbg_fly_cruise(sbg_mind* mind, double height) {
    return done([&] { of(mind).wings().cruise(height); });
}
int32_t sbg_fly_load(sbg_mind* mind, float hangs) {
    return done([&] { of(mind).wings().load(hangs); });
}
int32_t sbg_fly_to(sbg_mind* mind, const double point[3], float speed, float seconds) {
    return done([&] { of(mind).wings().to(vec(point, "point"), speed, seconds); });
}
int32_t sbg_fly_along(sbg_mind* mind, const double goal[3], float speed, float seconds) {
    return done([&] { of(mind).wings().along(vec(goal, "goal"), speed, seconds); });
}
int32_t sbg_fly_straight(sbg_mind* mind, const double point[3], float speed, float seconds) {
    return done([&] { of(mind).wings().straight(vec(point, "point"), speed, seconds); });
}
int32_t sbg_fly_way(sbg_mind* mind, const double goal[3], float seconds, double out[3]) {
    return done([&] { put(of(mind).wings().way(vec(goal, "goal"), seconds), out); });
}
int32_t sbg_fly_face(sbg_mind* mind, float x, float z, float seconds) {
    return done([&] { of(mind).wings().face({x, 0, z}, seconds); });
}
int32_t sbg_fly_bank(sbg_mind* mind, float direction[2], float turn, float seconds) {
    return done([&] {
        float* const d = &need(direction, "direction");
        Vec3f way = {d[0], 0, d[1]};
        of(mind).wings().bank(way, turn, seconds);
        d[0] = way.x;
        d[1] = way.z;
    });
}
int32_t sbg_fly_free(sbg_mind* mind, float seconds) {
    return done([&] { of(mind).wings().free(seconds); });
}
