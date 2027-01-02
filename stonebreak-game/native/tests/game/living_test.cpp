// Entities and the list of them: who holds on to whom, what happens when a host fails or changes the list in the middle of it, who is not let live, and
// which cube keeps whom. That they behave as the Java did before them is for LivingParityTest. Meant to be run under the address sanitizer as well.
//   game_living_test <the engine's library>
#include "check.hpp"

#include "game/image.hpp"
#include "game/living/entities.hpp"
#include "stonebreak/living.h"
#include "stonebreak/world.h"

#include "cenda/physics.h"
#include "cenda/voxel_world.h"
#include "mason/assets.h"

#include <atomic>
#include <chrono>
#include <functional>
#include <future>
#include <limits>
#include <map>
#include <memory>
#include <numeric>
#include <set>
#include <string>
#include <thread>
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
using OwnEntity = std::unique_ptr<sbg_entity, Freed<sbg_entity, sbg_entity_drop>>;
using OwnCube = std::unique_ptr<sbg_cube, Freed<sbg_cube, sbg_cube_drop>>;

// A host that writes down what it hears, fails where it is told to, and does something in between when it is asked to. What every creature does in a tick
// it lets the library do.
struct Host {
    std::vector<std::string> heard;
    std::string fails;  // at this one, once
    std::map<std::string, std::function<void(int64_t)>> then;
    std::map<int64_t, sbg_entity*> all;
    std::set<int64_t> let_go;
    int32_t moves_itself = 0;
    int32_t credited = -1;  // the player of the last credit
    sbg_entities* list = nullptr;
    cp_world* physics = nullptr;
    int64_t now = 0;
    sbg_entity_host functions{};
    sbg_entities_host of_list{};

    static Host& of(void* user) { return *static_cast<Host*>(user); }

    int32_t hears(const char* what, int64_t who) {
        heard.push_back(what + std::to_string(who));
        if (const auto it = then.find(what); it != then.end()) it->second(who);
        if (fails != what) return SBG_OK;
        fails.clear();
        return SBG_ERROR;
    }
    int32_t count(const std::string& what) const {
        return static_cast<int32_t>(std::count_if(heard.begin(), heard.end(), [&](const std::string& h) { return h.starts_with(what); }));
    }

    Host() {
        functions.user = of_list.user = this;
        functions.update = [](void* u, int64_t who, float dt) {
            if (of(u).hears("update", who) == SBG_ERROR || sbg_living_update(of(u).all.at(who), dt) == SBG_ERROR) return int32_t{SBG_ERROR};
            return of(u).moves_itself != 0 ? int32_t{SBG_LIVED_MOVED} : int32_t{SBG_LIVED};
        };
        functions.slow = [](void* u, int64_t who, float dt) {
            return of(u).hears("slow", who) == SBG_ERROR ? int32_t{SBG_ERROR} : sbg_entity_slow(of(u).all.at(who), dt);
        };
        functions.shown = [](void* u, int64_t who, float) { return of(u).hears("shown", who); };
        functions.played = [](void* u, int64_t who, float) { return of(u).hears("played", who); };
        functions.think = [](void* u, int64_t who, float) { return of(u).hears("think", who); };
        functions.stepped = [](void* u, int64_t who) { return of(u).hears("stepped", who); };
        functions.died = [](void* u, int64_t who) { return of(u).hears("died", who); };
        functions.struck = [](void* u, int64_t who, const sbg_blow*) { return of(u).hears("struck", who); };
        functions.hurt = [](void* u, int64_t who, const sbg_blow*) { return of(u).hears("hurt", who); };
        functions.send_hit = [](void* u, int64_t who, const sbg_blow*) { return of(u).hears("send_hit", who) == SBG_ERROR ? int32_t{SBG_ERROR} : 1; };
        functions.send_effect = [](void* u, int64_t who, int32_t, float, float) { return of(u).hears("send_effect", who); };
        functions.send_push = [](void* u, int64_t who, float, float, float, float, float) { return of(u).hears("send_push", who); };
        functions.credit = [](void* u, int64_t who, int32_t player, float, int32_t, int32_t) {
            of(u).credited = player;
            return of(u).hears("credit", who);
        };
        functions.keep = [](void* u, int64_t who, sbg_kept* to) {
            sbg_kept_text(to, "aiState", "IDLE");
            return of(u).hears("keep", who);
        };
        of_list.joined = [](void* u, int64_t who) { return of(u).hears("joined", who); };
        of_list.left = [](void* u, int64_t who) { return of(u).hears("left", who); };
        of_list.moved = [](void* u, float) { return of(u).hears("moved", 0); };
        of_list.aimed = [](void* u) { return of(u).hears("aimed", 0); };
        of_list.settle = [](void* u, int64_t cx, int64_t) { return of(u).hears("settle", cx); };
        of_list.restore = [](void* u, const sbg_saved_entity* saved, sbg_entity** made) {
            Host& h = of(u);
            const int64_t who = 100 + static_cast<int64_t>(h.all.size());
            if (h.hears("restore", who) == SBG_ERROR) return int32_t{SBG_ERROR};
            *made = h.make(who, saved->position[0], saved->position[1], saved->position[2], saved->type);
            return int32_t{SBG_OK};
        };
        of_list.let_go = [](void* u, int64_t who) {
            of(u).let_go.insert(who);
            return int32_t{SBG_OK};
        };
    }
    Host(const Host&) = delete;
    Host& operator=(const Host&) = delete;
    ~Host() {
        for (const auto& [who, e] : all) sbg_entity_drop(e);
    }

