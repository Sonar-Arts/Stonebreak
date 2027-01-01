// Minds: a species written as a script will write it, with no more than the headers; who holds on to whom; what happens when a script fails in the middle
// of a tick; what is refused; and that the rows of players are always as their server has them. That they decide as the Java did before them is for
// MindsParityTest and PerceptionParityTest. Meant to be run under the address sanitizer as well.
//   game_minds_test <the engine's library>
#include "check.hpp"

#include "game/image.hpp"
#include "stonebreak/minds.h"

#include "cenda/physics.h"

#include <cfloat>
#include <cmath>
#include <cstring>
#include <limits>
#include <map>
#include <memory>
#include <string>
#include <vector>

namespace {

const void* engine = nullptr;

template <class F>
F* of_engine(const char* name) {
    void* const f = stonebreak::image::symbol(stonebreak::image::holding(engine), name);
    if (f == nullptr) {
        std::fprintf(stderr, "the engine has no %s\n", name);
        std::exit(1);
    }
    return reinterpret_cast<F*>(f);
}
#define ENGINE(f) of_engine<decltype(f)>(#f)

template <class T, void (*Free)(T*)>
struct Freed {
    void operator()(T* p) const { Free(p); }
};
using Place = std::unique_ptr<sbg_place, Freed<sbg_place, sbg_place_destroy>>;
using List = std::unique_ptr<sbg_entities, Freed<sbg_entities, sbg_entities_destroy>>;
using Entity = std::unique_ptr<sbg_entity, Freed<sbg_entity, sbg_entity_drop>>;
using Mind = std::unique_ptr<sbg_mind, Freed<sbg_mind, sbg_mind_destroy>>;
using Senses = std::unique_ptr<sbg_senses, Freed<sbg_senses, sbg_senses_destroy>>;
using Roster = std::unique_ptr<sbg_roster, Freed<sbg_roster, sbg_roster_destroy>>;
using Noises = std::unique_ptr<sbg_noises, Freed<sbg_noises, sbg_noises_destroy>>;
using Paths = std::unique_ptr<sbg_paths, Freed<sbg_paths, sbg_paths_destroy>>;

int64_t now = 0;

sbg_place_host clock_only() {
    sbg_place_host h{};
    h.nanos = [](void*) { return now; };
    return h;
}

// A server with players that it moves about; it counts how often it is asked for all of them.
struct Server {
    std::vector<sbg_seen> players;
    int64_t changes = 1;
    int32_t fills = 0;
    std::vector<std::string> done;
    Roster roster;

    Server() {
        sbg_roster_host h{};
        h.user = this;
        h.changes = &changes;
        h.fill = [](void* u, sbg_roster* r) {
            Server& s = *static_cast<Server*>(u);
            ++s.fills;
            return sbg_roster_set(r, s.players.data(), static_cast<int32_t>(s.players.size()));
        };
        h.hurt = [](void* u, int32_t id, const double*, float amount, float) {
            Server& s = *static_cast<Server*>(u);
            s.done.push_back("hurt " + std::to_string(id) + " " + std::to_string(static_cast<int>(amount)));
            if (amount >= 20) {  // dead, and gone from the list in the middle of the tick
                std::erase_if(s.players, [&](const sbg_seen& p) { return p.id == id; });
                ++s.changes;
            }
            return int32_t{1};
        };
        h.hit = [](void* u, int32_t id, const sbg_blow*, int32_t owner) {
            static_cast<Server*>(u)->done.push_back("shot " + std::to_string(id) + " by " + std::to_string(owner));
            return int32_t{1};
        };
        h.saves = [](void*, int32_t id, int32_t dc) { return id < 0 ? int32_t{SBG_ERROR} : dc < 10 ? 1 : 0; };
        roster.reset(sbg_roster_create(&h));
        CHECK(roster != nullptr);
    }
    void put(int32_t id, double x, double z, int32_t flags = SBG_SEEN_TARGET) {
        std::erase_if(players, [&](const sbg_seen& p) { return p.id == id; });
        sbg_seen p{};
        p.id = id;
        p.x = x;
        p.y = 64;
        p.z = z;
        p.flags = flags;
        players.push_back(p);
        ++changes;
    }
};

// A dog: it sleeps, goes up to a player it is set on and bites him, and runs in circles when it was hurt. All it has is the mind's functions.
enum { RUN = 0, BITE = 1, SLEEP = 2, BEHAVIOURS = 3 };
struct Dog {
    Entity body;
    Mind mind;
    std::string log;
    int32_t hurt_ticks = 0;
    int32_t holding = 0;
    int32_t fails_at = -1;
    float bite = 3;
    sbg_entity_host host{};

