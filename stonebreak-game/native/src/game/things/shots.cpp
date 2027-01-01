// What is shot: arrows, balls of fire, the bolts of spells. None of them can skip a thin block or a creature between two ticks: what is asked for is the
// whole way of a tick, or short pieces of it.
#include "game/things/thing.hpp"

#include "game/dice.hpp"
#include "game/figures/turning.hpp"
#include "game/java.hpp"
#include "game/java_math.hpp"
#include "game/minds/roster.hpp"

#include <algorithm>
#include <cmath>
#include <optional>
#include <string>

namespace stonebreak::things {

namespace {

using living::Origin;

constexpr uint32_t kMask = SBG_STOPS_PROJECTILE;
constexpr float kPiece = 0.25f;  // of a way that is gone in pieces

// What a player takes: how much of him is armour is the server's to say.
sbg_blow blow_of(const sbg_hit& hit) {
    sbg_blow b{};
    b.amount = hit.amount;
    b.crit = hit.crit;
    return b;
}

class Shot : public Thing {
public:
    using Thing::Thing;
    sbg_flight_state v{};

    bool seen() {
        if (!has_last_) {
            last_ = at();
            has_last_ = true;
            began();
            return false;
        }
        return came(last_);
    }

protected:
    void head(const Vec3f& way) {
        v.head_x = way.x;
        v.head_y = way.y;
        v.head_z = way.z;
        v.has_heading = 1;
    }
    virtual void began() {}
    virtual bool came(Vec3d& last) {
        const auto bx = static_cast<float>(last.x - s.x), by = static_cast<float>(last.y - s.y), bz = static_cast<float>(last.z - s.z);
        last = at();
        const auto length = static_cast<float>(std::sqrt(static_cast<double>(bx * bx + by * by + bz * bz)));
        if (!(length > 1e-3f)) return false;
        head({-bx / length, -by / length, -bz / length});
        return true;
    }
    Vec3f way() const { return {v.dir_x, v.dir_y, v.dir_z}; }
    void aim(const Vec3f& way) {
        v.dir_x = way.x;
        v.dir_y = way.y;
        v.dir_z = way.z;
    }

private:
    Vec3d last_;
    bool has_last_ = false;
};

// ---- An arrow: the world moves it, and here it is asked what it flew through since ----------------------------------------------------------------

constexpr float kArrowSeconds = 10.0f;
constexpr float kArrowMargin = 0.1f;
constexpr float kPlayerMargin = 0.4f;  // of a creature's arrow
constexpr float kDrawBonus = 6;
constexpr float kLift = 30.0f;  // against most of its weight: it flies in a shallow arc
constexpr sbg_dice kArrowDice = {1, 8, 0};
constexpr float kPlayerWidth = 0.6f, kPlayerHeight = 1.8f;

class Arrow final : public Shot {
public:
    Arrow(const sbg_entity_desc& desc, const sbg_thing_host& host, const Vec3f& velocity)
        : Shot(desc, host, nullptr), launched_(velocity.length()), last_(at()) {
        s.vx = velocity.x;
        s.vy = velocity.y;
        s.vz = velocity.z;
        size(0.05f, 0.05f, 0.5f);
        s.yaw = turning::yaw_toward(velocity.x, velocity.z);
        scale(0.15f, 0.15f, 0.5f);
    }

    void fired_by(Entity* shooter, const sbg_dice& dice) {
        shooter_ = Ref(shooter);
        dice_ = dice;
    }

    int32_t tick(float seconds) override {
        live(seconds);
        return SBG_LIVED;
    }

private:
    void live(float seconds) {
        s.age += seconds;
        if (s.age > kArrowSeconds || struck_block()) {
            s.alive = 0;
            return;
        }
        const Around a = around();
        shoot_orb(a.others, last_, at(), kArrowMargin, s.owner);
        if (shooter_ ? strike_player(a) || strike_creature(a) : strike(a)) {
            s.alive = 0;
            return;
        }
        last_ = at();
        s.vy += kLift * seconds;
    }