    sbg_place_host around() {
        sbg_place_host h{};
        h.user = this;
        h.physics = h.ground = [](void* u) -> void* { return of(u).physics; };
        h.nanos = [](void* u) { return of(u).now; };
        return h;
    }
    sbg_place* place = nullptr;  // for what is made here

    sbg_entity* make(int64_t who, double x = 0, double y = 64, double z = 0, int32_t type = SBG_COW) {
        sbg_entity_desc d{};
        d.host = &functions;
        d.place = place;
        d.who = who;
        d.chance = who * 7919;
        d.x = x;
        d.y = y;
        d.z = z;
        d.type = type;
        d.as = type < SBG_BLOCK_DROP ? SBG_AS_CREATURE : 0;
        sbg_entity* const e = sbg_entity_create(&d);
        CHECK(e != nullptr);
        all[who] = e;
        return e;
    }
    void drop(int64_t who) {
        sbg_entity_drop(all.at(who));
        all.erase(who);
    }
};

std::vector<int64_t> in(const sbg_entities* list, bool coming = false) {
    std::vector<int64_t> out(64);
    const int32_t n = sbg_entities_all(list, coming ? 1 : 0, out.data(), 64);
    out.resize(n < 0 ? 0 : static_cast<size_t>(n));
    return out;
}
using Who = std::vector<int64_t>;

// Host, place and list, in the order they come and go in a game.
struct Zoo {
    Host host;
    Place place;
    List list;

    explicit Zoo(int32_t flags = 0, const sbg_world* world = nullptr) {
        const sbg_place_host around = host.around();
        place.reset(sbg_place_create(world, flags, &around));
        host.place = place.get();
        list.reset(sbg_entities_create(place.get(), &host.of_list));
        host.list = list.get();
        CHECK(place != nullptr && list != nullptr);
    }
    sbg_entity* add(int64_t who, double x = 0, double y = 64, double z = 0) {
        sbg_entity* const e = host.make(who, x, y, z);
        CHECK(sbg_entities_add(list.get(), e) == SBG_OK);
        return e;
    }
    int32_t tick() { return sbg_entities_tick(list.get(), 0.05f); }
};

// The maker, the list and the place let go in every order, with one that is coming, one that is in, one that leaves and one that was never added. A
// garbage collector has no order at all.
void lifetimes() {
    enum { MAKER, LIST, PLACE, WORLD_OF_THINGS };
    std::vector<int> order(WORLD_OF_THINGS);
    std::iota(order.begin(), order.end(), 0);
    do {
        Host host;
        const sbg_place_host around = host.around();
        Place place(sbg_place_create(nullptr, 0, &around));
        host.place = place.get();
        List list(sbg_entities_create(place.get(), &host.of_list));
        for (int64_t who = 1; who <= 4; ++who) host.make(who, static_cast<double>(who) * 5);
        sbg_entities_add(list.get(), host.all[1]);
        sbg_entities_add(list.get(), host.all[2]);
        CHECK(sbg_entities_tick(list.get(), 0.05f) == SBG_OK);
        sbg_entities_add(list.get(), host.all[3]);
        sbg_entities_remove(list.get(), host.all[2]);
        CHECK(sbg_entities_state(list.get(), host.all[1]) == SBG_ENTITY_IN && sbg_entities_state(list.get(), host.all[2]) == SBG_ENTITY_LEAVING);
        CHECK(sbg_entities_state(list.get(), host.all[3]) == SBG_ENTITY_COMING && sbg_entities_state(list.get(), host.all[4]) == SBG_ENTITY_OUT);
        for (const int what : order) {
            if (what == PLACE) place.reset();
            if (what == LIST) {
                list.reset();
                for (const auto& [who, e] : host.all) CHECK(sbg_entity_values(e)->handle == 0);
            }
            if (what == MAKER) {
                for (const auto& [who, e] : host.all) sbg_entity_drop(e);
                host.all.clear();
            }
        }
    } while (std::next_permutation(order.begin(), order.end()));

    // Its maker let go of it: the list keeps it, and its values, until it leaves.
    Zoo zoo;
    zoo.add(1);
    sbg_entity* const second = zoo.add(2, 9);
    CHECK(zoo.tick() == SBG_OK);
    zoo.host.functions.update = [](void*, int64_t, float) { return int32_t{SBG_LIVED}; };
    zoo.host.drop(1);
    CHECK(zoo.tick() == SBG_OK && in(zoo.list.get()) == (Who{1, 2}));
    CHECK(sbg_entities_remove(zoo.list.get(), second) == SBG_OK && zoo.tick() == SBG_OK && in(zoo.list.get()) == Who{1});
    CHECK(sbg_entity_values(second)->handle == 0 && sbg_entity_values(second)->alive == 1);

    // From one list that is gone into another.
    List other(sbg_entities_create(zoo.place.get(), &zoo.host.of_list));
    sbg_entity* const third = zoo.add(3, 20);
    zoo.list.reset();
    CHECK(sbg_entities_state(other.get(), third) == SBG_ENTITY_OUT && sbg_entities_add(other.get(), third) == SBG_OK);
    CHECK(sbg_entities_tick(other.get(), 0.05f) == SBG_OK && in(other.get()) == Who{3});
}

