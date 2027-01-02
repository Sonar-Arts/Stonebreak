// Real entities for tests of the server's parts: a level whose drops, shots, bobbers and boats are entities of its list, creatures that do nothing, and
// what a client makes of all it is told of them.
#pragma once

#include "server_fakes.hpp"

#include "game/java_math.hpp"
#include "game/living/entities.hpp"
#include "game/server/replicas.hpp"
#include "stonebreak/things.h"
#include "stonebreak/vehicles.h"

#include <array>
#include <string>
#include <vector>

namespace beings {

using namespace stonebreak;
using living::Entity;
using living::Ref;

// Where whoever is in the claws of a captor hangs.
inline Vec3d& grip() {
    static Vec3d at{0, 66, 0};
    return at;
}

inline const sbg_entity_host& still() {
    static const sbg_entity_host host = [] {
        sbg_entity_host h{};
        h.update = [](void*, int64_t, float) { return int32_t{SBG_LIVED_MOVED}; };
        h.slow = [](void*, int64_t, float) { return int32_t{SBG_OK}; };
        h.think = h.slow;
        h.died = [](void*, int64_t) { return int32_t{SBG_OK}; };
        h.struck = [](void*, int64_t, const sbg_blow*) { return int32_t{SBG_OK}; };
        h.hurt = h.struck;
        h.credit = [](void*, int64_t, int32_t, float, int32_t, int32_t) { return int32_t{SBG_OK}; };
        h.keep = [](void*, int64_t, sbg_kept*) { return int32_t{SBG_NONE}; };
        h.seat = [](void*, int64_t, int32_t, sbg_seat* out) {
            *out = {grip().x, grip().y, grip().z, 0, 0};
            return int32_t{SBG_OK};
        };
        return h;
    }();
    return host;
}

inline const sbg_thing_host& alone() {
    static const sbg_thing_host host = [] {
        sbg_thing_host h{};
        h.take = [](void*, int64_t, int32_t) { return int32_t{0}; };
        h.sees = [](void*, int64_t, double*, float*) { return int32_t{SBG_SEES_NOTHING}; };
        return h;
    }();
    return host;
}

// The one that was made, which nobody else holds.
inline Ref own(sbg_entity* made) {
    if (made == nullptr) fakes::give_up("an entity");
    Ref out(made);
    sbg_entity_drop(made);
    return out;
}

class Level : public fakes::Level {
public:
    using fakes::Level::Level;

    std::vector<Ref> made;         // by the functions below, in order
    bool land = true;              // false: a boat finds none

    sbg_entity_desc desc(int32_t type, const Vec3d& at, int32_t as = 0) {
        return {&still(), static_cast<sbg_place*>(&place()), ++last_, 42, at.x, at.y, at.z, type, as};
    }
    Ref creature(int32_t type, const Vec3d& at) {
        const sbg_entity_desc d = desc(type, at, SBG_AS_CREATURE);
        return put(sbg_entity_create(&d));
    }
    // Something that carries players off.
    Ref captor(const Vec3d& at) {
        const Ref e = creature(SBG_DIRE_VULTURE, at);
        if (sbg_vehicle_make(static_cast<sbg_entity*>(e.get()), 1, 1) != SBG_OK) fakes::give_up("a captor");
        return e;
    }

    Ref drop(const Vec3d& at, const ItemStack& s, const std::optional<Vec3f>& way) override {
        fakes::Level::drop(at, s, way);
        const sbg_entity_desc d = desc(content().block(s.item) != nullptr ? SBG_BLOCK_DROP : SBG_ITEM_DROP, at);
        const sbg_stack stack{s.item, s.count, s.state ? s.state->c_str() : nullptr};
        const Ref e = put(sbg_drop_create(&d, &alone(), &handle(), &stack));
        if (way) {
            e->s.vx = way->x;
            e->s.vy = way->y;
            e->s.vz = way->z;
        }
        return e;
    }
    Ref arrow(const Vec3d& at, const Vec3f& way, int32_t player) override {
        const sbg_entity_desc d = desc(SBG_ARROW, at);
        const float v[3] = {way.x, way.y, way.z};
        return put(sbg_arrow_create(&d, &alone(), v), player);
    }
    Ref fire_bolt(const Vec3d& at, const Vec3f& way, int32_t player, const std::vector<float>&) override {
        const sbg_entity_desc d = desc(SBG_FIRE_BOLT, at);
        sbg_bolt_desc b{};
        b.direction[0] = way.x;
        b.direction[1] = way.y;
        b.direction[2] = way.z;
        b.speed = 20;
        b.seconds = 3;
        b.dice = {0, 1, 4};
        return put(sbg_bolt_create(&d, &alone(), &handle(), &b), player);
    }
    Ref bobber(const Vec3d& at, const Vec3f& way, int32_t player) override {
        const sbg_entity_desc d = desc(SBG_BOBBER, at);
        const float v[3] = {way.x, way.y, way.z};
        return put(sbg_bobber_create(&d, &alone(), &handle(), v), player);
    }
    Ref dinghy(const Vec3d& at, float yaw) override {
        if (!land) return {};
        const sbg_entity_desc d = desc(SBG_DINGHY, at);
        return put(sbg_boat_create(&d, yaw));
    }
    Ref orb(const Vec3d& at, int32_t player) {
        const sbg_entity_desc d = desc(SBG_LIGHT_ORB, at);
        return put(sbg_orb_create(&d, &alone(), &handle(), 30), player);
    }

private:
    Ref put(sbg_entity* e, int32_t player = -1) {
        Ref out = own(e);
        out->s.owner = player;
        entities().add(*out);
        made.push_back(out);
        return out;
    }

    int64_t last_ = 0;
};

// What one client was told of entities since it connected.
struct Event {
    enum Kind { SPAWN, DESPAWN, MOVE, ABSOLUTE, NUMBER, TEXT } kind;
    int32_t id;
    int32_t field = 0;
    int64_t number = 0;
    std::string text = {};
};

class Viewer final : public mason::host::ReplicationListener {
public:
    explicit Viewer(fakes::Client& client) : client_(client), copies_(server::replicas::schema()) {}

    const std::vector<Event>& events() {
        for (const auto& p : client_.take<mason::host::ReplicationPacket>()) CHECK(copies_.receive(p, *this));
        return events_;
    }
    int64_t count(Event::Kind kind, int32_t id) {
        int64_t n = 0;
        for (const Event& e : events()) n += e.kind == kind && e.id == id ? 1 : 0;
        return n;
    }

    bool ready() override { return true; }
    bool spawned(int32_t id, int32_t type, double, double, double, float, const std::string& data) override {
        events_.push_back({Event::SPAWN, id, 0, type, data});
        return true;
    }
    void despawned(int32_t id) override { events_.push_back({Event::DESPAWN, id}); }
    void moved(int32_t id, double, double, double, float, bool absolute) override { events_.push_back({absolute ? Event::ABSOLUTE : Event::MOVE, id}); }
    void integer(int32_t id, int32_t field, int64_t value) override { events_.push_back({Event::NUMBER, id, field, value}); }
    void text(int32_t id, int32_t field, const std::string& value) override { events_.push_back({Event::TEXT, id, field, 0, value}); }

private:
    fakes::Client& client_;
    mason::host::ReplicationClient copies_;
    std::vector<Event> events_;
};

}  // namespace beings
