// stonebreak/living.h
#include "game/abi.hpp"
#include "game/living/entities.hpp"
#include "game/living/types.hpp"

#include <algorithm>
#include <vector>

using namespace stonebreak;
using namespace stonebreak::living;
using abi::guard;
using abi::need;

namespace {

int32_t give_who(const std::vector<Ref>& all, int64_t* out, int32_t cap) {
    for (size_t i = 0; out != nullptr && i < all.size() && i < static_cast<size_t>(std::max(cap, 0)); ++i) out[i] = all[i]->who();
    return static_cast<int32_t>(all.size());
}

void give_crossing(int64_t who, float at, int32_t& n, sbg_crossing* out, int32_t cap) {
    if (out != nullptr && n < cap) out[n] = {who, at, 0};
    ++n;
}

const Entity& of(const sbg_entity* e) { return need(e, "entity"); }
Entity& of(sbg_entity* e) { return need(e, "entity"); }

// For what cannot fail once there is an entity.
template <class Body>
int32_t done(const Body& body) {
    return guard(SBG_ERROR, [&] {
        body();
        return SBG_OK;
    });
}

}  // namespace

const sbg_entity_type* sbg_entity_type_get(int32_t type) { return type_of(type); }

sbg_place* sbg_place_create(const sbg_world* world, int32_t flags, const sbg_place_host* host) {
    return guard(nullptr, [&] { return new sbg_place(world, flags, need(host, "host of the place")); });
}
void sbg_place_destroy(sbg_place* place) { delete place; }

// ---- An entity ------------------------------------------------------------------------------------------------------------------------------

sbg_entity* sbg_entity_create(const sbg_entity_desc* desc) {
    return guard(nullptr, [&] { return new sbg_entity(need(desc, "description")); });
}
void sbg_entity_drop(sbg_entity* e) {
    if (e != nullptr) e->let_go();
}
sbg_entity_state* sbg_entity_values(sbg_entity* e) { return e == nullptr ? nullptr : &e->s; }

int32_t sbg_entity_blobs(const sbg_entity* e, char* out, int32_t cap) {
    return guard(SBG_ERROR, [&] { return abi::give(std::string_view(of(e).blobs), out, cap); });
}
int32_t sbg_entity_blobs_set(sbg_entity* e, const char* blobs) {
    return done([&] { of(e).blobs = abi::view(blobs); });
}

void sbg_kept_text(sbg_kept* to, const char* name, const char* text) {
    guard(SBG_ERROR, [&] {
        need(to, "save").to.values[name] = text == nullptr ? saves::SavedValue{SBG_VALUE_NONE, 0, 0, {}} : saves::SavedValue{SBG_VALUE_TEXT, 0, 0, text};
        return SBG_OK;
    });
}
void sbg_kept_whole(sbg_kept* to, const char* name, int32_t value) {
    guard(SBG_ERROR, [&] { return need(to, "save").to.values[name] = {SBG_VALUE_WHOLE, value, 0, {}}, SBG_OK; });
}
void sbg_kept_real(sbg_kept* to, const char* name, float value) {
    guard(SBG_ERROR, [&] { return need(to, "save").to.values[name] = {SBG_VALUE_REAL, 0, value, {}}, SBG_OK; });
}
void sbg_kept_flag(sbg_kept* to, const char* name, int32_t value) {
    guard(SBG_ERROR, [&] { return need(to, "save").to.values[name] = {SBG_VALUE_FLAG, value != 0 ? 1 : 0, 0, {}}, SBG_OK; });
}

int32_t sbg_entity_tick(sbg_entity* e, float seconds) {
    return guard(SBG_ERROR, [&] { return of(e).tick(seconds); });
}

float sbg_entity_clip_time(const sbg_entity* e) { return e == nullptr ? 0 : e->clip_time(); }
void sbg_entity_clip_set(sbg_entity* e, int32_t clip, int32_t once) {
    if (e != nullptr) e->set_clip(clip, once != 0);
}