void refused() {
    CHECK(sbg_entity_create(nullptr) == nullptr && sbg_entities_create(nullptr, nullptr) == nullptr && sbg_place_create(nullptr, 0, nullptr) == nullptr);
    sbg_entity_drop(nullptr);
    sbg_entities_destroy(nullptr);
    sbg_place_destroy(nullptr);
    CHECK(sbg_entity_values(nullptr) == nullptr && sbg_living_update(nullptr, 1) == SBG_ERROR && sbg_entities_tick(nullptr, 1) == SBG_ERROR);
    CHECK(sbg_entity_type_get(-1) == nullptr && sbg_entity_type_get(SBG_ENTITY_TYPES) == nullptr);
    Zoo zoo;
    sbg_entity* const e = zoo.add(1);
    sbg_blow blow{};
    blow.damage_type = SBG_DAMAGE_TYPES;
    CHECK(sbg_living_hit(e, &blow) == SBG_ERROR && sbg_living_hit(e, nullptr) == SBG_ERROR);
    CHECK(sbg_living_affect(e, SBG_EFFECTS, 1, 1, -1) == SBG_ERROR && sbg_living_affect(e, -1, 1, 1, -1) == SBG_ERROR && sbg_living_effects(e) == 0);
    sbg_entity_values(e)->type = SBG_ENTITY_TYPES;
    blow.damage_type = 0;
    CHECK(sbg_living_hit(e, &blow) == SBG_ERROR && sbg_entity_values(e)->health > 0);
    sbg_entity_values(e)->type = SBG_COW;
    CHECK(zoo.tick() == SBG_OK);
}

// No host of a tick is asked with the list locked: another thread gets its answer at once.
bool free_for_others(sbg_entities* list) {
    auto asked = std::async(std::launch::async, [list] { return sbg_entities_find(list, -1, 0, 0, 0, 0, -1, nullptr, 0); });
    return asked.wait_for(std::chrono::seconds(5)) == std::future_status::ready && asked.get() >= 0;
}

