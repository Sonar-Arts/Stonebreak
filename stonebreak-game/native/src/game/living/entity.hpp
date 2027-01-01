// One entity: its values, what harms it and what it suffers from (stonebreak/living.h says the rest).
#pragma once

#include "game/error.hpp"
#include "game/living/place.hpp"
#include "game/saves/records.hpp"
#include "game/vec.hpp"
#include "java_compat.hpp"
#include "stonebreak/items.h"
#include "stonebreak/living.h"

#include <atomic>
#include <memory>
#include <optional>
#include <string>
#include <utility>
#include <vector>

namespace stonebreak::vehicles {
class Seats;
}

namespace stonebreak::minds {
class Mind;
class Senses;
}  // namespace stonebreak::minds

namespace stonebreak::living {

class Entities;

float water_slows(float submersion);
float water_rise(float speed, float submersion, float seconds);

constexpr float kGravity = -40.0f;

// What a host was asked failed: whatever was going on ends there.
inline int32_t asked(int32_t answer) {
    if (answer == SBG_ERROR) throw Error("the host of an entity failed");
    return answer;
}

// What lasts on a creature.
struct Effect {
    int32_t type;
    float left;
    float strength;
    int32_t player;
    float since_harm = 0;  // burning, bleeding and rot do harm once a second
};

class Entity {
public:
    explicit Entity(const sbg_entity_desc& desc);
    Entity(const Entity&) = delete;
    Entity& operator=(const Entity&) = delete;

    sbg_entity_state s{};

    int64_t who() const { return who_; }
    bool creature() const { return creature_; }
    bool water_animal() const { return water_animal_; }
    const Place& place() const { return place_; }
    const sbg_entity_host& host() const { return host_; }
    const sbg_entity_type& type() const;
    bool alive() const { return s.alive != 0; }
    Vec3d at() const { return {s.x, s.y, s.z}; }
    void put(const Vec3d& p) {
        s.x = p.x;
        s.y = p.y;
        s.z = p.z;
    }

    // Its own java.util.Random.
    double next_double();
    float next_float();
    int32_t next_int(int32_t bound);

    // The way its model faces, along the ground.
    Vec3f front() const {
        const double turned = java::to_radians(static_cast<double>(s.yaw));
        return {static_cast<float>(-java::sin(turned)), 0.0f, static_cast<float>(-java::cos(turned))};
    }

    // Its maker lets go of it. Nobody sits in it any more then: the maker of a vehicle keeps it as long as he has the riders.
    void let_go();
    void hold() { refs_.fetch_add(1, std::memory_order_relaxed); }
    void drop() {
        if (refs_.fetch_sub(1, std::memory_order_acq_rel) == 1) delete this;
    }

    // ---- Its body (body.cpp)
    void slow(float seconds);
    void step(float seconds);
    void fly(float seconds, int32_t blocked[2]);
    void glide(float seconds);
    bool blocked(const Vec3d& p) const;
    void box(double out[6]) const;
    bool touches(const Entity& other) const;
    static void part(Entity& a, Entity& b);
    float measure_submersion() const;
    void make_room(const sbg_cells& cells);
    ce_body body(bool with_model) const;

    void set_clip(int32_t clip, bool once);
    float clip_time() const { return s.clip_once != 0 ? s.clip_state_time : s.clip_total_time; }

    // ---- Harm (harm.cpp)
    void wound(float amount);
    bool hit(sbg_blow& blow);
    void recoil();
    void push(const Vec3f& way, float across, float up);
    void jump();
    void swim_up();
    float jump_height() const { return s.jump_velocity * s.jump_velocity / (2.0f * -kGravity); }
    float stroke() const;
    float stroke_height() const { return stroke() * stroke() / (2.0f * -kGravity); }
    void bewilder(float seconds);
    bool bewildered() const { return bewildered_ > 0; }

    void live(float seconds);
    void think(float seconds);  // with its senses and its mind (minds/mind.cpp)