    // Anything with a surface, or water, from where it was to where its tip is.
    bool struck_block() {
        const Vec3f speed{s.vx, s.vy, s.vz};
        if (!(speed.length_squared() > 0)) return false;
        cp_world* const physics = place().physics();
        if (physics == nullptr) return false;
        const Vec3d tip = at() + static_cast<Vec3d>(speed.normalized() * (s.length * 0.5f));
        const Vec3d path = tip - last_;
        const double length = path.length();
        if (!(length > 0)) return false;
        const Origin o(physics);
        const double from[3] = {last_.x - o.x, last_.y - o.y, last_.z - o.z}, way[3] = {path.x, path.y, path.z};
        cp_hit hit{};
        return cp_raycast(physics, from, way, length, kMask, SBG_FLUID_WATER, &hit) == 1;
    }

    bool strike_player(const Around& a) {
        if (minds::Roster* const players = place().roster()) return players->hit_at(at(), kPlayerMargin, blow_of(attack(dice_)), SBG_NOBODY);
        if (a.local == 0) return false;
        const float half = kPlayerWidth * 0.5f + kPlayerMargin;
        const bool inside = std::fabs(s.x - a.feet[0]) <= half && std::fabs(s.z - a.feet[2]) <= half && s.y >= a.feet[1] - kPlayerMargin &&
                            s.y <= a.feet[1] + kPlayerHeight + kPlayerMargin;
        if (inside) asked(things().hit_local(things().user, who(), attack(dice_).amount));
        return inside;
    }

    // Whoever else is in its way: what it was shot at, or a cow that walked there. None of the shooter's own.
    bool strike_creature(const Around& a) {
        for (const auto& c : a.others.between(last_, at(), kArrowMargin)) {
            if (c.entity.get() == shooter_.get() || asked(things().spares(things().user, who(), c.entity->who())) != 0) continue;
            const Vec3d from = shooter_->at();
            sbg_blow blow{};
            blow.amount = attack(dice_).amount;
            blow.source = SBG_BY_MOB;
            blow.damage_type = SBG_PIERCING;
            blow.weapon = SBG_BLOW_NO_WEAPON;
            blow.kind = SBG_KIND_ABILITY;
            blow.from_known = 1;
            blow.from_x = from.x;
            blow.from_y = from.y;
            blow.from_z = from.z;
            c.entity->hit(blow);
            return true;
        }
        return false;
    }

    bool strike(const Around& a) {
        if (!a.others) return false;
        const float drawn = launched_ > 0 ? java::min(launched_ / SBG_ARROW_FASTEST, 1.0f) : 0.0f;
        const sbg_dice dice = dice::plus(kArrowDice, static_cast<float>(java::round(kDrawBonus * drawn)));
        const auto met = a.others.between(last_, at(), kArrowMargin);
        if (!met.empty()) {
            deal(things(), s.owner, *met.front().entity, {attack(dice), false, SBG_BY_ARROW}, a.here != 0);
            return true;
        }
        // Another player, where players may hurt each other.
        minds::Roster* const players = place().roster();
        return players != nullptr && s.owner >= 0 && players->hit_at(at(), kArrowMargin, blow_of(attack(dice)), s.owner);
    }

    void began() override {
        const double yaw = java::to_radians(s.yaw);
        head({static_cast<float>(-java::sin(yaw)), 0, static_cast<float>(-java::cos(yaw))});
    }

    bool came(Vec3d& last) override {
        const Vec3f moved{static_cast<float>(s.x - last.x), static_cast<float>(s.y - last.y), static_cast<float>(s.z - last.z)};
        if (!(moved.x * moved.x + moved.y * moved.y + moved.z * moved.z > 1.0e-3f * 1.0e-3f)) return false;
        head(moved.normalized());
        last = at();
        return true;
    }

