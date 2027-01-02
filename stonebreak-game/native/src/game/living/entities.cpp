#include "game/living/entities.hpp"

#include "game/java_math.hpp"
#include "game/living/types.hpp"
#include "game/minds/paths.hpp"
#include "game/vehicles/seats.hpp"

#include <algorithm>
#include <cmath>
#include <limits>
#include <string>

namespace stonebreak::living {

namespace {

constexpr int32_t kCell = 8;
constexpr uint32_t kAlive = 1, kCreature = 2, kShadow = 4;

uint32_t flags(const Entity& e) { return (e.alive() ? kAlive : 0) | (e.creature() ? kCreature : 0) | (e.s.shadow != 0 ? kShadow : 0); }

size_t slot(ce_handle h) { return static_cast<size_t>((h & 0xFFFFFFFFU) - 1); }

ce_world* make() {
    ce_world* const w = ce_world_create(kCell);
    if (w == nullptr) throw Error(std::string("ce_world_create: ") + ce_last_error());
    for (int32_t i = 0; i < SBG_ENTITY_TYPES; ++i) {
        const sbg_entity_type& t = *type_of(i);
        const ce_type_desc desc = {t.width, t.height, t.length, t.leg_height, t.living != 0 ? 1U : 0U};
        if (ce_type_define(w, i, &desc, t.model) != CE_OK) throw Error(std::string("ce_type_define: ") + ce_last_error());
    }
    return w;
}

ce_filter living(int32_t type, uint32_t also = 0, uint32_t but = 0) { return {type, kAlive | also, but, 0, 0}; }

// A speed that is no number would end this tick, and every one after it, for everybody: such a one stands still. One that is nowhere is gone.
bool in_order(Entity& e) {
    sbg_entity_state& s = e.s;
    if (std::isfinite(s.vx) && std::isfinite(s.vy) && std::isfinite(s.vz) && std::isfinite(s.x) && std::isfinite(s.y) && std::isfinite(s.z)) return true;
    const bool somewhere = std::isfinite(s.x) && std::isfinite(s.y) && std::isfinite(s.z);
    log::error(std::string(e.type().id) + " " + std::to_string(e.who()) + (somewhere ? " had a speed that is no number" : " was at a place that is none, and is gone"));
    s.vx = s.vy = s.vz = 0;
    if (!somewhere) s.alive = 0;
    return somewhere;
}

// Everything a question answers, however much that is.
template <class Ask>
std::vector<ce_handle> answers(const Ask& ask) {
    std::vector<ce_handle> out(64);
    for (;;) {
        const int32_t n = ask(out.data(), static_cast<int32_t>(out.size()));
        if (n < 0) throw Error(std::string("the engine's entities: ") + ce_last_error());
        const bool all = static_cast<size_t>(n) <= out.size();
        out.resize(static_cast<size_t>(n));
        if (all) return out;
    }
}

}  // namespace

Entities::Entities(const Place& place, const sbg_entities_host& host) : place_(place), host_(host), world_(make()) {}

Entities::~Entities() {
    for (const Ref& e : by_slot_) {
        if (e && e->in == this) {
            e->in = nullptr;
            e->s.handle = 0;
        }
    }
}

// ---- Who is in it ---------------------------------------------------------------------------------------------------------------------------

Entity* Entities::by_handle(ce_handle h) const { return h != 0 && slot(h) < by_slot_.size() ? by_slot_[slot(h)].get() : nullptr; }

Entities::List Entities::named(const std::vector<ce_handle>& handles) const {
    List out;
    out.reserve(handles.size());
    for (const ce_handle h : handles) {
        if (Entity* e = by_handle(h)) out.emplace_back(e);
    }
    return out;
}

int32_t Entities::state(const Entity& e) const {
    const std::lock_guard lock(mutex_);
    if (e.in != this) return SBG_ENTITY_OUT;
    switch (ce_state(world_.get(), e.s.handle)) {
        case CE_STATE_PENDING: return SBG_ENTITY_COMING;
        case CE_STATE_LIVE: return SBG_ENTITY_IN;
        case CE_STATE_REMOVING: return SBG_ENTITY_LEAVING;
        default: return SBG_ENTITY_OUT;
    }
}

void Entities::add(Entity& e) {
    const std::lock_guard lock(mutex_);
    if (state(e) != SBG_ENTITY_OUT) return;
    const ce_handle h = ce_spawn(world_.get(), e.s.type, flags(e), e.s.x, e.s.y, e.s.z, e.s.yaw);
    if (h == 0) throw Error(std::string("the engine refused an entity: ") + ce_last_error());
    if (slot(h) >= by_slot_.size()) by_slot_.resize(std::max(by_slot_.size() * 2, slot(h) + 1));
    by_slot_[slot(h)] = Ref(&e);
    e.in = this;
    e.s.handle = h;
    by_cube_stale_ = true;
}

void Entities::remove(Entity& e) {
    const std::lock_guard lock(mutex_);
    if (e.in != this) return;
    const Ref stays(&e);
    // One that had not come yet is out at once.
    if (ce_despawn(world_.get(), e.s.handle) != 0 && ce_state(world_.get(), e.s.handle) == CE_STATE_NONE) {
        by_slot_[slot(e.s.handle)] = Ref();
        e.in = nullptr;
        e.s.handle = 0;
        let_go(e);
    }
    by_cube_stale_ = true;
}

void Entities::let_go(const Entity& e) const {
    if (host_.let_go != nullptr) asked(host_.let_go(host_.user, e.who()));
}

void Entities::refresh() {
    live_ = std::make_shared<List>(named(answers([&](ce_handle* out, int32_t cap) { return ce_live(world_.get(), out, cap); })));
    ++version_;
}

Entities::List Entities::come() {
    const std::lock_guard lock(mutex_);
    List came;
    for (;;) {
        ce_handle some[64];
        const int32_t n = ce_commit_spawns(world_.get(), some, 64);
        for (int32_t i = 0; i < n; ++i) {
            if (Entity* e = by_handle(some[i])) came.emplace_back(e);
        }
        if (n < 64) break;
    }
    if (!came.empty()) refresh();
    return came;
}

Entities::List Entities::go() {
    const std::lock_guard lock(mutex_);
    List went;
    for (;;) {
        ce_handle some[64];
        const int32_t n = ce_commit_despawns(world_.get(), some, 64);
        for (int32_t i = 0; i < n; ++i) {
            Ref& kept = by_slot_[slot(some[i])];
            if (!kept) continue;
            if (kept->in == this) {
                kept->in = nullptr;
                kept->s.handle = 0;
            }
            went.push_back(std::move(kept));
            kept = Ref();
        }
        if (n < 64) break;
    }
    if (!went.empty()) refresh();
    return went;
}

int64_t Entities::version() const {
    const std::lock_guard lock(mutex_);
    return version_;
}

std::shared_ptr<const std::vector<Ref>> Entities::live() const {
    const std::lock_guard lock(mutex_);
    return live_;
}

std::vector<Ref> Entities::all(bool coming) const {
    const std::lock_guard lock(mutex_);
    List out = *live_;
    if (coming) {
        for (Ref& e : named(answers([&](ce_handle* to, int32_t cap) { return ce_pending(world_.get(), to, cap); }))) out.push_back(std::move(e));
    }
    return out;
}

Ref Entities::named(int64_t who) const {
    const std::lock_guard lock(mutex_);
    const auto it = std::find_if(by_slot_.begin(), by_slot_.end(), [&](const Ref& e) { return e && e->who() == who; });
    return it == by_slot_.end() ? Ref() : *it;
}

// ---- The tick -------------------------------------------------------------------------------------------------------------------------------

bool Entities::awake(const Entity& e) const {
    const World* const world = place_.world();
    if (world == nullptr || world->mode() == SBG_WORLD_DETACHED) return true;
    const int64_t x = java::floor_long(e.s.x), y = java::floor_long(e.s.y), z = java::floor_long(e.s.z);
    const int64_t feet = e.creature() ? java::floor_long(e.s.y - e.s.leg_height) : y;
    const auto known = [&](int64_t cx, int64_t cy, int64_t cz) { return world->known(Pos{cx, cy, cz}); };
    const auto by = [](int64_t at, int64_t way) { return static_cast<int64_t>(static_cast<uint64_t>(at) + static_cast<uint64_t>(way)); };  // wraps
    return known(x, by(feet, -1), z) && known(x, y, z) && known(by(x, 1), feet, z) && known(by(x, -1), feet, z) && known(x, feet, by(z, 1)) &&
           known(x, feet, by(z, -1));
}

void Entities::tick(float seconds) {
    for (const Ref& e : come()) asked(host_.joined(host_.user, e->who()));
    std::shared_ptr<const List> live;
    {
        const std::lock_guard lock(mutex_);
        by_cube_stale_ = true;
        live = live_;
    }
    for (const Ref& ref : *live) {
        Entity& e = *ref;
        const sbg_entity_host& host = e.host();
        if (!e.alive()) {
            remove(e);
        } else if (e.s.shadow != 0) {
            asked(host.shown(host.user, e.who(), seconds));
        } else if (awake(e)) {
            if (!in_order(e)) continue;
            const int32_t lived = e.tick(seconds);
            if (e.s.y < kBottom) {
                e.s.alive = 0;
                continue;
            }
            if (!in_order(e)) continue;
            if (lived != SBG_LIVED_MOVED && e.s.riding == 0) e.step(seconds);
            if (place_.scene() && e.alive()) asked(host.played(host.user, e.who(), seconds));
        }
    }
    // The ways they asked for in this tick they have in the next.
    if (const auto paths = place_.shown() ? nullptr : place_.paths(false)) paths->step();
    if (host_.moved != nullptr) asked(host_.moved(host_.user, seconds));
    if (place_.shown()) {
        vehicles::follow(*live, me);
    } else {
        vehicles::serve(*live);
    }
    push_apart(*live);
    for (const Ref& e : go()) asked(host_.left(host_.user, e->who()));
}

// Creatures only: drops, shots and areas are not bodies. A shadow is where the server says.
void Entities::push_apart(const List& all) {
    std::vector<Entity*> bodies;
    for (const Ref& e : all) {
        if (e->creature() && e->alive() && e->s.shadow == 0 && e->s.riding == 0) bodies.push_back(e.get());
    }
    for (size_t i = 0; i < bodies.size(); ++i) {
        Entity& a = *bodies[i];
        for (size_t k = i + 1; k < bodies.size(); ++k) {
            Entity& b = *bodies[k];
            const float reach = (java::max(a.s.width, a.s.length) + java::max(b.s.width, b.s.length)) * 0.5f;
            if (std::fabs(a.s.x - b.s.x) > reach || std::fabs(a.s.z - b.s.z) > reach) continue;
            if (a.touches(b)) Entity::part(a, b);
        }
    }
}

void Entities::end() {
    const std::lock_guard lock(mutex_);
    for (const Ref& e : named(answers([&](ce_handle* out, int32_t cap) { return ce_pending(world_.get(), out, cap); }))) remove(*e);
    for (const Ref& e : *live_) {
        if (!e->alive()) remove(*e);
    }
    for (const Ref& e : go()) let_go(*e);
}

// ---- Questions ------------------------------------------------------------------------------------------------------------------------------

void Entities::tell_bodies(bool with_models) {
    if (with_models) asked(host_.aimed(host_.user));
    bodies_.clear();
    for (const Ref& e : *live_) {
        if (e->in != this || e->s.handle == 0) continue;
        bodies_.push_back(e->body(with_models));
        bodies_.back().flags = flags(*e);
    }
    if (ce_sync_bodies(world_.get(), bodies_.data(), static_cast<int32_t>(bodies_.size())) < 0) throw Error(std::string("ce_sync_bodies: ") + ce_last_error());
}

std::vector<Ref> Entities::find(int32_t type, bool creatures, const Vec3d* near, double within) {
    const std::lock_guard lock(mutex_);
    tell_bodies(false);
    const ce_filter filter = living(type, creatures ? kCreature : 0);
    return named(answers([&](ce_handle* out, int32_t cap) {
        return near == nullptr ? ce_query_all(world_.get(), &filter, out, cap) : ce_query_radius(world_.get(), near->x, near->y, near->z, within, &filter, out, cap);
    }));
}

Ref Entities::nearest(int32_t type, const Vec3d& p) {
    const std::lock_guard lock(mutex_);
    tell_bodies(false);
    const ce_filter filter = living(type);
    return Ref(by_handle(ce_query_nearest(world_.get(), p.x, p.y, p.z, std::numeric_limits<double>::infinity(), &filter, nullptr)));
}

namespace {

template <class Found>
void query_ray(const ce_world* world, const ce_filter* filter, const double from[3], const double direction[3], float most, float margin, const Found& found) {
    std::vector<ce_ray_hit> hits(32);
    for (;;) {
        const int32_t n = ce_query_ray(world, from, direction, most, static_cast<double>(margin), filter, hits.data(), static_cast<int32_t>(hits.size()));
        if (n < 0) throw Error(std::string("ce_query_ray: ") + ce_last_error());
        const bool all = static_cast<size_t>(n) <= hits.size();
        hits.resize(static_cast<size_t>(n));
        if (all) break;
    }
    for (const ce_ray_hit& h : hits) found(h);
}

}  // namespace

void Entities::cross(const double from[3], const double direction[3], float most, float margin, const std::function<void(const Crossing&)>& found) {
    const std::lock_guard lock(mutex_);
    tell_bodies(true);
    const ce_filter filter = living(-1, kCreature);
    query_ray(world_.get(), &filter, from, direction, most, margin, [&](const ce_ray_hit& h) {
        if (Entity* e = by_handle(h.handle)) found({e, h.t});
    });
}

void cross(const std::vector<const Entity*>& all, const double from[3], const double direction[3], float most, float margin,
           const std::function<void(size_t, float)>& found) {
    const std::unique_ptr<ce_world, void (*)(ce_world*)> world(make(), ce_world_destroy);
    std::vector<ce_body> bodies;
    std::unordered_map<ce_handle, size_t> places;
    for (size_t i = 0; i < all.size(); ++i) {
        const Entity& e = *all[i];
        ce_body b = e.body(true);
        b.handle = ce_spawn(world.get(), e.s.type, 0, e.s.x, e.s.y, e.s.z, 0);
        places.emplace(b.handle, i);
        bodies.push_back(b);
    }
    std::vector<ce_handle> came(all.size() + 1);
    ce_commit_spawns(world.get(), came.data(), static_cast<int32_t>(came.size()));
    ce_sync_bodies(world.get(), bodies.data(), static_cast<int32_t>(bodies.size()));
    query_ray(world.get(), nullptr, from, direction, most, margin, [&](const ce_ray_hit& h) { found(places.at(h.handle), h.t); });
}

}  // namespace stonebreak::living
