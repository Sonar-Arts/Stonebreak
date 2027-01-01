#include "game/things/thing.hpp"

#include "game/java_math.hpp"

#include <algorithm>
#include <cmath>
#include <string>

namespace stonebreak::things {

namespace {

// As Entity.BoundingBox measures them; sums from the front.
double distance_to(const double b[6], const Vec3d& p) {
    const double dx = std::max(0.0, std::max(b[0] - p.x, p.x - b[3]));
    const double dy = std::max(0.0, std::max(b[1] - p.y, p.y - b[4]));
    const double dz = std::max(0.0, std::max(b[2] - p.z, p.z - b[5]));
    return std::sqrt(dx * dx + dy * dy + dz * dz);
}

// Whether the way from a place enters a box before its end.
bool enters(const double b[6], const Vec3d& from, const Vec3d& way) {
    const double o[3] = {from.x, from.y, from.z}, d[3] = {way.x, way.y, way.z};
    double first = 0, last = std::numeric_limits<double>::max();
    for (int i = 0; i < 3; ++i) {
        if (std::fabs(d[i]) < 1e-6) {
            if (o[i] < b[i] || o[i] > b[i + 3]) return false;
            continue;
        }
        const double a = (b[i] - o[i]) / d[i], z = (b[i + 3] - o[i]) / d[i];
        first = std::max(first, std::min(a, z));
        last = std::min(last, std::max(a, z));
        if (first > last) return false;
    }
    return static_cast<float>(first) <= 1.0f;
}

int32_t damage_type(int32_t source) {
    switch (source) {
        case SBG_BY_ARROW: return SBG_PIERCING;
        case SBG_BY_FIRE: return SBG_FIRE;
        case SBG_BY_ARCANE: return SBG_ARCANE;
        default: return SBG_UNTYPED;
    }
}

}  // namespace

// ---- Who is there ---------------------------------------------------------------------------------------------------------------------------

Others::Others(const sbg_around& a) : all_(a.all), named_(a.all == nullptr && a.count != SBG_NONE) {
    for (int32_t i = 0; named_ && i < a.count; ++i) {
        if (a.some[i] != nullptr) some_.emplace_back(a.some[i]);
    }
}

void Others::each(const std::function<bool(Entity&)>& visit) const {
    const auto live = all_ == nullptr ? nullptr : all_->live();
    for (const Ref& e : live != nullptr ? *live : some_) {
        if (!visit(*e)) return;
    }
}

std::vector<Ref> Others::creatures() const {
    if (all_ != nullptr) return all_->find(-1, true, nullptr, -1);
    std::vector<Ref> out;
    std::copy_if(some_.begin(), some_.end(), std::back_inserter(out), [](const Ref& e) { return e->creature(); });
    return out;
}

std::vector<Others::Crossing> Others::between(const Vec3d& from, const Vec3d& to, float margin) const {
    const Vec3d way = to - from;
    double o[3], d[3];
    give(from, o);
    give(way, d);
    std::vector<Crossing> out;
    if (all_ != nullptr) {
        all_->cross(o, d, 1.0f, margin, [&](const Entities::Crossing& c) { out.push_back({Ref(c.entity), c.at}); });
    } else if (named_) {
        const std::vector<Ref> some = creatures();
        std::vector<const Entity*> plain;
        for (const Ref& e : some) plain.push_back(e.get());
        if (plain.empty()) return out;
        living::cross(plain, o, d, 1.0f, margin, [&](size_t i, float at) { out.push_back({some[i], at}); });
    }
    return out;
}

std::vector<sbg_in_area> Others::within(const Vec3d& p, float radius) const {
    if (all_ != nullptr) all_->aim();
    std::vector<sbg_in_area> out;
    for (const Ref& e : creatures()) {
        const ce_body body = e->body(true);
        double box[6];
        if (ce_hit_box(&body, box) != CE_OK) throw Error(std::string("ce_hit_box: ") + ce_last_error());
        const double distance = distance_to(box, p);
        if (!(distance > radius)) out.push_back({e->who(), distance});
    }
    return out;
}

std::vector<Ref> Others::orbs(const Vec3d& p, double within) const {
    if (all_ != nullptr) return all_->find(SBG_LIGHT_ORB, false, &p, within);
    std::vector<Ref> out;
    std::copy_if(some_.begin(), some_.end(), std::back_inserter(out),
                 [&](const Ref& e) { return e->s.type == SBG_LIGHT_ORB && e->alive() && distance(e->at(), p) <= within; });
    return out;
}

bool shoot_orb(const Others& others, const Vec3d& from, const Vec3d& to, float margin, int32_t shooter) {
    if (!others) return false;
    const Vec3d way = to - from, middle = (from + to) * 0.5;
    const double reach = way.length() * 0.5 + SBG_ORB_SIZE + margin;
    for (const Ref& e : others.orbs(middle, reach)) {
        auto* const orb = static_cast<sbg_entity*>(e.get());
        const sbg_orb_state* const values = sbg_orb_values(orb);
        if (values == nullptr || !e->alive() || values->out != 0 || (shooter >= 0 && e->s.owner == shooter)) continue;
        const double half = SBG_ORB_SIZE * 0.5, m = margin;
        const double box[6] = {e->s.x - half - m, e->s.y - half - m, e->s.z - half - m, e->s.x + half + m, e->s.y + half + m, e->s.z + half + m};
        if (enters(box, from, way)) return sbg_orb_put_out(orb) == 1;
    }
    return false;
}

float deal(const sbg_thing_host& host, int32_t owner, Entity& victim, const Hit& hit, bool here) {
    sbg_blow blow{};
    blow.amount = hit.roll.amount;
    blow.crit = hit.roll.crit;
    blow.saved = hit.saved ? 1 : 0;
    blow.source = hit.source;
    blow.damage_type = damage_type(hit.source);
    blow.weapon = hit.weapon;
    blow.kind = hit.weapon == SBG_BLOW_NO_WEAPON ? SBG_KIND_ABILITY : SBG_KIND_MELEE;
    blow.local_credit = here ? 1 : 0;
    const float before = victim.s.health;
    victim.hit(blow);
    const float cost = before - java::max(0, victim.s.health);
    asked(host.dealt(host.user, victim.who(), owner, &blow, cost, victim.alive() ? 0 : 1, here ? 1 : 0));
    return cost;
}

// ---- A thing --------------------------------------------------------------------------------------------------------------------------------

const Content& Thing::content() const {
    if (content_ == nullptr) throw Error("no content");
    return *content_;
}

Around Thing::around() const {
    Around a{};
    a.count = SBG_NONE;
    if (things_.around != nullptr) asked(things_.around(things_.user, who(), &a));
    a.others = Others(a);
    return a;
}

void Thing::showed(int32_t what, float seconds) const {
    if (things_.showed != nullptr) asked(things_.showed(things_.user, who(), what, seconds));
}

int32_t Thing::block(int64_t x, int64_t y, int64_t z) const {
    if (const World* world = place().world()) return world->block({x, y, z});
    return in_world() && things_.block != nullptr ? asked(things_.block(things_.user, who(), x, y, z)) : SBG_NONE;
}

bool Thing::solid(const Vec3d& p) const {
    const int32_t id = block(p);
    const sbg_block* const b = id == SBG_NONE ? nullptr : content().block(id);
    return b != nullptr && b->solid != 0;
}

bool Thing::water(int64_t x, int64_t y, int64_t z) const {
    const int32_t id = block(x, y, z);
    return id != SBG_NONE && (content().rules(id) & SBG_HOLDS_WATER) != 0;
}

sbg_random Thing::chance() {
    return {static_cast<Entity*>(this), [](void* user, int32_t bound) { return static_cast<Entity*>(user)->next_int(bound); },
            [](void* user) { return static_cast<Entity*>(user)->next_float(); }};
}

sbg_hit Thing::attack(const sbg_dice& dice) {
    const sbg_random own = chance();
    return combat::attack(dice, 0, own);
}

double next_double(const sbg_random& random) {
    // nextInt of a power of two gives the highest bits of a roll, as next(26) and next(27) do.
    const int64_t high = static_cast<int64_t>(random.next_int(random.user, 1 << 26)) << 27;
    return static_cast<double>(high + random.next_int(random.user, 1 << 27)) * 0x1.0p-53;
}

}  // namespace stonebreak::things