void hosts_that_fail() {
    for (const std::string what : {"update", "slow", "think", "died", "struck", "hurt", "credit", "played", "joined", "left", "moved"}) {
        Zoo zoo(SBG_PLACE_SCENE);
        sbg_entity* const a = zoo.add(1);
        zoo.add(2, 9);
        if (what != "joined") CHECK(zoo.tick() == SBG_OK);
        if (what == "died" || what == "left" || what == "credit" || what == "struck" || what == "hurt") {
            sbg_entity_values(a)->health = 1;
            CHECK(sbg_living_affect(a, SBG_EFFECT_BURNING, 5, 50, 3) == SBG_OK);  // a second of that is too much
        }
        zoo.host.fails = what;
        zoo.host.then[what] = [&](int64_t) { CHECK(free_for_others(zoo.list.get())); };
        int32_t failed = 0;
        for (int i = 0; i < 30; ++i) failed += zoo.tick() == SBG_ERROR ? 1 : 0;
        CHECK(failed == 1 && zoo.host.fails.empty());  // that tick only
        CHECK(free_for_others(zoo.list.get()));
        const bool dies = zoo.host.count("died") > 0;
        CHECK(in(zoo.list.get()) == (dies ? Who{2} : Who{1, 2}));
        CHECK(sbg_entity_values(zoo.host.all[2])->alive == 1);
        zoo.host.heard.clear();
        CHECK(zoo.tick() == SBG_OK && zoo.host.count("think") == (dies ? 1 : 2));
        if (failed != 1) std::fprintf(stderr, "  with %s: %d\n", what.c_str(), failed);
    }
    {  // where it is only shown
        Zoo zoo(SBG_PLACE_SHOWN);
        sbg_entity_values(zoo.add(1))->shadow = 1;
        zoo.add(2, 9);
        CHECK(zoo.tick() == SBG_OK && zoo.host.count("shown") == 1 && zoo.host.count("stepped") == 1);
        for (const char* what : {"shown", "stepped"}) {
            zoo.host.fails = what;
            CHECK(zoo.tick() == SBG_ERROR && zoo.tick() == SBG_OK);
        }
        sbg_entity* const e = zoo.host.all[1];
        sbg_blow blow{};
        const float health = sbg_entity_values(e)->health;
        zoo.host.fails = "send_hit";
        CHECK(sbg_living_hit(e, &blow) == SBG_ERROR && sbg_living_hit(e, &blow) == 1);
        zoo.host.fails = "send_push";
        CHECK(sbg_living_push(e, 1, 0, 0, 1, 1) == SBG_ERROR && sbg_living_push(e, 1, 0, 0, 1, 1) == SBG_OK);
        zoo.host.fails = "send_effect";
        zoo.host.now = 1;
        CHECK(sbg_living_affect(e, SBG_EFFECT_ROOT, 1, 1, -1) == SBG_ERROR);
        zoo.host.now += 600'000'000;
        CHECK(sbg_living_affect(e, SBG_EFFECT_ROOT, 1, 1, -1) == SBG_OK && sbg_living_affect(e, SBG_EFFECT_ROOT, 1, 1, -1) == SBG_OK);
        CHECK(zoo.host.count("send_effect") == 2);  // the third time so soon is not sent
        const auto sent = [&](int64_t later, int32_t effect, float seconds, float strength) {
            const int32_t before = zoo.host.count("send_effect");
            zoo.host.now += later;
            CHECK(sbg_living_affect(e, effect, seconds, strength, -1) == SBG_OK);
            return zoo.host.count("send_effect") - before == 1;
        };
        CHECK(sent(1, SBG_EFFECT_ROOT, 2, 1) && !sent(1, SBG_EFFECT_ROOT, 2, 1) && !sent(1, SBG_EFFECT_ROOT, 1, 0.5f));  // longer is, the rest is not
        CHECK(sent(1, SBG_EFFECT_ROOT, 1, 3) && sent(1, SBG_EFFECT_ROOT, 1.5f, 3) && sent(1, SBG_EFFECT_BLEED, 1, 1));   // measured by what was sent last
        CHECK(!sent(499'999'998, SBG_EFFECT_ROOT, 1, 1) && sent(1, SBG_EFFECT_ROOT, 1, 1));
        CHECK(sbg_entity_values(e)->health == health && sbg_entity_values(e)->vx == 0 && sbg_living_effects(e) == 0);
        const double from[3] = {0, 64.2, -5}, way[3] = {0, 0, 1};
        zoo.host.fails = "aimed";
        CHECK(sbg_entities_cross(zoo.list.get(), from, way, 20, 0, nullptr, 0) == SBG_ERROR && free_for_others(zoo.list.get()));
        CHECK(sbg_entities_cross(zoo.list.get(), from, way, 20, 0, nullptr, 0) == 1);
    }
}

// Harm that lasts is credited to who put it on last. One that is nobody's keeps whose it was.
void who_is_credited() {
    Zoo zoo;
    sbg_entity* const e = zoo.add(1);
    sbg_entity_values(e)->health = sbg_entity_values(e)->max_health = 1000;
    const auto after = [&](int32_t effect, float strength, int32_t player) {
        CHECK(sbg_living_affect(e, effect, 60, strength, player) == SBG_OK);
        zoo.host.credited = -1;
        CHECK(sbg_living_update(e, 1) == SBG_OK);
        return zoo.host.credited;
    };
    CHECK(after(SBG_EFFECT_BLEED, 1, -1) == -1 && zoo.host.count("credit") == 0);
    CHECK(after(SBG_EFFECT_BLEED, 1, 7) == 7 && after(SBG_EFFECT_BLEED, 1, -1) == 7 && after(SBG_EFFECT_BLEED, 1, 9) == 9);
    CHECK(after(SBG_EFFECT_BURNING, 5, 4) == 4);  // of two at once, whose does more
    CHECK(after(SBG_EFFECT_BLEED, 20, 9) == 9);
}

