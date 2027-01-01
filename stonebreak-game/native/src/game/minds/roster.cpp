#include "game/minds/roster.hpp"

#include "game/living/entity.hpp"
#include "game/player/player.hpp"

#include <atomic>
#include <cmath>
#include <limits>

namespace stonebreak::minds {

namespace {

using living::asked;

Vec3d at(const sbg_seen& s) { return {s.x, s.y, s.z}; }

// From the front, which is not always the same number as from the back.
double squared(const sbg_seen& s, const Vec3d& from) {
    const double dx = s.x - from.x, dy = s.y - from.y, dz = s.z - from.z;
    return dx * dx + dy * dy + dz * dz;
}

bool inside(const sbg_seen& s, const Vec3d& p, float margin) {
    const double half = SBG_PLAYER_WIDTH * 0.5f + margin;
    return std::fabs(p.x - s.x) <= half && std::fabs(p.z - s.z) <= half && p.y >= s.y - margin && p.y <= s.y + SBG_PLAYER_HEIGHT + margin;
}

}  // namespace

bool clear(const living::Place* place, const Vec3d& eye, const Vec3d& point, bool through_leaves) {
    if (place == nullptr) return true;
    const auto way = static_cast<Vec3f>(point - eye);
    const float far = way.length();
    if (far < 1.0e-4f) return true;
    const Vec3f unit = way * (1.0f / far);
    cp_world* const physics = place->physics();
    const World* const world = place->world();
    if (through_leaves && world != nullptr) {
        return player::length_through_leaves(world->content(), Cells(world->cells()), physics, eye, unit, far, SBG_RAY_SHOT) >= far;
    }
    return player::length(physics, eye, unit, far, SBG_RAY_SHOT) >= far;
}

// The server changes its players at any time, also while a creature is at it: the rows are asked for again when one of them would be another now.
void Roster::fresh() {
    if (host_.fill == nullptr) return;
    int64_t now = 0;
    if (host_.changes != nullptr) {
        now = std::atomic_ref(const_cast<int64_t&>(*host_.changes)).load(std::memory_order_acquire);
        if (filled_at_ == now) return;
    }
    sbg_roster self{shared_from_this()};
    asked(host_.fill(host_.user, &self));
    filled_at_ = now;  // after it: rows that could not be had are asked for again
}

std::optional<sbg_seen> Roster::nearest(const Vec3d& from) {
    if (asks()) {
        sbg_seen s{};
        const double f[3] = {from.x, from.y, from.z};
        return asked(host_.nearest(host_.user, f, &s)) != 0 ? std::optional(s) : std::nullopt;
    }
    fresh();
    const sbg_seen* best = nullptr;
    double least = std::numeric_limits<double>::max();
    for (const sbg_seen& s : rows_) {
        if ((s.flags & SBG_SEEN_TARGET) == 0) continue;
        const double d = squared(s, from);
        if (d < least) {
            least = d;
            best = &s;
        }
    }
    return best == nullptr ? std::nullopt : std::optional(*best);
}

void Roster::within(const Vec3d& from, float radius, const std::function<void(const sbg_seen&)>& each) {
    if (asks()) {
        const double f[3] = {from.x, from.y, from.z};
        std::vector<sbg_seen> found(8);
        for (;;) {
            const auto n = static_cast<size_t>(asked(host_.within(host_.user, f, radius, found.data(), static_cast<int32_t>(found.size()))));
            const bool all = n <= found.size();
            found.resize(n);
            if (all) break;
        }
        for (const sbg_seen& s : found) each(s);
        return;
    }
    fresh();
    for (size_t i = 0; i < rows_.size(); ++i) {
        const sbg_seen s = rows_[i];
        if (distance_squared(at(s), from) <= static_cast<double>(radius * radius)) each(s);
    }
}

std::optional<sbg_seen> Roster::find(int32_t id, const Vec3d& from) {
    if (asks()) {
        const double f[3] = {from.x, from.y, from.z};
        double out[3];
        if (asked(host_.find(host_.user, id, f, out)) == 0) return std::nullopt;
        sbg_seen s{};
        s.id = id;
        s.x = out[0];
        s.y = out[1];
        s.z = out[2];
        return s;
    }
    if (id == SBG_NOBODY) return nearest(from);
    fresh();
    for (const sbg_seen& s : rows_) {
        if (s.id == id) return s;
    }
    return std::nullopt;
}

bool Roster::sees(const living::Place* place, int32_t id, const Vec3d& from, const Vec3d& eye, bool through_leaves) {
    if (asks()) {
        const double f[3] = {from.x, from.y, from.z}, e[3] = {eye.x, eye.y, eye.z};
        return asked(host_.sees(host_.user, id, f, e, through_leaves ? 1 : 0)) != 0;
    }
    const auto s = find(id, from);
    return s && clear(place, eye, {s->x, s->y + SBG_SEEN_CHEST, s->z}, through_leaves);
}

bool Roster::hurt(int32_t id, const Vec3d& from, float amount, float knockback) {
    if (host_.hurt == nullptr) return false;
    if (!asks()) {
        const auto s = find(id, from);
        if (!s || squared(*s, from) > static_cast<double>(SBG_HURT_REACH * SBG_HURT_REACH)) return false;
        id = s->id;
    }
    const double f[3] = {from.x, from.y, from.z};
    return asked(host_.hurt(host_.user, id, f, amount, knockback)) != 0;
}

bool Roster::hit_at(const Vec3d& p, float margin, const sbg_blow& blow, int32_t owner) {
    if (asks()) {
        const double a[3] = {p.x, p.y, p.z};
        return host_.hit_at != nullptr && asked(host_.hit_at(host_.user, a, margin, &blow, owner)) != 0;
    }
    if (host_.hit == nullptr) return false;
    fresh();
    for (const sbg_seen& s : rows_) {
        if ((s.flags & SBG_SEEN_TARGET) != 0 && s.id != owner && inside(s, p, margin)) return asked(host_.hit(host_.user, s.id, &blow, owner)) != 0;
    }
    return false;
}

bool Roster::ignite_at(const Vec3d& p, float margin, float seconds, float per_second) {
    if (asks()) {
        const double a[3] = {p.x, p.y, p.z};
        return host_.ignite_at != nullptr && asked(host_.ignite_at(host_.user, a, margin, seconds, per_second)) != 0;
    }
    if (host_.ignite == nullptr) return false;
    fresh();
    for (const sbg_seen& s : rows_) {
        if (inside(s, p, margin)) return asked(host_.ignite(host_.user, s.id, seconds, per_second)) != 0;
    }
    return false;
}

}  // namespace stonebreak::minds