    const float launched_;
    Vec3d last_;
    Ref shooter_;
    sbg_dice dice_ = {0, 1, 0};
};

// ---- A ball of fire --------------------------------------------------------------------------------------------------------------------------

constexpr float kBoltMargin = 0.15f;
constexpr float kBoltLingers = 0.75f;  // as long as its particles live

class Bolt final : public Shot {
public:
    Bolt(const sbg_entity_desc& desc, const sbg_thing_host& host, const Content& content, const sbg_bolt_desc& bolt) : Shot(desc, host, &content), is_(bolt) {
        aim(floats(bolt.direction).normalized());
        size(0.3f, 0.3f, 0.3f);
        s.yaw = turning::yaw_toward(v.dir_x, v.dir_z);
        scale(0.3f, 0.3f, 0.3f);
    }

    int32_t tick(float seconds) override {
        live(seconds);
        return SBG_LIVED_MOVED;
    }

    void burst() {
        if (v.spent != 0) return;
        v.spent = 1;
        if (drawn()) showed(SBG_SHOWED_BURST, 0);
    }

private:
    void live(float seconds) {
        s.age += seconds;
        rest();
        s.on_ground = 0;
        if (v.spent != 0) {
            v.since += seconds;
            if (v.since >= kBoltLingers || s.age > is_.seconds + 2.0f) s.alive = 0;
            return;
        }
        if (s.age > is_.seconds) {
            burst();
            return;
        }
        const Around a = around();
        if (is_.at_players != 0) bend(seconds);
        const float travel = is_.speed * seconds;
        head(way());
        if (!fly(a, travel)) return;
        if (drawn()) showed(SBG_SHOWED_FLIGHT, seconds);
    }

    // Its box against all that has a shape, and its middle against water. False: it is over.
    bool fly(const Around& a, float travel) {
        const Vec3d from = at();
        float reach = 1.0f;  // the part of the way that is free
        bool hit_block = false;
        cp_hit hit{};
        int32_t struck = 0;
        cp_world* const physics = travel > 0 ? place().physics() : nullptr;
        if (physics != nullptr) {
            const Origin o(physics);
            const Vec3d end = along(from, travel, way());
            const double f[3] = {from.x - o.x, from.y - o.y, from.z - o.z}, t[3] = {end.x - o.x, end.y - o.y, end.z - o.z};
            if (cp_sweep(physics, f, t, kBoltMargin, kBoltMargin, kBoltMargin, kMask, &hit) == 1) {
                reach = static_cast<float>(hit.distance);
                hit_block = true;
                struck = block(hit.x, hit.y, hit.z);
            }
            const double d[3] = {v.dir_x, v.dir_y, v.dir_z};
            if (cp_raycast(physics, f, d, travel, 0, SBG_FLUID_WATER, &hit) == 1 && hit.distance / travel < reach) {
                reach = static_cast<float>(hit.distance / travel);
                hit_block = false;  // the water first
            }
        }
        if (hit_block && passes(struck)) return !fly_through(a, travel);
        const Vec3d stop = along(from, travel * reach, way());
        shoot_orb(a.others, from, stop, kBoltMargin, s.owner);
        const bool struck_someone = strike(a, from, stop);
        put(stop);
        if (!struck_someone && !(reach < 1.0f)) return true;
        burst();
        return false;
    }

    // Through what one sweep would stop at, in pieces. True: it is over.
    bool fly_through(const Around& a, float travel) {
        for (float left = travel; left > 0 && v.spent == 0;) {
            const float piece = java::min(kPiece, left);
            left -= piece;
            const Vec3d from = at(), to = along(from, piece, way());
            const int32_t there = block(to);
            if (there != SBG_NONE && !passes(there)) {
                burst();
                return true;
            }
            shoot_orb(a.others, from, to, kBoltMargin, s.owner);
            const bool struck = strike(a, from, to);
            put(to);
            if (struck) {
                burst();
                return true;
            }
        }
        return false;
    }

    bool passes(int32_t block) const {
        if (block == SBG_NONE) return false;
        return !stops_shots(block) || (is_.through_leaves != 0 && (content().rules(block) & SBG_LEAVES) != 0);
    }