void changes_in_the_middle() {
    Zoo zoo;
    for (int64_t who = 1; who <= 3; ++who) zoo.add(who, static_cast<double>(who) * 5);
    CHECK(zoo.tick() == SBG_OK);

    // The first takes itself and the third out, and calls a new one: all of them live this tick, and the new one from the next.
    zoo.host.heard.clear();
    zoo.host.then["update"] = [&](int64_t who) {
        if (who != 1) return;
        sbg_entities_remove(zoo.list.get(), zoo.host.all[1]);
        sbg_entities_remove(zoo.list.get(), zoo.host.all[3]);
        zoo.add(4, 30);
    };
    CHECK(zoo.tick() == SBG_OK && zoo.host.count("update") == 3 && in(zoo.list.get()) == Who{2} && in(zoo.list.get(), true) == (Who{2, 4}));
    zoo.host.then.clear();
    CHECK(zoo.host.count("left") == 2 && zoo.host.heard[zoo.host.heard.size() - 2] == "left1" && zoo.host.heard.back() == "left3");
    CHECK(zoo.tick() == SBG_OK && in(zoo.list.get()) == (Who{2, 4}));

    // Called and taken back at once: it never was there, and its host hears that it can let go of it.
    zoo.add(5, 40);
    zoo.host.heard.clear();
    CHECK(sbg_entities_remove(zoo.list.get(), zoo.host.all[5]) == SBG_OK && zoo.host.let_go == std::set<int64_t>{5});
    CHECK(sbg_entities_state(zoo.list.get(), zoo.host.all[5]) == SBG_ENTITY_OUT && zoo.tick() == SBG_OK && zoo.host.count("joined") + zoo.host.count("left") == 0);

    // Who leaves comes back while it is told that it left, and the one that leaves with it is taken out once more.
    zoo.host.let_go.clear();
    zoo.host.then["left"] = [&](int64_t who) {
        if (who == 2) CHECK(sbg_entities_add(zoo.list.get(), zoo.host.all[2]) == SBG_OK && sbg_entities_remove(zoo.list.get(), zoo.host.all[4]) == SBG_OK);
    };
    sbg_entities_remove(zoo.list.get(), zoo.host.all[2]);
    sbg_entity_values(zoo.host.all[4])->alive = 0;
    CHECK(zoo.tick() == SBG_OK && zoo.host.count("left") == 2 && zoo.host.let_go.empty());
    zoo.host.then.clear();
    CHECK(in(zoo.list.get(), true) == Who{2} && zoo.tick() == SBG_OK && in(zoo.list.get()) == Who{2});

    // One that joins is taken out by whoever hears of it, and the world ends in the middle of a tick.
    zoo.add(6, 50);
    zoo.host.then["joined"] = [&](int64_t who) { sbg_entities_remove(zoo.list.get(), zoo.host.all[who]); };
    CHECK(zoo.tick() == SBG_OK && in(zoo.list.get()) == Who{2});
    zoo.host.then.clear();
    zoo.add(7, 60);
    CHECK(zoo.tick() == SBG_OK);
    zoo.host.then["update"] = [&](int64_t who) {
        if (who != 2) return;
        zoo.add(8, 70);
        sbg_entity_values(zoo.host.all[7])->alive = 0;
        CHECK(sbg_entities_end(zoo.list.get()) == SBG_OK);
    };
    zoo.host.heard.clear();
    CHECK(zoo.tick() == SBG_OK && in(zoo.list.get(), true) == Who{2} && zoo.host.count("left") == 0 && zoo.host.let_go == (std::set<int64_t>{7, 8}));
}

// Others add, take out and ask while it ticks.
void threads() {
    Zoo zoo;
    zoo.host.functions.update = [](void*, int64_t, float) { return int32_t{SBG_LIVED_MOVED}; };
    zoo.host.of_list.joined = zoo.host.of_list.left = [](void*, int64_t) { return int32_t{SBG_OK}; };
    zoo.host.of_list.moved = [](void*, float) { return int32_t{SBG_OK}; };
    zoo.host.of_list.let_go = nullptr;
    zoo.list.reset(sbg_entities_create(zoo.place.get(), &zoo.host.of_list));
    for (int64_t who = 1; who <= 200; ++who) zoo.host.make(who, static_cast<double>(who) * 3);
    std::atomic<bool> over{false};
    std::atomic<int32_t> failures_there{0};
    const auto some = [&](int64_t first, int64_t last) {
        for (int round = 0; round < 40; ++round) {
            for (int64_t who = first; who <= last; ++who) {
                if (sbg_entities_add(zoo.list.get(), zoo.host.all.at(who)) == SBG_ERROR) failures_there++;
            }
            if (sbg_entities_all(zoo.list.get(), 1, nullptr, 0) < 0 || sbg_entities_find(zoo.list.get(), SBG_COW, 1, 0, 64, 0, 100, nullptr, 0) < 0) failures_there++;
            for (int64_t who = first; who <= last; who += 1 + round % 2) {
                if (sbg_entities_remove(zoo.list.get(), zoo.host.all.at(who)) == SBG_ERROR) failures_there++;
            }
        }
    };
    std::thread one([&] { some(1, 100); }), two([&] { some(101, 200); });
    std::thread ticks([&] {
        while (!over) failures_there += zoo.tick() == SBG_ERROR ? 1 : 0;
    });
    one.join();
    two.join();
    over = true;
    ticks.join();
    CHECK(failures_there == 0 && zoo.tick() == SBG_OK);
    for (const auto& [who, e] : zoo.host.all) sbg_entities_remove(zoo.list.get(), e);
    CHECK(zoo.tick() == SBG_OK && in(zoo.list.get(), true).empty());
}

