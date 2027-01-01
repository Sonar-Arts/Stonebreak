// What is there for a while and works on whoever is in it: a spell's area, caltrops; and how an area goes where somebody looks.
#include "game/things/thing.hpp"

#include "game/java_math.hpp"

#include <algorithm>
#include <cmath>

namespace stonebreak::things {

namespace {

constexpr double kHover = SBG_CRAWL_HOVER;
constexpr double kLooksFar = 48.0;  // past this an area only heads that way
constexpr double kLookStep = 0.25;
constexpr double kArrived = 0.05;

void sink(double seconds, Vec3d& at, float speed, const Solid& solid) {
    const double y = at.y - speed * seconds;
    for (double top = std::floor(at.y); top > y - 1; --top) {
        if (solid({at.x, top - 0.5, at.z})) {
            at.y = std::max(y, top + kHover);
            return;
        }
    }
    at.y = y;
}

// Along the ground, up a block and down a few. False, and nothing moved, where it cannot.
bool slide(Vec3d& at, double dx, double dz, const Solid& solid) {
    if (dx == 0 && dz == 0) return false;
    const double x = at.x + dx, z = at.z + dz;
    const double feet = std::floor(at.y);
    double ground = feet + 1;
    if (solid({x, feet + 0.5, z})) {
        if (solid({x, feet + 1.5, z})) return false;  // a wall
    } else {
        int down = 0;
        while (down <= SBG_CRAWL_DROP && !solid({x, feet - down - 0.5, z})) ++down;
        if (down > SBG_CRAWL_DROP) return false;  // a ledge
        ground = feet - down;
    }
    at = {x, ground + kHover, z};
    return true;
}

Vec3d looked_at(const Vec3d& eye, const Vec3f& look, const Solid& solid) {
    Vec3d p = eye;
    const Vec3d step = static_cast<Vec3d>(look) * kLookStep;
    for (double d = 0; d < kLooksFar; d += kLookStep) {
        p = p + step;
        if (solid(p)) break;
    }
    return p;
}

}  // namespace

void crawl(Vec3d& at, double seconds, const Vec3d& eye, const Vec3f& look, float speed, float sinks, const Solid& solid) {
    if (!(seconds > 0) || !std::isfinite(seconds)) return;
    if (!solid({at.x, at.y - 2 * kHover, at.z})) {
        sink(seconds, at, sinks, solid);
        return;
    }
    const Vec3d to = looked_at(eye, look, solid) - at;
    const double distance = java::hypot(to.x, to.z);
    if (distance < kArrived) return;
    const double move = std::min(speed * seconds, distance) / distance;
    const double dx = to.x * move, dz = to.z * move;
    if (!slide(at, dx, dz, solid) && !slide(at, dx, 0, solid)) slide(at, 0, dz, solid);
}

namespace {

constexpr float kFlash = 0.35f;  // one that does not last is seen for so long

class Zone final : public Thing {
public:
    Zone(const sbg_entity_desc& desc, const sbg_thing_host& host, const Content& content, const sbg_zone_desc& zone) : Thing(desc, host, &content), is_(zone) {
        size(0.4f, 0.4f, 0.4f);
        scale(zone.radius * 2.0f, 0.15f, zone.radius * 2.0f);
    }

    int32_t tick(float seconds) override {
        live(seconds);
        return SBG_LIVED_MOVED;
    }

private:
    void live(float seconds) {
        s.age += seconds;
        rest();
        s.on_ground = 1;
        const Around a = around();
        if (!struck_) {
            struck_ = true;
            if (is_.arrives != 0) strike(a, SBG_STRIKE_ARRIVAL);
        }
        if (!let_go_) {
            let_go_ = !held(seconds);
        } else {
            since_ += seconds;
        }
        if (let_go_ && since_ >= (is_.held != 0 ? is_.lingers : java::max(is_.lingers, kFlash))) {
            s.alive = 0;
            asked(things().ended(things().user, who()));
            return;
        }
        if (is_.pulses == 0 || (let_go_ && since_ >= is_.lingers)) return;
        pulse_ += seconds;
        while (pulse_ >= is_.interval) {
            pulse_ -= is_.interval;
            strike(a, SBG_STRIKE_PULSE);
        }
    }