    Dog(sbg_place* place, int64_t who, double x, double z) {
        host.user = this;
        host.update = [](void* u, int64_t, float dt) { return sbg_living_update(static_cast<Dog*>(u)->body.get(), dt) == SBG_OK ? int32_t{SBG_LIVED} : int32_t{SBG_ERROR}; };
        host.slow = [](void* u, int64_t, float dt) { return sbg_entity_slow(static_cast<Dog*>(u)->body.get(), dt); };
        // no `think`: its mind does
        host.died = [](void*, int64_t) { return int32_t{SBG_OK}; };
        host.struck = [](void*, int64_t, const sbg_blow*) { return int32_t{SBG_OK}; };
        host.hurt = [](void* u, int64_t, const sbg_blow* b) { return sbg_mind_hurt(static_cast<Dog*>(u)->mind.get(), b->dealt); };
        sbg_entity_desc d{};
        d.host = &host;
        d.place = place;
        d.who = who;
        d.chance = who * 7919;
        d.x = x;
        d.y = 64;
        d.z = z;
        d.type = SBG_GOBLIN;
        d.as = SBG_AS_CREATURE;
        body.reset(sbg_entity_create(&d));
        mind.reset(sbg_mind_create(body.get(), nullptr));
        CHECK(sbg_mind_steer(mind.get(), 360, 0, 0) == SBG_OK && sbg_mind_walk(mind.get(), nullptr) == SBG_OK);
        sbg_mind_host h{};
        h.user = this;
        h.can_begin = [](void* u, int32_t b) {
            Dog& dog = *static_cast<Dog*>(u);
            double at[3];
            return b == RUN ? (dog.hurt_ticks > 0 ? 1 : 0) : b == BITE ? sbg_mind_target(dog.mind.get(), at) : 1;
        };
        h.goes_on = h.can_begin;
        h.begin = [](void* u, int32_t b) { return static_cast<Dog*>(u)->says("+", b); };
        h.end = [](void* u, int32_t b) { return static_cast<Dog*>(u)->says("-", b); };
        h.tick = [](void* u, int32_t b, float dt) {
            Dog& dog = *static_cast<Dog*>(u);
            if (dog.fails_at == b) return int32_t{SBG_ERROR};
            if (b == RUN) {
                --dog.hurt_ticks;
                return sbg_mind_go(dog.mind.get(), 1, 0, 1, dt, 0);
            }
            if (b != BITE) return int32_t{SBG_OK};
            double at[3];
            if (sbg_mind_target(dog.mind.get(), at) != 1) return int32_t{SBG_ERROR};
            dog.holding = sbg_mind_close_in(dog.mind.get(), at, 2, 1, dog.holding);
            if (dog.holding == 1) CHECK(sbg_mind_hurt_target(dog.mind.get(), dog.bite, 1) == 1);
            return int32_t{SBG_OK};
        };
        h.shows = [](void*, int32_t b) { return b == RUN ? int32_t{SBG_MOB_WANDERING} : b == BITE ? int32_t{SBG_MOB_STAB} : int32_t{SBG_MOB_SLEEPING}; };
        h.hurt = [](void* u, int32_t b, float) {
            Dog& dog = *static_cast<Dog*>(u);
            dog.log += "!" + std::to_string(b);
            if (b == RUN) dog.hurt_ticks = 3;
            return int32_t{SBG_OK};
        };
        const sbg_behaviour all[BEHAVIOURS] = {{0, 1, SBG_USES_LEGS, 0}, {5, 1, SBG_USES_LEGS | SBG_USES_EYES, 0}, {9, 1, SBG_USES_LEGS, 0}};
        CHECK(sbg_mind_behave(mind.get(), &h, all, BEHAVIOURS) == SBG_OK);
        CHECK(sbg_entity_mind(body.get(), mind.get()) == SBG_OK);
    }
    int32_t says(const char* what, int32_t which) {
        log += what + std::to_string(which);
        return SBG_OK;
    }
    sbg_entity_state& s() { return *sbg_entity_values(body.get()); }
};

void a_species() {
    const sbg_place_host clock = clock_only();
    Place place(sbg_place_create(nullptr, 0, &clock));
    const sbg_entities_host nothing = [] {
        sbg_entities_host h{};
        h.joined = [](void*, int64_t) { return int32_t{SBG_OK}; };
        h.left = h.joined;
        h.let_go = h.joined;
        h.aimed = [](void*) { return int32_t{SBG_OK}; };
        return h;
    }();
    List list(sbg_entities_create(place.get(), &nothing));
    Server server;
    CHECK(sbg_place_roster(place.get(), server.roster.get()) == SBG_OK);
    Dog dog(place.get(), 1, 0, 0), other(place.get(), 2, 0.5, 0);
    for (Dog* d : {&dog, &other}) CHECK(sbg_entities_add(list.get(), d->body.get()) == SBG_OK);
    const auto tick = [&] { return sbg_entities_tick(list.get(), 0.05f); };

    CHECK(tick() == SBG_OK && dog.log == "+2" && dog.s().clip == SBG_MOB_SLEEPING && sbg_mind_leader(dog.mind.get()) == SLEEP);
    const int32_t asked = server.fills;
    for (int i = 0; i < 10; ++i) CHECK(tick() == SBG_OK);
    CHECK(server.fills == asked);  // nobody moved: nobody was asked for again

    server.put(7, 1, 1);
    CHECK(tick() == SBG_OK && dog.log == "+2-2+1" && dog.s().clip == SBG_MOB_STAB && dog.s().clip_once == 1 && server.done.size() == 2 && server.done[0] == "hurt 7 3");
    CHECK(dog.s().yaw != 0 && sbg_mind_values(dog.mind.get())->walk == SBG_WALK_IDLE);

    sbg_blow blow{};
    blow.amount = 1;
    blow.source = SBG_BY_PLAYER;
    blow.from_known = 1;
    blow.from_x = 9;
    blow.weapon = SBG_BLOW_NO_WEAPON;
    CHECK(sbg_living_hit(dog.body.get(), &blow) == 1 && dog.log.ends_with("!0!1!2"));
    CHECK(sbg_mind_values(dog.mind.get())->attacker_known == 1 && sbg_mind_values(dog.mind.get())->attacker[0] == 9);
    CHECK(tick() == SBG_OK && dog.log.ends_with("-1+0") && dog.s().vx > 0);

    // The first bite is his last: the other one, later in the same tick, finds nobody.
    for (int i = 0; i < 5; ++i) CHECK(tick() == SBG_OK);
    server.done.clear();
    dog.bite = 20;
    CHECK(tick() == SBG_OK && server.done == std::vector<std::string>{"hurt 7 20"} && other.log.ends_with("-1+2"));
}

void a_script_that_fails() {
    const sbg_place_host clock = clock_only();
    Place place(sbg_place_create(nullptr, 0, &clock));
    Dog dog(place.get(), 1, 0, 0);
    dog.fails_at = SLEEP;
    CHECK(sbg_mind_tick(dog.mind.get(), 0.05f) == SBG_ERROR && std::string(sbg_last_error()).find("script") != std::string::npos);
    CHECK(sbg_entity_think(dog.body.get(), 0.05f) == SBG_ERROR && sbg_living_update(dog.body.get(), 0.05f) == SBG_ERROR);
    dog.fails_at = -1;
    CHECK(sbg_mind_tick(dog.mind.get(), 0.05f) == SBG_OK && sbg_mind_does(dog.mind.get(), SLEEP) == 1 && sbg_mind_does(dog.mind.get(), 99) == 0);
    int32_t doing[3];
    CHECK(sbg_mind_doing(dog.mind.get(), doing, 3) == 1 && doing[0] == SLEEP);
    CHECK(sbg_mind_stop(dog.mind.get()) == SBG_OK && sbg_mind_leader(dog.mind.get()) == SBG_NONE && dog.log.ends_with("-2"));
}

// Whoever made an entity, its mind, its senses and its players lets go of them in any order; a garbage collector has none.
void lifetimes() {
    for (int order = 0; order < 24; ++order) {
        const sbg_place_host clock = clock_only();
        Place place(sbg_place_create(nullptr, 0, &clock));
        auto server = std::make_unique<Server>();
        server->put(1, 2, 2);
        auto dog = std::make_unique<Dog>(place.get(), 1, 0, 0);
        sbg_sharpness sharp;
        sbg_sharpness_plain(&sharp);
        Senses senses(sbg_senses_create(dog->body.get(), &sharp, nullptr, server->roster.get(), nullptr));
        CHECK(sbg_entity_notice(dog->body.get(), senses.get()) == SBG_OK && sbg_mind_watch(dog->mind.get(), server->roster.get()) == SBG_OK);
        CHECK(sbg_entity_think(dog->body.get(), 0.3f) == SBG_OK);
        int left[4] = {0, 1, 2, 3};
        for (int k = 4, n = order; k > 0; n /= k, --k) {
            const int i = n % k, what = left[i];
            left[i] = left[k - 1];
            if (what == 0) senses.reset();
            if (what == 1) dog->mind.reset();
            if (what == 2) dog->body.reset();
            if (what == 3) server->roster.reset();
            // What the entity has goes on, whoever let go of it.
            if (dog->body != nullptr) CHECK(sbg_senses_values(senses.get()) == nullptr || sbg_senses_tick(senses.get(), 0.3f) == SBG_OK);
        }
    }
    // Without them again.
    const sbg_place_host clock = clock_only();
    Place place(sbg_place_create(nullptr, 0, &clock));
    Dog dog(place.get(), 1, 0, 0);
    CHECK(sbg_entity_mind(dog.body.get(), nullptr) == SBG_OK && sbg_entity_notice(dog.body.get(), nullptr) == SBG_OK && sbg_entity_think(dog.body.get(), 1) == SBG_OK && dog.log.empty());
}

void refused() {
    sbg_mind_destroy(nullptr);
    sbg_senses_destroy(nullptr);
    sbg_roster_destroy(nullptr);
    sbg_noises_destroy(nullptr);
    sbg_paths_destroy(nullptr);
    CHECK(sbg_mind_tick(nullptr, 1) == SBG_ERROR && sbg_mind_values(nullptr) == nullptr && sbg_mind_leader(nullptr) == SBG_NONE && sbg_mind_route(nullptr, 0, nullptr, 0, nullptr) == 0);
    CHECK(sbg_senses_create(nullptr, nullptr, nullptr, nullptr, nullptr) == nullptr && sbg_roster_create(nullptr) == nullptr && sbg_noises_create(nullptr) == nullptr);
    CHECK(sbg_paths_create(nullptr, 0, 1) == nullptr && sbg_paths_ended(nullptr) == 1 && sbg_paths_step(nullptr) == SBG_ERROR);
    Mind choice(sbg_mind_create(nullptr, nullptr));
    CHECK(choice != nullptr && sbg_mind_tick(choice.get(), 1) == SBG_ERROR && sbg_mind_steer(choice.get(), 1, 1, 1) == SBG_ERROR && sbg_mind_choose(choice.get(), 1) == SBG_OK);

    const sbg_place_host clock = clock_only();
    Place place(sbg_place_create(nullptr, 0, &clock));
    Dog dog(place.get(), 1, 0, 0);
    const double here[3] = {1, 2, 3};
    const sbg_mind_host h{};
    CHECK(sbg_mind_behave(dog.mind.get(), &h, nullptr, 0) == SBG_ERROR);  // it has some
    CHECK(sbg_fly_to(dog.mind.get(), here, 1, 1) == SBG_ERROR && sbg_mind_go_to(dog.mind.get(), nullptr, 1, 1) == SBG_ERROR);
    CHECK(sbg_mind_face(dog.mind.get(), nullptr, 90) == SBG_FAR && sbg_mind_close_in(dog.mind.get(), nullptr, 1, 1, 0) == SBG_ERROR);
    Mind bare(sbg_mind_create(dog.body.get(), nullptr));
    CHECK(sbg_mind_walk(bare.get(), nullptr) == SBG_ERROR && sbg_mind_halt(bare.get()) == SBG_ERROR && sbg_mind_tick(bare.get(), 0.05f) == SBG_OK);

    sbg_sharpness out[SBG_ENTITY_TYPES];
    int32_t named[SBG_ENTITY_TYPES];
    const auto read = [&](const char* json) { return sbg_sharpness_read(json, static_cast<int64_t>(std::strlen(json)), out, named); };
    CHECK(read(R"({"_note": 1, "COW": {"visionRange": 7, "alertness": {"searching": 2}}})") == SBG_OK && named[SBG_COW] == 1 && named[SBG_SHEEP] == 0);
    CHECK(out[SBG_COW].sight == 7 && out[SBG_COW].eager[SBG_SEARCHING] == 2 && out[SBG_COW].ears == 0);
    CHECK(read(R"({"COWW": {"alertness": {}}})") == SBG_ERROR && read(R"({"COW": {"visionrange": 7, "alertness": {}}})") == SBG_ERROR);
    CHECK(read(R"({"COW": {"visionRange": "far", "alertness": {}}})") == SBG_ERROR && read(R"({"COW": {}})") == SBG_ERROR && read("{") == SBG_ERROR);
}

void noises() {
    const sbg_place_host clock = clock_only();
    now = 5;
    Noises all(sbg_noises_create(&clock));
    CHECK(sbg_noise_make(all.get(), 1, 2, 3, 4, 9) == SBG_OK && sbg_noise_make(all.get(), 0, 0, 0, 0, 0) == SBG_OK && sbg_noises_latest(all.get()) == 1);
    CHECK(sbg_noise_make(all.get(), 1, 2, 3, std::numeric_limits<float>::quiet_NaN(), 0) == SBG_OK && sbg_noises_latest(all.get()) == 1);
    now += SBG_NOISE_NANOS;
    sbg_noise n[2];
    CHECK(sbg_noises_since(all.get(), 0, n, 2) == 1 && n[0].number == 1 && n[0].source == 9 && n[0].z == 3);
    ++now;
    CHECK(sbg_noises_since(all.get(), 0, n, 2) == 0 && sbg_noises_latest(all.get()) == 1);
    Place nowhere(sbg_place_create(nullptr, 0, &clock));
    CHECK(sbg_place_noises(nowhere.get()) == nullptr && sbg_place_paths(nowhere.get(), 1) == nullptr && sbg_around_ground(nowhere.get(), 0, 0, 0) == -std::numeric_limits<double>::infinity());
    CHECK(sbg_around_light(nowhere.get(), 0, 0, 0) == 1 && sbg_around_free(nowhere.get(), 0, 0, 0, 1) == 1);
}

void players() {
    Server server;
    sbg_roster* const r = server.roster.get();
    const double here[3] = {0, 64, 0};
    sbg_seen s;
    CHECK(sbg_roster_nearest(r, here, &s) == 0);
    server.put(1, 3, 0);
    server.put(2, -3, 0);
    server.put(3, 1, 0, 0);  // who only watches
    CHECK(sbg_roster_nearest(r, here, &s) == 1 && s.id == 1);  // as near as the second, and before him
    CHECK(sbg_roster_find(r, 3, here, &s) == 1 && sbg_roster_find(r, 4, here, &s) == 0 && sbg_roster_within(r, here, 2, &s, 1) == 1 && s.id == 3 && sbg_roster_within(r, here, 3, nullptr, 0) == 3);
    const double far[3] = {0, 64, 7};
    CHECK(sbg_roster_hurt(r, 1, here, 1, 0) == 1 && sbg_roster_hurt(r, 1, far, 1, 0) == 0 && sbg_roster_hurt(r, 9, here, 1, 0) == 0);
    sbg_blow blow{};
    const double in_first[3] = {3, 65, 0}, in_watcher[3] = {1, 65, 0};
    CHECK(sbg_roster_hit_at(r, in_first, 0, &blow, SBG_NOBODY) == 1 && server.done.back() == "shot 1 by -1" && sbg_roster_hit_at(r, in_first, 0, &blow, 1) == 0);
    CHECK(sbg_roster_hit_at(r, in_watcher, 0, &blow, SBG_NOBODY) == 0 && sbg_roster_hit_at(r, here, 0, &blow, SBG_NOBODY) == 0);
    CHECK(sbg_roster_ignite_at(r, in_first, 0, 1, 1) == 0 && sbg_roster_in_water(r, 1) == 0);  // it has no such function
    CHECK(sbg_roster_saves(r, 1, 5) == 1 && sbg_roster_saves(r, 1, 15) == 0 && sbg_roster_saves(r, -1, 5) == SBG_ERROR);
    server.players[0].yaw = 90;
    float look[3];
    sbg_seen_look(&server.players[0], look);
    CHECK(std::fabs(look[0]) < 1e-6f && look[2] == 1);
}

void routes() {
    cp_world_desc d{};
    d.fill = [](void*, int64_t, int64_t y0, int64_t, int32_t sx, int32_t sy, int32_t sz, uint16_t* shapes, uint16_t* fluids) {
        for (int32_t i = 0; i < sx * sy * sz; ++i) {
            shapes[i] = y0 + i / (sx * sz) < 64 ? 1 : 0;
            fluids[i] = 0;
        }
        return int32_t{1};
    };
    cp_world* const physics = ENGINE(cp_world_create)(&d);
    const cp_box whole = {0, 0, 0, 1, 1, 1};
    CHECK(physics != nullptr && ENGINE(cp_shape_define)(physics, 1, &whole, 1, SBG_BODY_SOLID, 0) == CP_OK);
    Paths paths(sbg_paths_create(physics, 0, 256));
    const sbg_place_host clock = clock_only();
    Place place(sbg_place_create(nullptr, 0, &clock));
    Dog dog(place.get(), 1, 0, 0);
    sbg_way way{{0.5, 64, 0.5}, {6.5, 64, 0.5}, 1, 4, 2, 500, FLT_MAX, 1, 0, {}};
    CHECK(sbg_entity_walk(dog.body.get(), 0, &way.walk) == SBG_OK && way.walk.swims == 1 && way.walk.step == 0.5f);
    const int64_t q = sbg_way_ask(paths.get(), &way);
    sbg_way_found found{};
    double xyz[30];
    CHECK(q > 0 && sbg_way_answer(paths.get(), q, &found, xyz, 10) == 0 && sbg_paths_step(paths.get()) == SBG_OK);
    CHECK(sbg_way_answer(paths.get(), q, &found, xyz, 10) == 1 && found.how == SBG_WAY_FOUND && found.points > 0 && std::fabs(xyz[(found.points - 1) * 3] - 6.5) <= 1);
    CHECK(sbg_way_forget(paths.get(), q) == SBG_OK && sbg_way_answer(paths.get(), q, &found, xyz, 10) == SBG_ERROR);
    sbg_reached cells[8];
    CHECK(sbg_paths_reach(paths.get(), way.feet, 2, 0, 3, 20, FLT_MAX, &way.walk, cells, 8) == 20 && cells[0].from == -1 && cells[1].from == 0 && cells[0].y == 64);
    float top = 0;
    CHECK(sbg_paths_cell(paths.get(), 0, 63, 0, &top) == SBG_CELL_SOLID && top == 1 && sbg_paths_cell(paths.get(), 0, 64, 0, nullptr) == 0 && sbg_paths_cell(paths.get(), 0, 256, 0, nullptr) == SBG_CELL_UNKNOWN);
    sbg_paths_load load;
    sbg_paths_load_get(paths.get(), &load);
    CHECK(load.asked == 1 && load.done == 1 && load.waiting == 0);
    sbg_paths_end(paths.get());
    sbg_paths_end(paths.get());
    sbg_paths_load_get(paths.get(), &load);
    CHECK(sbg_paths_ended(paths.get()) == 1 && load.asked == 0 && sbg_way_ask(paths.get(), &way) == SBG_ERROR && sbg_paths_step(paths.get()) == SBG_ERROR);
    ENGINE(cp_world_destroy)(physics);
}

}  // namespace

int main(int, char** argv) {
    engine = engine_at(argv[1]);
    if (sbg_engine(engine) != SBG_OK) {
        std::fprintf(stderr, "%s\n", sbg_last_error());
        return 1;
    }
    a_species();
    a_script_that_fails();
    lifetimes();
    refused();
    noises();
    players();
    routes();
    return report();
}
