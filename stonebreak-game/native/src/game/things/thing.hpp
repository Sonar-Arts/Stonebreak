// What all things have in common: who and what is around them, and the damage they do.
#pragma once

#include "game/handle.hpp"
#include "game/inventory.hpp"
#include "game/items.hpp"
#include "game/living/entities.hpp"
#include "game/vec.hpp"
#include "stonebreak/things.h"

#include <functional>
#include <optional>
#include <vector>

namespace stonebreak::things {

using living::asked;
using living::Entities;
using living::Entity;
using living::Ref;

// Those a thing can meet: the list of its world, or some that were named.
class Others {
public:
    Others() = default;
    explicit Others(const sbg_around& a);

    // False: there is nobody to ask.
    explicit operator bool() const { return all_ != nullptr || named_; }

    void each(const std::function<bool(Entity&)>& visit) const;  // in the order they came, the dead too; until it answers false
    std::vector<Ref> creatures() const;                          // alive, but for named ones
    struct Crossing {
        Ref entity;
        float at;  // 0 .. 1
    };
    // Those whose models, grown by `margin`, are between two places; the nearest first.
    std::vector<Crossing> between(const Vec3d& from, const Vec3d& to, float margin) const;
    // Those whose models are within a distance of a place.
    std::vector<sbg_in_area> within(const Vec3d& p, float radius) const;
    std::vector<Ref> orbs(const Vec3d& p, double within) const;

private:
    Entities* all_ = nullptr;
    bool named_ = false;
    std::vector<Ref> some_;
};

struct Around : sbg_around {
    Others others;
};

struct Hit {
    sbg_hit roll;
    bool saved = false;
    int32_t source = SBG_BY_UNKNOWN;
    int32_t weapon = SBG_BLOW_NO_WEAPON;
};
// What it cost; 0 when that one was safe.
float deal(const sbg_thing_host& host, int32_t owner, Entity& victim, const Hit& hit, bool here);

bool shoot_orb(const Others& others, const Vec3d& from, const Vec3d& to, float margin, int32_t shooter);

class Thing : public sbg_entity {
public:
    Thing(const sbg_entity_desc& desc, const sbg_thing_host& host, const Content* content) : sbg_entity(desc), things_(host), content_(content) {}

    // None of them is saved, but drops.
    bool keep(saves::EntityRecord&) override { return false; }

protected:
    const sbg_thing_host& things() const { return things_; }
    const Content& content() const;

    Around around() const;
    void showed(int32_t what, float seconds) const;
    bool drawn() const { return !in_world() || place().shown() || place().scene(); }  // by itself, where it is simulated
    bool in_world() const { return place().world() != nullptr || place().has_physics(); }

    int32_t block(const Vec3d& p) const { return block(java::floor_long(p.x), java::floor_long(p.y), java::floor_long(p.z)); }
    int32_t block(int64_t x, int64_t y, int64_t z) const;  // SBG_NONE: nothing, not even air
    bool solid(const Vec3d& p) const;
    bool water(int64_t x, int64_t y, int64_t z) const;
    bool stops_shots(int32_t block) const { return block != SBG_NONE && block != 0 && (content().rules(block) & SBG_PASSES_SHOTS) == 0; }

    sbg_random chance();  // its own
    sbg_hit attack(const sbg_dice& dice);

    void rest() { s.vx = s.vy = s.vz = 0; }
    void size(float width, float height, float length) {
        s.width = width;
        s.height = height;
        s.length = length;
    }
    void scale(float x, float y, float z) {
        s.scale_x = x;
        s.scale_y = y;
        s.scale_z = z;
    }

private:
    const sbg_thing_host& things_;
    const Content* const content_;
};

// What a drop consists of now; an item with its state, a block without one. Nothing for an entity that is no drop.
std::optional<ItemStack> drop_stack(const Entity& e);

// The numbers of a java.util.Random, from a generator that gives one int at a time.
double next_double(const sbg_random& random);

inline Vec3f floats(const float v[3]) { return {v[0], v[1], v[2]}; }
inline Vec3d doubles(const double v[3]) { return {v[0], v[1], v[2]}; }
inline void give(const Vec3d& v, double out[3]) {
    out[0] = v.x;
    out[1] = v.y;
    out[2] = v.z;
}
inline void give(const Vec3f& v, float out[3]) {
    out[0] = v.x;
    out[1] = v.y;
    out[2] = v.z;
}
inline Vec3d along(const Vec3d& p, double a, const Vec3f& way) { return p + static_cast<Vec3d>(way) * a; }

using Solid = std::function<bool(const Vec3d&)>;
void crawl(Vec3d& at, double seconds, const Vec3d& eye, const Vec3f& look, float speed, float sink, const Solid& solid);

// On a spring beside somebody's view.
class Follow {
public:
    explicit Follow(const Vec3d& at) : at_(at) {}
    const Vec3d& at() const { return at_; }
    void step(float seconds, const Vec3d& eye, const Vec3f& look, const Solid& solid);
    Vec3d spot(const Vec3d& eye, const Vec3f& look, const Solid& solid);

private:
    Vec3d at_, speed_, eye_speed_, last_eye_, right_{1, 0, 0};
    bool has_eye_ = false;
};

}  // namespace stonebreak::things
