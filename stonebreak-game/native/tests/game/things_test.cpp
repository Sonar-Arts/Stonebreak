// Drops, shots and areas without a world, an engine or a file: how they are made and let go, what is refused, and what comes of a host that fails.
// What they do among blocks and creatures is compared with the Java they came from (ThingsParityTest).
#include "check.hpp"

#include "game/living/entity.hpp"
#include "stonebreak/minds.h"
#include "stonebreak/things.h"

#include <cmath>
#include <cstring>
#include <limits>
#include <string>
#include <vector>

using namespace stonebreak;

namespace {

struct Heard {
    std::vector<std::string> all;
    sbg_around around{};
    bool fails = false;
    bool hits = false;
    int spares = 0;
};

Heard& of(void* user) { return *static_cast<Heard*>(user); }

int32_t around(void* user, int64_t, sbg_around* out) {
    if (of(user).fails) return SBG_ERROR;
    *out = of(user).around;
    return SBG_OK;
}

sbg_thing_host things(Heard& h) {
    sbg_thing_host t{};
    t.user = &h;
    t.around = around;
    return t;
}

// Players who are asked each time.
sbg_roster* players(Heard& h) {
    sbg_roster_host r{};
    r.user = &h;
    r.nearest = [](void*, const double*, sbg_seen*) { return 0; };
    r.within = [](void*, const double*, float, sbg_seen*, int32_t) { return 0; };
    r.find = [](void*, int32_t, const double*, double*) { return 0; };
    r.sees = [](void*, int32_t, const double*, const double*, int32_t) { return 0; };
    r.ignite_at = [](void*, const double*, float, float, float) { return 0; };
    r.hit_at = [](void* user, const double at[3], float margin, const sbg_blow* blow, int32_t by) {
        of(user).all.push_back("hit " + std::to_string(by) + (margin > 0.3f ? " wide" : " close") + (at[1] > 0 && blow->amount >= 1 ? "" : " wrong"));
        return of(user).hits ? 1 : 0;
    };
    return sbg_roster_create(&r);
}

const sbg_entity_host kHost{};

struct Stage {
    sbg_place_host host{};
    sbg_place* place = nullptr;

    Stage() {
        host.nanos = [](void*) { return int64_t{0}; };
        place = sbg_place_create(nullptr, 0, &host);
        CHECK(place != nullptr);
    }
    Stage(const Stage&) = delete;
    Stage& operator=(const Stage&) = delete;
    ~Stage() { sbg_place_destroy(place); }