void clips() {
    Zoo zoo;
    sbg_entity* const e = zoo.add(1);
    const sbg_entity_state* const s = sbg_entity_values(e);
    CHECK(s->clip == -1 && sbg_entity_clip_time(e) == 0);
    for (int i = 0; i < 4; ++i) CHECK(sbg_living_update(e, 0.25f) == SBG_OK);
    CHECK(sbg_entity_clip_time(e) == 1);  // one that repeats goes on
    sbg_entity_clip_set(e, 3, 1);
    CHECK(sbg_entity_clip_time(e) == 0);
    sbg_entity_values(e)->clip_state_time = 0.5f;
    sbg_entity_clip_set(e, 3, 1);
    CHECK(sbg_entity_clip_time(e) == 0.5f);  // the same again does not begin anew
    sbg_entity_clip_set(e, 3, 0);
    CHECK(sbg_entity_clip_time(e) == 1 && s->clip_state_time == 0.5f);
    sbg_entity_clip_set(e, 4, 0);
    CHECK(sbg_entity_clip_time(e) == 1 && s->clip_state_time == 0 && s->clip == 4);
    CHECK(zoo.tick() == SBG_OK && zoo.tick() == SBG_OK && sbg_entities_remove(zoo.list.get(), e) == SBG_OK && zoo.tick() == SBG_OK);
    CHECK(s->handle == 0 && s->clip == 4 && sbg_entity_clip_time(e) > 1.14f);  // in a world or out of it, it is the same clock
}

// A world of nothing but voxels: no block has rules.
struct Land {
    mas_registry* registry = mas_create();
    sbg_content* content = nullptr;
    sbg_states* states = sbg_states_create(nullptr, nullptr);
    cv_world* voxels = nullptr;
    sbg_world* world = nullptr;

    explicit Land(int32_t mode) {
        sbg_host files{};
        files.read = [](void*, const char*, sbg_bytes*) { return int32_t{0}; };
        files.list = [](void*, const char*, const char*, sbg_bytes*) { return int32_t{0}; };
        files.run = [](void*, const void*) {};
        content = sbg_content_create(registry, &files);
        const cv_world_desc v = {.min_y = SBG_MIN_Y, .max_y = SBG_MAX_Y, .surface = nullptr, .user = nullptr, .air_id = 0, .reserved0 = 0, .reserved1 = 0};
        voxels = ENGINE(cv_world_create)(&v);
        sbg_world_desc d{};
        d.content = content;
        d.states = states;
        d.voxels = voxels;
        d.min_y = SBG_MIN_Y;
        d.max_y = SBG_MAX_Y;
        d.mode = mode;
        d.host.nanos = [](void*) { return int64_t{0}; };
        d.host.cube = [](void*, int32_t, int64_t, int64_t, int64_t) {};
        d.host.mesh = [](void*, int32_t) {};
        d.host.block = [](void*, int64_t, int64_t, int64_t, int32_t, int32_t) {};
        d.host.state = [](void*, int64_t, int64_t, int64_t) {};
        d.host.happened = [](void*, int32_t, int64_t, int64_t, int64_t, int32_t) {};
        d.host.broken = [](void*, double, double, double, int32_t, const char*) {};
        d.host.physics = [](void*) -> void* { return nullptr; };
        world = sbg_world_create(&d);
        if (world == nullptr) std::fprintf(stderr, "%s\n", sbg_last_error());
        CHECK(world != nullptr);
    }
    Land(const Land&) = delete;
    Land& operator=(const Land&) = delete;
    ~Land() {
        sbg_world_destroy(world);
        ENGINE(cv_world_destroy)(voxels);
        sbg_states_destroy(states);
        sbg_content_destroy(content);
        mas_destroy(registry);
    }
    void cube(int64_t cx, int64_t cy, int64_t cz, uint16_t fill) const { CHECK(ENGINE(cv_cube_create)(voxels, cx, cy, cz, fill) == CV_OK); }
};