    bool strike(const Around& a, const Vec3d& from, const Vec3d& to) {
        if (is_.at_players != 0) {
            minds::Roster* const players = place().roster();
            if (players == nullptr || !players->hit_at(to, is_.reach, blow_of(attack(is_.dice)), SBG_NOBODY)) return false;
            players->ignite_at(to, is_.reach, is_.burn_seconds, is_.burn_per_second);
            return true;
        }
        const auto met = a.others.between(from, to, kBoltMargin);
        if (met.empty()) return false;
        deal(things(), s.owner, *met.front().entity, {attack(is_.dice), false, SBG_BY_FIRE}, a.here != 0);
        return true;
    }

    void bend(float seconds) {
        minds::Roster* const players = s.age > is_.bends_seconds ? nullptr : place().roster();
        const std::optional<sbg_seen> target = players == nullptr ? std::nullopt : players->find(is_.victim, at());
        if (!target) return;
        const Vec3f to{static_cast<float>(target->x - s.x), static_cast<float>(target->y + SBG_SEEN_CHEST - s.y), static_cast<float>(target->z - s.z)};
        if (to.length_squared() < 1.0e-4f) return;
        float turned[3], goal[3];
        give(way(), turned);
        give(to.normalized(), goal);
        sbg_turn_toward(turned, goal, static_cast<float>(java::to_radians(is_.bends_degrees)) * seconds);
        aim(floats(turned));
    }

    const sbg_bolt_desc is_;
};

// ---- A spell's bolt --------------------------------------------------------------------------------------------------------------------------

constexpr float kRuneMargin = 0.125f;
constexpr float kRuneLingers = 0.25f;  // so that everybody sees where it landed
constexpr float kRuneSlack = 1.0f;

class RuneBolt final : public Shot {
public:
    RuneBolt(const sbg_entity_desc& desc, const sbg_thing_host& host, const Content& content, const sbg_rune_bolt_desc& bolt)
        : Shot(desc, host, &content), is_(bolt) {
        aim(floats(bolt.direction).normalized());
        size(0.25f, 0.25f, 0.25f);
        s.yaw = turning::yaw_toward(v.dir_x, v.dir_z);
        scale(0.25f, 0.25f, 0.25f);
    }

    int32_t tick(float seconds) override {
        live(seconds);
        return SBG_LIVED_MOVED;
    }

private:
    void live(float seconds) {
        s.age += seconds;
        rest();
        s.on_ground = 0;
        if (v.spent != 0) {
            v.since += seconds;
            if (v.since >= kRuneLingers) s.alive = 0;
            return;
        }
        const Around a = around();
        if (s.age > is_.range / is_.speed + kRuneSlack) {
            land(a, nullptr);
            return;
        }
        for (float left = is_.speed * seconds; left > 0 && alive();) {
            const float piece = java::min(kPiece, left);
            left -= piece;
            const Vec3d from = at(), next = along(from, piece, way());
            const int32_t there = block(next);
            // One who stands at a wall is reached before the wall is.
            if (cross(a, from, next, piece)) return;
            if (stops_shots(there)) {
                land(a, nullptr);
                return;
            }
            shoot_orb(a.others, from, next, 0, s.owner);
            put(next);
            v.flown += piece;
            if (v.flown >= is_.range) {
                land(a, nullptr);
                return;
            }
        }
    }

    // True: it landed in one of them.
    bool cross(const Around& a, const Vec3d& from, const Vec3d& next, float piece) {
        if (!a.others) return false;
        auto met = a.others.between(from, next, kRuneMargin);
        std::erase_if(met, [&](const auto& c) { return std::find(through_.begin(), through_.end(), c.entity->who()) != through_.end(); });
        for (const auto& c : met) {
            const int64_t creature = c.entity->who();
            if (asked(things().meets(things().user, who(), creature)) == 0) continue;
            if (static_cast<int32_t>(through_.size()) >= is_.pierces) {
                put(from + (next - from) * static_cast<double>(c.at));
                v.flown += piece * c.at;
                land(a, c.entity.get());
                return true;
            }
            through_.push_back(creature);
            asked(things().pierced(things().user, who(), creature, v.flown));
        }
        return false;
    }