int32_t sbg_entity_slow(sbg_entity* e, float seconds) {
    return done([&] { of(e).slow(seconds); });
}
int32_t sbg_entity_step(sbg_entity* e, float seconds) {
    return done([&] { of(e).step(seconds); });
}
int32_t sbg_entity_fly(sbg_entity* e, float seconds, int32_t blocked[2]) {
    return done([&] { of(e).fly(seconds, &need(blocked, "room for the answer")); });
}
int32_t sbg_entity_blocked(sbg_entity* e, double x, double y, double z) {
    return guard(SBG_ERROR, [&] { return of(e).blocked({x, y, z}) ? 1 : 0; });
}
void sbg_entity_box(const sbg_entity* e, double out[6]) {
    if (e != nullptr && out != nullptr) e->box(out);
}
int32_t sbg_entity_touches(const sbg_entity* a, const sbg_entity* b) {
    return guard(SBG_ERROR, [&] { return of(a).touches(of(b)) ? 1 : 0; });
}
int32_t sbg_entity_part(sbg_entity* a, sbg_entity* b) {
    return done([&] { Entity::part(of(a), of(b)); });
}
float sbg_water_rise(float speed, float submersion, float seconds) { return water_rise(speed, submersion, seconds); }
float sbg_water_slows(float submersion) { return water_slows(submersion); }
float sbg_entity_submersion(sbg_entity* e) {
    return guard(0.0f, [&] { return of(e).measure_submersion(); });
}
int32_t sbg_entity_make_room(sbg_entity* e, const sbg_cells* cells) {
    return done([&] { of(e).make_room(need(cells, "cells")); });
}
int32_t sbg_entity_wound(sbg_entity* e, float amount) {
    return done([&] { of(e).wound(amount); });
}
void sbg_entity_model_box(sbg_entity* e, const float box[6]) {
    if (e == nullptr) return;
    if (box == nullptr) {
        e->model.reset();
    } else {
        e->model = {Vec3f{box[0], box[1], box[2]}, Vec3f{box[3], box[4], box[5]}};
    }
}
int32_t sbg_entity_hit_box(const sbg_entity* e, double out[6]) {
    return guard(SBG_ERROR, [&] {
        const ce_body body = of(e).body(true);
        if (ce_hit_box(&body, out) != CE_OK) throw Error(ce_last_error());
        return SBG_OK;
    });
}

// ---- Creatures ------------------------------------------------------------------------------------------------------------------------------

int32_t sbg_living_update(sbg_entity* e, float seconds) {
    return done([&] { of(e).live(seconds); });
}
int32_t sbg_living_hit(sbg_entity* e, sbg_blow* blow) {
    return guard(SBG_ERROR, [&] { return of(e).hit(need(blow, "blow")) ? 1 : 0; });
}
int32_t sbg_living_attacker(const sbg_entity* e, double out[3]) {
    return guard(SBG_ERROR, [&] {
        const auto& at = of(e).attacker;
        if (at && out != nullptr) {
            out[0] = at->x;
            out[1] = at->y;
            out[2] = at->z;
        }
        return at ? 1 : 0;
    });
}
int32_t sbg_living_recoil(sbg_entity* e) {
    return done([&] { of(e).recoil(); });
}
int32_t sbg_living_push(sbg_entity* e, float x, float y, float z, float across, float up) {
    return done([&] { of(e).push({x, y, z}, across, up); });
}
void sbg_living_jump(sbg_entity* e) {
    if (e != nullptr) e->jump();
}
void sbg_living_swim_up(sbg_entity* e) {
    if (e != nullptr) e->swim_up();
}
float sbg_living_jump_height(const sbg_entity* e) { return e == nullptr ? 0 : e->jump_height(); }
float sbg_living_stroke_height(const sbg_entity* e) { return e == nullptr ? 0 : e->stroke_height(); }

void sbg_living_bewilder(sbg_entity* e, float seconds) {
    if (e != nullptr) e->bewilder(seconds);
}
int32_t sbg_living_bewildered(const sbg_entity* e) { return e != nullptr && e->bewildered() ? 1 : 0; }
void sbg_living_turn_on(sbg_entity* e, sbg_entity* victim) {
    if (e != nullptr) e->victim = victim == nullptr ? std::nullopt : std::optional(victim->who());
}
int64_t sbg_living_victim(const sbg_entity* e) { return e == nullptr ? int64_t{SBG_NONE} : e->victim.value_or(SBG_NONE); }

int32_t sbg_living_affect(sbg_entity* e, int32_t effect, float seconds, float strength, int32_t player) {
    return done([&] { of(e).affect(effect, seconds, strength, player); });
}
void sbg_living_cure(sbg_entity* e, int32_t effect) {
    if (e != nullptr) e->cure(effect);
}
int32_t sbg_living_effects(const sbg_entity* e) { return e == nullptr ? 0 : e->effect_bits(); }
float sbg_living_strength(const sbg_entity* e, int32_t effect) { return e == nullptr ? 0 : e->strength(effect); }
int32_t sbg_living_effects_pass(sbg_entity* e, float seconds) {
    return done([&] { of(e).effects_pass(seconds); });
}
float sbg_living_harm_factor(const sbg_entity* e, int32_t source) { return e == nullptr ? 1 : e->harm_factor(source) * e->s.damage_factor; }
float sbg_living_speed_factor(const sbg_entity* e) { return e == nullptr ? 1 : e->speed_factor(); }