// Nobody lives where the world around is not known, and everybody goes on where it was when it is.
void frozen() {
    Land land(SBG_WORLD_SERVER);
    land.cube(0, 2, 0, 1);  // stone from 64 to 95, and known air over it
    Zoo zoo(0, land.world);
    sbg_entity* const inside = zoo.add(1, 16, 80, 16);
    sbg_entity* const over = zoo.add(2, 16, 300, 16);
    zoo.add(3, 31.5, 80, 16);     // its next step is out of the cube
    zoo.add(4, 31.5, 300, 16);    // ... also up there
    zoo.add(5, 100, 80, 100);
    sbg_entity* const low = zoo.add(6, 16, 64.3, 16);  // its feet stand in the cube under it
    zoo.add(7, std::numeric_limits<double>::infinity(), 80, 16);
    zoo.add(8, 16, -std::numeric_limits<double>::infinity(), 16);
    zoo.add(9, std::numeric_limits<double>::quiet_NaN(), 80, 16);
    sbg_entity* const shadow = zoo.add(10, 100, 80, 100);
    sbg_entity_values(shadow)->shadow = 1;
    CHECK(zoo.tick() == SBG_OK);
    zoo.host.heard.clear();
    CHECK(zoo.tick() == SBG_OK);
    for (int64_t who = 1; who <= 10; ++who) {
        if (who == 8) continue;
        const bool lives = who <= 2;  // who is nowhere (NaN) counts as at 0, which is at the edge
        CHECK(zoo.host.count("update" + std::to_string(who)) - (who == 1 ? zoo.host.count("update10") : 0) == (lives ? 1 : 0));
        CHECK(sbg_entities_awake(zoo.list.get(), zoo.host.all[who]) == (lives ? 1 : 0));
        CHECK((sbg_entity_values(zoo.host.all[who])->age > 0) == lives);
    }
    CHECK(sbg_entity_values(zoo.host.all[8])->alive == 0 && in(zoo.list.get()).size() == 9);  // under the world everything is known, and nobody stays
    CHECK(zoo.host.count("shown") == 1);  // a shadow is the server's to know
    land.cube(1, 2, 0, 1);
    land.cube(0, 1, 0, 1);
    CHECK(sbg_entities_awake(zoo.list.get(), zoo.host.all[3]) == 1 && sbg_entities_awake(zoo.list.get(), low) == 1);
    CHECK(ENGINE(cv_cube_remove)(land.voxels, 0, 2, 0) == CV_OK);
    const float age = sbg_entity_values(inside)->age;
    CHECK(zoo.tick() == SBG_OK && sbg_entity_values(inside)->age == age);
    CHECK(sbg_entity_values(over)->alive == 1 && in(zoo.list.get()).size() == 9);

    // A world that is closed knows nothing any more; asking goes on.
    sbg_world_close(land.world);
    zoo.host.heard.clear();
    CHECK(zoo.tick() == SBG_OK && zoo.host.count("update") == 0);
    CHECK(sbg_entities_cube(zoo.list.get(), SBG_COLUMN_READY, nullptr, 0, 0, 0) == SBG_OK && zoo.host.count("settle") == 0);

    Land whole(SBG_WORLD_DETACHED);  // without a stream there is nothing that is not known
    Zoo there(0, whole.world);
    there.add(1, 500, 80, 500);
    CHECK(there.tick() == SBG_OK && there.host.count("update") == 1);
}

Who of_cube(const Zoo& zoo, int64_t cx, int64_t cy, int64_t cz) {
    Who out(64);
    out.resize(static_cast<size_t>(std::max(0, sbg_entities_of_cube(zoo.list.get(), cx, cy, cz, out.data(), 64))));
    return out;
}

void with_their_cubes() {
    Land land(SBG_WORLD_DETACHED);
    land.cube(0, 2, 0, 1);
    land.cube(0, 5, 0, 1);
    Zoo zoo(0, land.world);
    zoo.host.moves_itself = 1;
    const auto chicken = [&](int64_t who, double x, double y, double z) {
        sbg_entity* const e = zoo.host.make(who, x, y, z, SBG_CHICKEN);
        CHECK(sbg_entities_add(zoo.list.get(), e) == SBG_OK);
        return e;
    };
    chicken(1, 5, 70, 5);
    chicken(2, 31.99, 95.9, 0);
    chicken(3, 5, 100, 5);    // over the lower cube, under the other
    chicken(4, 5, 600, 5);    // over both
    chicken(5, 5, 5000, 5);   // over the top of the world
    chicken(6, 5, 63.9, 5);   // under both
    chicken(7, 32, 70, 5);    // in another column
    chicken(8, -0.001, 70, 5);
    CHECK(of_cube(zoo, 0, 2, 0) == (Who{1, 2, 3}) && of_cube(zoo, 0, 5, 0) == (Who{4, 5}));
    CHECK(of_cube(zoo, 0, 1, 0).empty() && of_cube(zoo, 0, 19, 0).empty() && of_cube(zoo, 1, 2, 0).empty() && of_cube(zoo, -1, 2, 0).empty());
    CHECK(zoo.tick() == SBG_OK && of_cube(zoo, 0, 2, 0) == (Who{1, 2, 3}));

    // Saved, gone and back. Shadows, players' figures and the dead are not saved; who was still coming is let go of.
    sbg_entity_values(chicken(9, 6, 70, 6))->shadow = 1;
    CHECK(zoo.tick() == SBG_OK);
    chicken(10, 7, 70, 7);
    sbg_entity_values(zoo.host.all[1])->alive = 0;
    sbg_entity_values(zoo.host.all[2])->vy = 0.25f;
    const OwnCube cube(sbg_cube_create(0, 2, 0));
    zoo.host.fails = "keep";
    CHECK(sbg_entities_cube(zoo.list.get(), SBG_CUBE_SAVING, cube.get(), 0, 2, 0) == SBG_ERROR && sbg_cube_section(cube.get(), "entities", nullptr, 0) == SBG_NONE);
    zoo.host.heard.clear();
    CHECK(sbg_entities_cube(zoo.list.get(), SBG_CUBE_SAVING, cube.get(), 0, 2, 0) == SBG_OK && zoo.host.count("keep") == 3);
    CHECK(sbg_cube_section(cube.get(), "entities", nullptr, 0) > 0);
    zoo.host.let_go.clear();
    CHECK(sbg_entities_cube(zoo.list.get(), SBG_CUBE_PENDING, cube.get(), 0, 2, 0) == SBG_OK && zoo.host.let_go == std::set<int64_t>{10});
    CHECK(zoo.tick() == SBG_OK && in(zoo.list.get(), true) == (Who{4, 5, 6, 7, 8, 9}));
    zoo.host.fails = "restore";
    CHECK(sbg_entities_cube(zoo.list.get(), SBG_CUBE_INSTALLED, cube.get(), 0, 2, 0) == SBG_ERROR && in(zoo.list.get(), true).size() == 6);
    CHECK(sbg_entities_cube(zoo.list.get(), SBG_CUBE_STAYS, cube.get(), 0, 2, 0) == SBG_OK);
    const Who back = of_cube(zoo, 0, 2, 0);
    CHECK(back.size() == 4 && back[0] == 9);
    if (back.size() == 4) {
        const sbg_entity_state* const s = sbg_entity_values(zoo.host.all[back[1]]);
        CHECK(s->x == 31.99 && s->y == 95.9 && s->vy == 0.25f && s->type == SBG_CHICKEN && s->handle != 0);
    }

    // What cannot be read goes, and the cube stays.
    CHECK(sbg_cube_section_set(cube.get(), "entities", "\0\0\0\11x", 5) == SBG_OK);
    CHECK(sbg_entities_cube(zoo.list.get(), SBG_CUBE_INSTALLED, cube.get(), 0, 2, 0) == SBG_OK && sbg_cube_section(cube.get(), "entities", nullptr, 0) == SBG_NONE);

    // By place alone, for a client: also in a cube that is not there.
    CHECK(zoo.tick() == SBG_OK && sbg_entities_clear_cube(zoo.list.get(), 1, 2, 0) == SBG_OK);
    CHECK(sbg_entities_state(zoo.list.get(), zoo.host.all[7]) == SBG_ENTITY_LEAVING && sbg_entities_state(zoo.list.get(), zoo.host.all[8]) == SBG_ENTITY_IN);

    // The first animals of a column come once, however it goes.
    zoo.host.fails = "settle";
    CHECK(sbg_entities_cube(zoo.list.get(), SBG_COLUMN_READY, nullptr, 0, 0, 0) == SBG_ERROR);
    CHECK(sbg_entities_cube(zoo.list.get(), SBG_COLUMN_READY, nullptr, 0, 0, 0) == SBG_OK && sbg_entities_cube(zoo.list.get(), SBG_COLUMN_READY, nullptr, 0, 0, 0) == SBG_OK);
    CHECK(zoo.host.count("settle") == 2);
}