    void strike(const Around& a, int32_t what) {
        if (!a.others) return;
        const auto reached = a.others.within(at(), is_.radius);
        asked(things().pulsed(things().user, who(), what, reached.data(), static_cast<int32_t>(reached.size())));
    }

    bool held(float seconds) {
        if (is_.held == 0) return false;
        double eye[3];
        float look[3];
        const int32_t sees = asked(things().sees(things().user, who(), eye, look));
        if (sees == SBG_SEES_NOTHING || (sees != SBG_SEES_AND_HOLDS && s.age >= is_.held_least)) return false;
        Vec3d p = at();
        crawl(p, seconds, doubles(eye), floats(look), is_.crawl, is_.sink, [this](const Vec3d& q) { return solid(q); });
        put(p);
        return true;
    }

    const sbg_zone_desc is_;
    bool struck_ = false;
    bool let_go_ = false;
    float since_ = 0;
    float pulse_ = 0;
};

class Caltrops final : public Thing {
public:
    Caltrops(const sbg_entity_desc& desc, const sbg_thing_host& host, float seconds, float reach, float effect)
        : Thing(desc, host, nullptr), lasts_(seconds), reach_(reach), effect_(effect) {
        size(0.4f, 0.25f, 0.4f);
        scale(0.4f, 0.25f, 0.4f);
    }

    int32_t tick(float seconds) override {
        live(seconds);
        return SBG_LIVED_MOVED;
    }

private:
    void live(float seconds) {
        s.age += seconds;
        rest();
        s.on_ground = 1;
        if (s.age > lasts_) {
            s.alive = 0;
            return;
        }
        for (const Ref& e : around().others.creatures()) {
            if (!e->alive() || distance(e->at(), at()) > reach_) continue;
            e->affect(SBG_EFFECT_FLAT_FOOTED, effect_, 0, -1);
            s.alive = 0;
            return;
        }
    }

    const float lasts_, reach_, effect_;
};

}  // namespace
}  // namespace stonebreak::things

using namespace stonebreak;
using namespace stonebreak::things;
using abi::guard;
using abi::need;

sbg_entity* sbg_zone_create(const sbg_entity_desc* desc, const sbg_thing_host* host, sbg_content* content, const sbg_zone_desc* zone) {
    return guard(nullptr, [&]() -> sbg_entity* {
        const sbg_zone_desc& z = need(zone, "area");
        if (z.pulses != 0 && !(z.interval > 0)) throw Error("an area cannot pulse without time between");
        return new Zone(need(desc, "description"), need(host, "host of the thing"), need(content, "content").content, z);
    });
}
sbg_entity* sbg_caltrops_create(const sbg_entity_desc* desc, const sbg_thing_host* host, float seconds, float reach, float effect_seconds) {
    return guard(nullptr, [&]() -> sbg_entity* { return new Caltrops(need(desc, "description"), need(host, "host of the thing"), seconds, reach, effect_seconds); });
}

int32_t sbg_crawl(double at[3], double seconds, const double eye[3], const float look[3], float speed, float sink, sbg_solid_fn solid, void* user) {
    return guard(SBG_ERROR, [&] {
        Vec3d p = doubles(&need(at, "place"));
        if (solid == nullptr) throw Error("no ground to go on");
        crawl(p, seconds, doubles(&need(eye, "eye")), floats(&need(look, "look")), speed, sink, [&](const Vec3d& q) { return asked(solid(user, q.x, q.y, q.z)) != 0; });
        give(p, at);
        return SBG_OK;
    });
}