    // Its tick in a list; answers SBG_LIVED*. Its host's to do, but for the kinds that are C++ altogether (things/), which are made by functions of
    // their own and ask their host only what is a script's to say.
    virtual int32_t tick(float seconds);

    // ---- Its save (cubes.cpp)
    // Whether it is saved; then with what it keeps besides its values.
    virtual bool keep(saves::EntityRecord& to);
    // It was made again from a save: its values as they were.
    virtual void restored(const saves::EntityRecord& from);

    // ---- What lasts (effects.cpp)
    void affect(int32_t effect, float seconds, float strength, int32_t player);
    void cure(int32_t effect);
    bool has(int32_t effect) const;
    int32_t effect_bits() const;
    float strength(int32_t effect) const;
    void effects_pass(float seconds);
    float harm_factor(int32_t source) const;
    float speed_factor() const;
    bool stunned() const { return has(SBG_EFFECT_STUNNED); }
    bool rooted() const { return has(SBG_EFFECT_ROOT) || has(SBG_EFFECT_STUNNED); }

    std::string blobs;  // what scripts keep with it
    std::shared_ptr<minds::Senses> senses;  // what it notices players with, and what it thinks with; most have no senses
    std::shared_ptr<minds::Mind> mind;
    std::optional<Vec3d> attacker;
    std::optional<int64_t> victim;
    std::optional<std::pair<Vec3f, Vec3f>> model;  // the box of its model at rest

    Entities* in = nullptr;  // the list it is in; s.handle is its number there

    // ---- Who carries whom (vehicles/seats.cpp)
    std::unique_ptr<vehicles::Seats> seats;  // a vehicle has some
    Entity* carrier() const { return carrier_; }
    void sit(Entity* vehicle, int32_t seat);  // null or a seat below 0: it stands up
    bool figure() const { return s.type == SBG_REMOTE_PLAYER || s.type == SBG_ILLUSION_DECOY; }  // shaped like a player

protected:
    virtual ~Entity();

private:
    cp_body to_physics(const Origin& origin) const;
    void from_physics(const cp_body& body, const Origin& origin);
    bool fits(const sbg_cells& cells, const Vec3d& p) const;
    void noticed(int32_t source);
    float take_spellmark();
    bool sent_lately(int32_t effect, float seconds, float strength);
    int32_t next(int bits);

    struct Safe {  // for half a second from what hit it last
        int32_t source, weapon;
        float left;
    };
    struct Sent {
        int32_t effect;
        int64_t when;
        float seconds, strength;
    };

    const sbg_entity_host& host_;
    const Place& place_;
    const int64_t who_;
    const bool creature_;
    const bool water_animal_;
    std::atomic<int32_t> refs_{1};
    std::vector<Safe> safe_;
    std::vector<Effect> effects_;
    std::vector<Sent> sent_;
    float bewildered_ = 0;
    Entity* carrier_ = nullptr;  // held on to
};

// Holds on to one.
class Ref {
public:
    Ref() = default;
    explicit Ref(Entity* e) : e_(e) {
        if (e_ != nullptr) e_->hold();
    }
    Ref(const Ref& o) : Ref(o.e_) {}
    Ref(Ref&& o) noexcept : e_(std::exchange(o.e_, nullptr)) {}
    Ref& operator=(Ref o) noexcept {
        std::swap(e_, o.e_);
        return *this;
    }
    ~Ref() {
        if (e_ != nullptr) e_->drop();
    }
    Entity* get() const { return e_; }
    Entity* operator->() const { return e_; }
    Entity& operator*() const { return *e_; }
    explicit operator bool() const { return e_ != nullptr; }

private:
    Entity* e_ = nullptr;
};

}  // namespace stonebreak::living

// What a host fills.
struct sbg_kept {
    stonebreak::saves::EntityRecord& to;
};

struct sbg_entity : stonebreak::living::Entity {
    using Entity::Entity;
};