    sbg_entity_desc desc(int32_t type, double y = 64, int64_t who = 1, int32_t as = 0) const { return {&kHost, place, who, 42, 0.5, y, 0.5, type, as}; }
};

void arrows() {
    Heard heard;
    sbg_roster* const roster = players(heard);
    const Stage stage;
    CHECK(sbg_place_roster(stage.place, roster) == SBG_OK);
    const sbg_thing_host host = things(heard);
    const sbg_entity_desc desc = stage.desc(SBG_ARROW);
    const float speed[3] = {45, 0, 0};
    CHECK(sbg_arrow_create(nullptr, &host, speed) == nullptr && sbg_arrow_create(&desc, nullptr, speed) == nullptr);
    CHECK(sbg_arrow_create(&desc, &host, nullptr) == nullptr && std::strlen(sbg_last_error()) > 0);

    sbg_entity* arrow = sbg_arrow_create(&desc, &host, speed);
    CHECK(arrow != nullptr);
    sbg_entity_state& s = *sbg_entity_values(arrow);
    CHECK(s.vx == 45 && s.length == 0.5f && s.yaw == 270);
    CHECK(sbg_flight_values(arrow) != nullptr && sbg_drop_values(arrow) == nullptr && sbg_orb_values(arrow) == nullptr && sbg_bobber_values(arrow) == nullptr);

    // Nobody can be asked: it flies on, and is lifted against its weight. The world moves it.
    heard.around.count = SBG_NONE;
    CHECK(sbg_entity_tick(arrow, 0.05f) == SBG_LIVED && s.alive == 1 && s.vy == 30.0f * 0.05f && heard.all.empty());
    // A player's is for other players only when it has an owner.
    heard.around.count = 0;
    CHECK(sbg_entity_tick(arrow, 0.05f) == SBG_LIVED && heard.all.empty());
    s.owner = 3;
    CHECK(sbg_entity_tick(arrow, 0.05f) == SBG_LIVED && s.alive == 1);
    heard.hits = true;
    CHECK(sbg_entity_tick(arrow, 0.05f) == SBG_LIVED && s.alive == 0);
    CHECK(heard.all == (std::vector<std::string>{"hit 3 close", "hit 3 close"}));

    // The way it is seen to fly: as it is turned at first, then as it came.
    CHECK(sbg_flight_seen(arrow) == 0 && std::fabs(sbg_flight_values(arrow)->head_x - 1) < 1e-6f);
    s.y += 2;
    CHECK(sbg_flight_seen(arrow) == 1 && sbg_flight_values(arrow)->head_y == 1 && sbg_flight_seen(arrow) == 0 && sbg_flight_values(arrow)->head_y == 1);
    sbg_entity_drop(arrow);

    // It holds on to its shooter, who may be gone for everybody else.
    heard = {};
    heard.hits = true;
    const sbg_entity_desc cow = stage.desc(SBG_COW, 64, 2, SBG_AS_CREATURE);
    sbg_entity* shooter = sbg_entity_create(&cow);
    arrow = sbg_arrow_create(&desc, &host, speed);
    const sbg_dice dice = {1, 6, 1};
    CHECK(sbg_arrow_fired_by(arrow, shooter, nullptr) == SBG_ERROR && sbg_arrow_fired_by(shooter, shooter, &dice) == SBG_ERROR);
    CHECK(sbg_arrow_fired_by(arrow, shooter, &dice) == SBG_OK);
    sbg_entity_drop(shooter);
    CHECK(sbg_entity_tick(arrow, 0.05f) == SBG_LIVED && sbg_entity_values(arrow)->alive == 0 && heard.all == std::vector<std::string>{"hit -1 wide"});
    sbg_entity_drop(arrow);

    // What a host fails at ends the tick, and says so.
    arrow = sbg_arrow_create(&desc, &host, speed);
    heard.fails = true;
    CHECK(sbg_entity_tick(arrow, 0.05f) == SBG_ERROR && std::strlen(sbg_last_error()) > 0);
    sbg_entity_drop(arrow);
    sbg_roster_destroy(roster);
}

void caltrops() {
    const Stage stage;
    Heard heard;
    const sbg_thing_host host = things(heard);
    const sbg_entity_desc desc = stage.desc(SBG_CALTROP_CLUSTER), cow = stage.desc(SBG_COW, 64.5, 2, SBG_AS_CREATURE), far = stage.desc(SBG_COW, 66, 3, SBG_AS_CREATURE),
                          orb = stage.desc(SBG_ARROW, 64, 4);
    sbg_entity* some[3] = {sbg_entity_create(&orb), sbg_entity_create(&far), sbg_entity_create(&cow)};
    heard.around.some = some;
    heard.around.count = 2;
    sbg_entity* it = sbg_caltrops_create(&desc, &host, 1, 0.6f, 3);
    CHECK(sbg_entity_tick(it, 0.05f) == SBG_LIVED_MOVED && sbg_entity_values(it)->alive == 1);
    heard.around.count = 3;
    CHECK(sbg_entity_tick(it, 0.05f) == SBG_LIVED_MOVED && sbg_entity_values(it)->alive == 0);
    CHECK(sbg_living_effects(some[2]) == 1 << SBG_EFFECT_FLAT_FOOTED && sbg_living_effects(some[1]) == 0);
    sbg_entity_drop(it);
    it = sbg_caltrops_create(&desc, &host, 1, 0.6f, 3);
    heard.around.count = 0;
    for (int i = 0; i < 20; i++) sbg_entity_tick(it, 0.06f);
    CHECK(sbg_entity_values(it)->alive == 0);  // its time is up
    sbg_entity_drop(it);
    for (sbg_entity* e : some) sbg_entity_drop(e);
}

void refused() {
    const Stage stage;
    Heard heard;
    const sbg_thing_host host = things(heard);
    const sbg_entity_desc desc = stage.desc(SBG_BLOCK_DROP);
    const float way[3] = {1, 0, 0};
    const double at[3] = {0, 0, 0};
    const sbg_stack stack{};
    const sbg_bolt_desc bolt{};
    const sbg_rune_bolt_desc rune{};
    sbg_zone_desc zone{};
    float out[3];
    CHECK(sbg_drop_create(&desc, &host, nullptr, &stack) == nullptr && sbg_bolt_create(&desc, &host, nullptr, &bolt) == nullptr);
    CHECK(sbg_rune_bolt_create(&desc, &host, nullptr, &rune) == nullptr && sbg_orb_create(&desc, &host, nullptr, 1) == nullptr);
    CHECK(sbg_bobber_create(&desc, &host, nullptr, way) == nullptr && sbg_zone_create(&desc, &host, nullptr, nullptr) == nullptr);
    zone.pulses = 1;  // and no time between them: it would strike for ever
    CHECK(sbg_zone_create(&desc, &host, nullptr, &zone) == nullptr && std::string(sbg_last_error()).find("pulse") != std::string::npos);
    CHECK(sbg_orb_put_out(nullptr) == SBG_ERROR && sbg_orb_relight(nullptr, 1) == SBG_ERROR && sbg_bolt_burst(nullptr) == SBG_ERROR);
    CHECK(sbg_bobber_catch(nullptr, nullptr, at, nullptr, out) == SBG_ERROR && sbg_thing_deal(&host, -1, nullptr, nullptr, 0, 0, 0, 0, nullptr) == SBG_ERROR);
    CHECK(sbg_flight_seen(nullptr) == 0 && sbg_bobber_offset(nullptr) == 0 && sbg_orbs_shot(nullptr, nullptr, 0, at, at, 0, -1) == 0);
    CHECK(sbg_drop_thrown(nullptr, at, nullptr, nullptr, nullptr) == SBG_ERROR && sbg_drops_broken(nullptr, nullptr, at, 1, nullptr, 0, 0, nullptr, nullptr, nullptr, 0) == SBG_ERROR);
    CHECK(sbg_crawl(nullptr, 1, at, way, 1, 1, nullptr, nullptr) == SBG_ERROR);
}

void cells() {
    const int64_t cell[3] = {-3, 5, 7};
    const double near[3] = {0, 0, 0};
    double out[3];
    // Without physics nothing is closed: the first one.
    CHECK(sbg_drop_cell(nullptr, cell, 0, near, out) == 1 && out[0] == -2.5 && out[1] == 5.5 && out[2] == 7.5);
    CHECK(sbg_drop_cell(nullptr, cell, 1, nullptr, out) == 1 && out[0] == -1.5);
    CHECK(sbg_drop_cell(nullptr, nullptr, 0, nullptr, out) == SBG_ERROR);
}

int32_t flat(void*, double, double y, double) { return y < 64 ? 1 : 0; }

void ways() {
    float way[3] = {1, 0, 0};
    const float goal[3] = {0, 0, 1};
    sbg_turn_toward(way, goal, 0.1f);
    CHECK(std::fabs(std::atan2(way[2], way[0]) - 0.1f) < 1e-5f);
    sbg_turn_toward(way, goal, 2);
    CHECK(way[0] == 0 && way[2] == 1);

    double at[3] = {0.5, 70, 0.5};
    const double eye[3] = {0.5, 80, 0.5};
    const float look[3] = {0.5f, -0.8f, 0};
    for (int i = 0; i < 100; i++) CHECK(sbg_crawl(at, 0.05, eye, look, 2, 6, flat, nullptr) == SBG_OK);
    CHECK(at[1] == 64 + SBG_CRAWL_HOVER && at[0] > 3 && at[2] == 0.5);
    const double before = at[0];
    CHECK(sbg_crawl(at, std::numeric_limits<double>::quiet_NaN(), eye, look, 2, 6, flat, nullptr) == SBG_OK && at[0] == before);
    CHECK(sbg_crawl(at, 0.05, eye, look, 2, 6, [](void*, double, double, double) { return int32_t{SBG_ERROR}; }, nullptr) == SBG_ERROR);

    sbg_follow* follow = sbg_follow_create(eye);
    CHECK(follow != nullptr && sbg_follow_create(nullptr) == nullptr);
    const float north[3] = {0, 0, -1};
    for (int i = 0; i < 300; i++) CHECK(sbg_follow_step(follow, 1 / 60.0f, eye, north, nullptr, nullptr) == SBG_OK);
    double to[3];
    sbg_follow_at(follow, to);
    CHECK(std::fabs(to[0] - eye[0] - SBG_FOLLOW_RIGHT) < 1e-3 && std::fabs(to[1] - eye[1] - SBG_FOLLOW_UP) < 1e-3 && std::fabs(eye[2] - to[2] - SBG_FOLLOW_AHEAD) < 1e-3);
    CHECK(sbg_follow_step(nullptr, 1, eye, north, nullptr, nullptr) == SBG_ERROR);
    sbg_follow_destroy(follow);
    sbg_follow_destroy(nullptr);
}

void figures() {
    const Stage stage;
    const sbg_entity_desc desc = stage.desc(SBG_ILLUSION_DECOY, 64, 1, SBG_AS_CREATURE);
    sbg_entity* decoy = sbg_entity_create(&desc);
    sbg_pace pace{};
    pace.x = pace.z = 0.5;
    pace.y = 64;
    const double from[3] = {0, 0, 0}, to[3] = {1, 0.5, 0};
    CHECK(sbg_decoy_follow(decoy, from, to, 180, 30) == SBG_OK);
    const sbg_entity_state& s = *sbg_entity_values(decoy);
    CHECK(s.x == -0.5 && s.y == 64.5 && s.yaw == 210);
    sbg_pace_of(decoy, 0.5f, &pace);
    CHECK(pace.vx == -2 && pace.vy == 1 && pace.speed == 2 && pace.x == s.x);
    sbg_pace_of(decoy, 0, &pace);
    CHECK(pace.speed == 0 && pace.vx == 0);
    CHECK(sbg_decoy_follow(nullptr, from, to, 0, 0) == SBG_ERROR);
    sbg_entity_drop(decoy);
}

}  // namespace

int main() {
    arrows();
    caltrops();
    refused();
    cells();
    ways();
    figures();
    return report();
}