// A floor at 64: one falls on it, walks into another, and two in one place are parted.
// What is no number is one creature's trouble, and not everybody's.
void no_numbers() {
    Zoo zoo;
    sbg_entity *a = zoo.add(1), *b = zoo.add(2, 50);
    zoo.add(3, 100);
    CHECK(zoo.tick() == SBG_OK);
    zoo.host.heard.clear();
    sbg_entity_values(a)->vx = std::numeric_limits<float>::quiet_NaN();
    sbg_entity_values(b)->y = std::numeric_limits<double>::infinity();
    CHECK(zoo.tick() == SBG_OK && sbg_entity_values(a)->vx == 0 && sbg_entity_values(a)->alive == 1 && sbg_entity_values(b)->alive == 0);
    CHECK(zoo.host.count("update3") == 1);
    CHECK(zoo.tick() == SBG_OK && in(zoo.list.get()) == Who({1, 3}));
}

void bodies() {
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
    {
        Zoo zoo;
        zoo.host.physics = physics;
        sbg_entity* const a = zoo.add(1, 0.5, 66, 0.5);
        sbg_entity* const b = zoo.add(2, 0.5, 66, 0.5);
        for (int i = 0; i < 40; ++i) CHECK(zoo.tick() == SBG_OK);
        const sbg_entity_state &s = *sbg_entity_values(a), &t = *sbg_entity_values(b);
        CHECK(s.on_ground == 1 && std::abs(s.y - s.leg_height - 64) < 1e-3 && sbg_entity_touches(a, b) == 0 && (s.x != t.x || s.z != t.z));
        CHECK(sbg_entity_blocked(a, 0, 63, 0) == 1 && sbg_entity_blocked(a, 0, 65, 0) == 0);
        int32_t blocked[2] = {7, 7};
        sbg_entity_values(a)->vy = -5;
        CHECK(sbg_entity_fly(a, 0.05f, blocked) == SBG_OK && blocked[0] == 0 && blocked[1] == 1);
    }
    ENGINE(cp_world_destroy)(physics);
}

}  // namespace

int main(int, char** argv) {
    engine = engine_at(argv[1]);
    if (sbg_engine(engine) != SBG_OK) {
        std::fprintf(stderr, "%s\n", sbg_last_error());
        return 1;
    }
    lifetimes();
    refused();
    hosts_that_fail();
    who_is_credited();
    changes_in_the_middle();
    threads();
    clips();
    frozen();
    with_their_cubes();
    no_numbers();
    bodies();
    return report();
}
