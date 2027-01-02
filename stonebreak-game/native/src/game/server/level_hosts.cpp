// What the world, its entities, its containers and its spawner ask of a level and tell it.
#include "game/server/level_inside.hpp"

#include "game/abi.hpp"
#include "stonebreak/vehicles.h"

#include <algorithm>
#include <string>

namespace stonebreak::server {

namespace {

Inside& of(void* user) { return *static_cast<Inside*>(user); }
constexpr int32_t kOk = SBG_OK;

// What a saved entity kept besides its values; 0, false or nothing for what is not there.
class Kept {
public:
    explicit Kept(const sbg_saved_entity& e) : all_(e.values, static_cast<size_t>(e.value_count)) {}

    std::optional<std::string> text(std::string_view name) const {
        const sbg_saved_value* const v = find(name);
        return v == nullptr || v->kind == SBG_VALUE_NONE ? std::nullopt : std::optional<std::string>(view(v->text));
    }
    int32_t whole(std::string_view name) const {
        const sbg_saved_value* const v = find(name);
        return v == nullptr ? 0 : v->whole;
    }

private:
    static std::string_view view(const sbg_saved_text& t) { return t.size == 0 ? std::string_view() : std::string_view(t.data, static_cast<size_t>(t.size)); }
    const sbg_saved_value* find(std::string_view name) const {
        const auto it = std::find_if(all_.begin(), all_.end(), [&](const sbg_saved_value& v) { return view(v.name) == name; });
        return it == all_.end() ? nullptr : &*it;
    }
    std::span<const sbg_saved_value> all_;
};

}  // namespace

// ---- When one of them fails -----------------------------------------------------------------------------------------------------------------

// For what has no answer to give.
template <class Body>
void Inside::said(const Body& body) noexcept {
    try {
        body();
    } catch (const std::exception& e) {
        log::error(std::string("Something the world led to failed: ") + e.what());
        if (!streaming_ && steps_ > 0 && !failed_) failed_ = std::current_exception();
    }
}

// For what can answer SBG_ERROR, which ends what was going on and makes an error of its own of it: here it is said which.
template <class Body>
int32_t Inside::asked(const Body& body) noexcept {
    try {
        return body();
    } catch (const std::exception& e) {
        log::error(std::string("Something an entity led to failed: ") + e.what());
        return SBG_ERROR;
    }
}

void Inside::tell(const std::function<void(LevelListener&)>& what) const {
    if (listener_ != nullptr) what(*listener_);
}

// Somebody comes or goes: that one who listens fails is no reason for a tick to end.
void Inside::heard(const std::function<void(LevelListener&)>& what) const {
    try {
        tell(what);
    } catch (const std::exception& e) {
        log::error(std::string("A listener failed when an entity came or left: ") + e.what());
    }
}

// ---- The world ------------------------------------------------------------------------------------------------------------------------------

sbg_world_host Inside::world_host(Inside* self) {
    sbg_world_host h{};
    h.user = self;
    h.nanos = [](void* u) { return of(u).nanos(); };
    h.cube = [](void* u, int32_t what, int64_t cx, int64_t cy, int64_t cz) { of(u).on_cube(what, {cx, cy, cz}); };
    h.mesh = [](void*, int32_t) {};
    h.block = [](void* u, int64_t x, int64_t y, int64_t z, int32_t before, int32_t now) { of(u).said([&] { of(u).boxes_->block({x, y, z}, before, now); }); };
    h.state = [](void* u, int64_t x, int64_t y, int64_t z) { of(u).said([&] { of(u).boxes_->state({x, y, z}); }); };
    h.happened = [](void* u, int32_t what, int64_t x, int64_t y, int64_t z, int32_t value) {
        of(u).said([&] {
            of(u).tell([&](LevelListener& l) {
                if (what == SBG_HAPPENED_META) {
                    l.state_changed({x, y, z});
                } else {
                    l.happened(what, {x, y, z}, value);
                }
            });
        });
    };
    h.broken = [](void* u, double x, double y, double z, int32_t block, const char* state) {
        of(u).said([&] { of(u).break_block({x, y, z}, block, state == nullptr ? std::nullopt : Text(state), nullptr, 0, nullptr); });
    };
    h.physics = [](void* u) -> void* {
        cp_world* made = nullptr;
        of(u).said([&] { made = of(u).bare_physics(); });
        return made;
    };
    return h;
}

// In the order Java's world tells it: the models' boxes, who lives there, and then whoever listens. Each part by itself: one that fails is no reason
// for the others not to hear of it, and the world has to write the cube down in any case.
void Inside::on_cube(int32_t what, const CubePos& c) {
    if (what == SBG_COLUMN_READY) ready_.insert(c);
    if (what == SBG_COLUMN_UNREADY) ready_.erase(c);
    const auto entities = [&](int32_t w) {
        if (entities_ == nullptr) return;
        said([&] {
            const World::CubeRef cube = world_->cube(c);
            entities_->cube(w, cube.get(), c);
        });
    };
    switch (what) {
        case SBG_CUBE_INSTALLED:
            said([&] { boxes_->installed(c); });
            entities(what);
            break;
        case SBG_CUBE_PENDING:  // saved, and then taken out
            entities(SBG_CUBE_SAVING);
            entities(what);
            break;
        case SBG_CUBE_SAVING:
        case SBG_CUBE_STAYS:
        case SBG_COLUMN_READY: entities(what); break;
        case SBG_CUBE_GONE:
            said([&] { boxes_->gone(c); });
            entities(what);
            break;
        default: break;
    }
    said([&] { tell([&](LevelListener& l) { l.cube(what, c); }); });
}

cp_world* Inside::bare_physics() {
    if (physics_ == nullptr && !closed_) {
        constexpr int32_t kBrick = 4, kBricks = 2048;  // an eighth of a cube each; a few MB
        cp_world_desc d{};
        d.fill = reinterpret_cast<cp_fill_fn>(sbg_bodies_filler());
        d.user = bodies_.get();
        d.brick_shift = kBrick;
        d.cache_bricks = kBricks;
        physics_ = cp_world_create(&d);
        if (physics_ == nullptr) throw Error(std::string("cp_world_create: ") + cp_last_error());
        bodies_->bind(physics_);
    }
    return physics_;
}

cp_world* Inside::physics() {
    cp_world* const p = bare_physics();
    boxes_->sync(p);
    return p;
}

// ---- The place, its light and its time --------------------------------------------------------------------------------------------------------

sbg_place_host Inside::place_host(Inside* self) {
    sbg_place_host h{};
    h.user = self;
    h.physics = [](void* u) -> void* { return of(u).physics(); };
    h.nanos = [](void* u) { return of(u).nanos(); };
    h.ground = [](void* u) -> void* { return of(u).bare_physics(); };
    h.daylight = [](void* u) { return of(u).sky().light; };
    return h;
}

const Inside::Sky& Inside::sky() {
    const int64_t now = clock_->ticks();
    if (sky_.ticks != now) {
        matm_celestial_state s{};
        if (matm_celestial_at(&sky::settings(), now, &s) != MATM_OK) throw Error(std::string("matm_celestial_at: ") + matm_last_error());
        sky_ = {now, sky::ambient(s.sun_elevation_deg), sky::night_fog(s.sun_direction[1])};
    }
    return sky_;
}

// ---- The entities ---------------------------------------------------------------------------------------------------------------------------

living::Entity* Inside::entity(int64_t who) const {
    const auto it = there_.find(who);
    return it == there_.end() ? nullptr : it->second.get();
}

sbg_entities_host Inside::entities_host(Inside* self) {
    sbg_entities_host h{};
    h.user = self;
    h.joined = [](void* u, int64_t who) {
        return of(u).asked([&] {
            const living::Ref e = of(u).entities_->named(who);
            if (!e) return kOk;
            of(u).there_.insert_or_assign(who, e);
            of(u).heard([&](LevelListener& l) { l.joined(*e); });
            return kOk;
        });
    };
    h.left = [](void* u, int64_t who) {
        return of(u).asked([&] {
            const auto it = of(u).there_.find(who);
            if (it == of(u).there_.end()) return kOk;
            const living::Ref e = it->second;
            of(u).heard([&](LevelListener& l) { l.left(*e); });
            if (of(u).entities_->state(*e) != SBG_ENTITY_OUT) return kOk;  // somebody put it back
            of(u).there_.erase(who);
            of(u).let_go(who);
            return kOk;
        });
    };
    h.aimed = [](void*) { return kOk; };
    h.restore = [](void* u, const sbg_saved_entity* saved, sbg_entity** made) {
        const int32_t answer = of(u).asked([&] { return of(u).restore(*saved, made); });
        return answer == SBG_ERROR ? int32_t{SBG_NONE} : answer;  // what could not be made is not lost for that
    };
    h.settle = [](void* u, int64_t cx, int64_t cz) { return of(u).asked([&] { return of(u).first_animals(cx, cz); }); };
    h.let_go = [](void* u, int64_t who) {
        of(u).let_go(who);
        return kOk;
    };
    return h;
}

int32_t Inside::restore(const sbg_saved_entity& saved, sbg_entity** made) {
    const Kept kept(saved);
    const Vec3d at{saved.position[0], saved.position[1], saved.position[2]};
    const auto give = [&](const living::Ref& e) {
        *made = static_cast<sbg_entity*>(e.get());
        return kOk;
    };
    switch (saved.type) {
        case SBG_BLOCK_DROP: {
            const sbg_block* const block = content().block_table().named(kept.text("blockType").value_or(""));
            return block == nullptr ? int32_t{SBG_NONE} : give(make_drop(saved.type, at, {block->number, 1, std::nullopt}));
        }
        case SBG_ITEM_DROP: {
            const int32_t item = kept.whole("itemId");
            const bool block = kept.whole("isBlockType") != 0;
            if (block ? content().block(item) == nullptr : content().item(item) == nullptr) {
                log::warn("A saved drop is of item " + std::to_string(item) + ", which there is not; it is kept as it is");
                return SBG_NONE;
            }
            return give(make_drop(saved.type, at, {item, kept.whole("itemCount"), block ? std::nullopt : kept.text("itemState")}));
        }
        case SBG_DINGHY: return give(make(saved.type, at, [](const sbg_entity_desc& d) { return sbg_boat_create(&d, 0); }));
        default: {
            if (rules_.h.restore == nullptr) return SBG_NONE;
            const int32_t answer = rules_.h.restore(rules_.h.user, &saved, made);
            if (answer == SBG_ERROR) log::warn("The rules failed to make a saved creature again; it is kept as it is");
            return answer == SBG_ERROR || answer == SBG_NONE ? int32_t{SBG_NONE} : kOk;
        }
    }
}

// The kinds that a level makes are C++ altogether and do by themselves what others ask their hosts for.
sbg_entity_host Inside::entity_host(Inside* self) {
    sbg_entity_host h{};
    h.user = self;
    h.update = [](void*, int64_t, float) -> int32_t { return SBG_LIVED; };
    h.shown = h.played = h.slow = [](void*, int64_t, float) { return kOk; };
    h.stepped = h.died = [](void*, int64_t) { return kOk; };
    h.struck = h.hurt = [](void*, int64_t, const sbg_blow*) { return kOk; };
    h.send_hit = [](void*, int64_t, const sbg_blow*) { return 0; };
    h.send_effect = [](void*, int64_t, int32_t, float, float) { return kOk; };
    h.send_push = [](void*, int64_t, float, float, float, float, float) { return kOk; };
    h.credit = [](void*, int64_t, int32_t, float, int32_t, int32_t) { return kOk; };
    h.keep = [](void*, int64_t, sbg_kept*) -> int32_t { return SBG_NONE; };
    h.sat = [](void*, int64_t, int64_t, int32_t) { return kOk; };
    h.follow = [](void*, int64_t, int32_t) { return kOk; };
    return h;
}

sbg_thing_host Inside::thing_host(Inside* self) {
    sbg_thing_host h{};
    h.user = self;
    h.around = [](void* u, int64_t, sbg_around* out) {
        out->all = of(u).entities_.get();
        return kOk;
    };
    h.take = [](void* u, int64_t who, int32_t count) {
        return of(u).asked([&] {
            living::Entity* const drop = of(u).entity(who);
            return drop == nullptr || of(u).listener_ == nullptr ? 0 : of(u).listener_->take(*drop, count);
        });
    };
    h.dealt = [](void* u, int64_t victim, int32_t owner, const sbg_blow* blow, float cost, int32_t killed, int32_t) {
        return of(u).asked([&] {
            living::Entity* const e = of(u).entity(victim);
            if (!(cost > 0) || owner < 0 || e == nullptr) return kOk;
            of(u).tell([&](LevelListener& l) { l.credit(owner, *e, cost, killed != 0, blow->source, blow->crit != 0, blow->saved != 0); });
            return kOk;
        });
    };
    return h;
}

// ---- The containers -------------------------------------------------------------------------------------------------------------------------

sbg_containers_host Inside::containers_host(Inside* self) {
    sbg_containers_host h{};
    h.user = self;
    h.changed = [](void* u, int32_t, int32_t x, int32_t y, int32_t z, const char*) {
        of(u).said([&] { of(u).tell([&](LevelListener& l) { l.state_changed({x, y, z}); }); });
    };
    h.drop = [](void* u, double x, double y, double z, const sbg_stack* stack, const double* near) {
        of(u).said([&] { of(u).drop_toward({x, y, z}, stacks::of(*stack), near); });
    };
    // Without rules nobody knows camps: NULL, and they stay in their cubes and fires as they are.
    const sbg_rules_host& rules = self->rules_.h;
    if (rules.camps != nullptr) {
        h.camps = [](void* u, int32_t what, int64_t cx, int64_t cy, int64_t cz) {
            const sbg_rules_host& r = of(u).rules_.h;
            r.camps(r.user, what, cx, cy, cz);
        };
    }
    if (rules.camp != nullptr) {
        h.camp = [](void* u, int32_t x, int32_t y, int32_t z, const char* old) {
            const sbg_rules_host& r = of(u).rules_.h;
            r.camp(r.user, x, y, z, old);
        };
    }
    return h;
}

// ---- Who comes by itself --------------------------------------------------------------------------------------------------------------------

sbg_spawn_host Inside::spawn_host(Inside* self) {
    sbg_spawn_host h{};
    h.user = self;
    h.players = [](void* u, sbg_spawn_player* out, int32_t cap) {
        const std::vector<Anchor> all = of(u).anchors_ ? of(u).anchors_() : std::vector<Anchor>();
        for (size_t i = 0; i < all.size() && static_cast<int32_t>(i) < cap; ++i) {
            out[i] = {all[i].at.x, all[i].at.y, all[i].at.z, all[i].view, all[i].alive ? 1 : 0, all[i].player, 0};
        }
        return static_cast<int32_t>(all.size());
    };
    h.night = [](void* u) { return sbg_ticks_day(of(u).clock_->ticks()) != 0 ? 0 : 1; };
    h.fog = [](void* u) { return of(u).sky().fog; };
    h.camp = [](void* u, double x, double y, double z) { return of(u).rules_.yes(of(u).rules_.h.camp_near, x, y, z) ? 1 : 0; };
    h.stays = [](void* u, int64_t who) { return of(u).rules_.yes(of(u).rules_.h.stays, who) ? 1 : 0; };
    h.place = [](void* u, int32_t type, int32_t look, double x, double y, double z, int64_t* who) {
        // `look` is of a cow; whoever has none of its own gets one as if he had been called.
        const living::Ref made = type == SBG_COW ? of(u).creature(type, look, {x, y, z}) : of(u).spawn_creature(type, {x, y, z});
        if (!made) return 0;
        *who = made->who();
        return 1;
    };
    h.group = [](void* u, const int64_t* who, int32_t count) { of(u).rules_.tell(of(u).rules_.h.together, who, count); };
    return h;
}

// Once for each column. Nobody who knows animals: the column is asked about again when somebody does.
int32_t Inside::first_animals(int64_t cx, int64_t cz) {
    if (rules_.h.spawn == nullptr) return SBG_NONE;
    try {
        const sbg_land l = land();
        const generation::LivingCreatures there(*entities_);
        const sbg_spawn_host h = spawn_host(this);
        generation::animals_begin(content(), generation::Land(&l), &there, h, seed_, cx, cz);
    } catch (const std::exception& e) {
        log::warn("The first animals of column " + std::to_string(cx) + " " + std::to_string(cz) + " failed: " + e.what());
    }
    return kOk;
}

void Inside::spawn_tick(float seconds) {
    if (rules_.h.spawn == nullptr) return;
    const sbg_land l = land();
    const generation::Land looked_at(&l);
    generation::LivingCreatures there(*entities_);
    const sbg_spawn_host h = spawn_host(this);
    const sbg_random rolls = dice("spawner");
    generation::Spawning s{.content = content(), .land = looked_at, .there = there, .host = h, .chance = generation::Chance(rolls)};
    spawner_.tick(s, seconds);
}

}  // namespace stonebreak::server