    void land(const Around& a, const Entity* struck) {
        v.spent = 1;
        std::vector<sbg_in_area> reached;
        if (is_.radius > 0 && a.others) reached = a.others.within(at(), is_.radius);
        asked(things().landed(things().user, who(), struck == nullptr ? int64_t{SBG_NONE} : struck->who(), v.flown, reached.data(),
                              a.others ? static_cast<int32_t>(reached.size()) : SBG_NONE));
    }

    const sbg_rune_bolt_desc is_;
    std::vector<int64_t> through_;
};

}  // namespace
}  // namespace stonebreak::things

using namespace stonebreak;
using namespace stonebreak::things;
using abi::guard;
using abi::need;

sbg_entity* sbg_arrow_create(const sbg_entity_desc* desc, const sbg_thing_host* host, const float velocity[3]) {
    return guard(nullptr, [&]() -> sbg_entity* { return new Arrow(need(desc, "description"), need(host, "host of the thing"), floats(&need(velocity, "velocity"))); });
}
int32_t sbg_arrow_fired_by(sbg_entity* arrow, sbg_entity* shooter, const sbg_dice* dice) {
    return guard(SBG_ERROR, [&] {
        need(dynamic_cast<Arrow*>(arrow), "arrow").fired_by(shooter, need(dice, "dice"));
        return SBG_OK;
    });
}
sbg_entity* sbg_bolt_create(const sbg_entity_desc* desc, const sbg_thing_host* host, sbg_content* content, const sbg_bolt_desc* bolt) {
    return guard(nullptr, [&]() -> sbg_entity* {
        return new Bolt(need(desc, "description"), need(host, "host of the thing"), need(content, "content").content, need(bolt, "bolt"));
    });
}
int32_t sbg_bolt_burst(sbg_entity* e) {
    return guard(SBG_ERROR, [&] {
        need(dynamic_cast<Bolt*>(e), "bolt").burst();
        return SBG_OK;
    });
}
sbg_entity* sbg_rune_bolt_create(const sbg_entity_desc* desc, const sbg_thing_host* host, sbg_content* content, const sbg_rune_bolt_desc* bolt) {
    return guard(nullptr, [&]() -> sbg_entity* {
        return new RuneBolt(need(desc, "description"), need(host, "host of the thing"), need(content, "content").content, need(bolt, "bolt"));
    });
}

sbg_flight_state* sbg_flight_values(sbg_entity* e) {
    auto* const shot = dynamic_cast<Shot*>(e);
    return shot == nullptr ? nullptr : &shot->v;
}
int32_t sbg_flight_seen(sbg_entity* e) {
    auto* const shot = dynamic_cast<Shot*>(e);
    return shot != nullptr && shot->seen() ? 1 : 0;
}

void sbg_turn_toward(float way[3], const float goal[3], float radians) {
    const Vec3f from = floats(way), to = floats(goal);
    float cos = from.dot(to) / static_cast<float>(std::sqrt(static_cast<double>(from.length_squared() * to.length_squared())));
    cos = cos < 1 ? cos : 1;
    cos = cos > -1 ? cos : -1;
    const auto angle = static_cast<float>(java::acos(static_cast<double>(cos)));
    if (angle <= radians || angle < 1.0e-5f) {
        give(to, way);
        return;
    }
    // So much of the gap between them as it may close.
    const float t = radians / angle;
    const auto sine = [](float v) { return static_cast<float>(java::sin(static_cast<double>(v))); };
    const float sin = sine(angle);
    const float a = sine((1.0f - t) * angle) / sin, b = sine(t * angle) / sin;
    give(Vec3f{from.x * a + to.x * b, from.y * a + to.y * b, from.z * a + to.z * b}.normalized(), way);
}

int32_t sbg_thing_deal(const sbg_thing_host* host, int32_t owner, sbg_entity* victim, const sbg_hit* hit, int32_t saved, int32_t source, int32_t weapon, int32_t here,
                       float* cost) {
    return guard(SBG_ERROR, [&] {
        const float lost = deal(need(host, "host"), owner, need(victim, "victim"), {need(hit, "hit"), saved != 0, source, weapon}, here != 0);
        if (cost != nullptr) *cost = lost;
        return SBG_OK;
    });
}