// ---- All of them ----------------------------------------------------------------------------------------------------------------------------

sbg_entities* sbg_entities_create(sbg_place* place, const sbg_entities_host* host) {
    return guard(nullptr, [&] { return new sbg_entities(need(place, "place"), need(host, "host")); });
}
void sbg_entities_destroy(sbg_entities* all) { delete all; }

int32_t sbg_entities_add(sbg_entities* all, sbg_entity* e) {
    return done([&] { need(all, "entities").add(of(e)); });
}
int32_t sbg_entities_remove(sbg_entities* all, sbg_entity* e) {
    return done([&] { need(all, "entities").remove(of(e)); });
}
int32_t sbg_entities_state(const sbg_entities* all, const sbg_entity* e) {
    return guard(SBG_ERROR, [&] { return need(all, "entities").state(of(e)); });
}
void sbg_entities_me(sbg_entities* all, int32_t player) {
    if (all != nullptr) all->me = player;
}
int32_t sbg_entities_tick(sbg_entities* all, float seconds) {
    return done([&] { need(all, "entities").tick(seconds); });
}
int32_t sbg_entities_end(sbg_entities* all) {
    return done([&] { need(all, "entities").end(); });
}
int32_t sbg_entities_awake(const sbg_entities* all, const sbg_entity* e) {
    return guard(SBG_ERROR, [&] { return need(all, "entities").awake(of(e)) ? 1 : 0; });
}
int64_t sbg_entities_version(const sbg_entities* all) {
    return guard(int64_t{SBG_ERROR}, [&] { return need(all, "entities").version(); });
}
int32_t sbg_entities_all(const sbg_entities* all, int32_t coming, int64_t* out, int32_t cap) {
    return guard(SBG_ERROR, [&] { return give_who(need(all, "entities").all(coming != 0), out, cap); });
}
int32_t sbg_entities_find(sbg_entities* all, int32_t type, int32_t creatures, double x, double y, double z, double within, int64_t* out, int32_t cap) {
    return guard(SBG_ERROR, [&] {
        const Vec3d at{x, y, z};
        return give_who(need(all, "entities").find(type, creatures != 0, within < 0 ? nullptr : &at, within), out, cap);
    });
}
int64_t sbg_entities_nearest(sbg_entities* all, int32_t type, double x, double y, double z) {
    return guard(int64_t{SBG_ERROR}, [&] {
        const Ref e = need(all, "entities").nearest(type, {x, y, z});
        return e ? e->who() : int64_t{SBG_NONE};
    });
}
int32_t sbg_entities_clear_cube(sbg_entities* all, int64_t cx, int64_t cy, int64_t cz) {
    return done([&] { need(all, "entities").clear_cube({cx, cy, cz}); });
}
int32_t sbg_entities_cross(sbg_entities* all, const double from[3], const double direction[3], float most, float margin, sbg_crossing* out, int32_t cap) {
    return guard(SBG_ERROR, [&] {
        int32_t n = 0;
        need(all, "entities").cross(from, direction, most, margin, [&](const Entities::Crossing& c) { give_crossing(c.entity->who(), c.at, n, out, cap); });
        return n;
    });
}
int32_t sbg_living_cross(sbg_entity* const* all, int32_t count, const double from[3], const double direction[3], float most, float margin, sbg_crossing* out,
                         int32_t cap) {
    return guard(SBG_ERROR, [&] {
        std::vector<const Entity*> some;
        for (int32_t i = 0; i < count; ++i) some.push_back(&of(all[i]));
        int32_t n = 0;
        cross(some, from, direction, most, margin, [&](size_t i, float at) { give_crossing(static_cast<int64_t>(i), at, n, out, cap); });
        return n;
    });
}

int32_t sbg_entities_cube(sbg_entities* all, int32_t what, sbg_cube* cube, int64_t cx, int64_t cy, int64_t cz) {
    return done([&] { need(all, "entities").cube(what, cube == nullptr ? nullptr : cube->cube.get(), {cx, cy, cz}); });
}
int32_t sbg_entities_of_cube(sbg_entities* all, int64_t cx, int64_t cy, int64_t cz, int64_t* out, int32_t cap) {
    return guard(SBG_ERROR, [&] { return give_who(need(all, "entities").of_cube({cx, cy, cz}), out, cap); });
}
