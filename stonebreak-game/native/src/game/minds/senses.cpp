#include "game/minds/senses.hpp"

#include "game/java_math.hpp"
#include "game/json.hpp"
#include "game/living/entities.hpp"
#include "game/living/types.hpp"
#include "game/minds/around.hpp"
#include "stonebreak/player.h"

#include <algorithm>
#include <cmath>
#include <iterator>
#include <limits>
#include <string>

namespace stonebreak::minds {

using living::asked;
using living::Entity;

namespace {

constexpr float kPeriod = 1.0f / SBG_LOOKS_A_SECOND;
constexpr float kMargin = 8.0f;          // past everything it could notice
constexpr float kBlowFrom = 4.0f;        // who stands so near to where a blow came from did it

Vec3d at(const sbg_seen& s) { return {s.x, s.y, s.z}; }
float far(const Vec3d& a, const Vec3d& b) { return static_cast<float>(distance(a, b)); }

struct Named {
    std::string_view name;
    float sbg_sharpness::*value;
};
constexpr Named kNumbers[] = {{"visionRange", &sbg_sharpness::sight},
                              {"fovDeg", &sbg_sharpness::cone},
                              {"sideVisionFactor", &sbg_sharpness::aside},
                              {"darkVisionFloor", &sbg_sharpness::night},
                              {"darkRangeMult", &sbg_sharpness::night_sight},
                              {"hearingRange", &sbg_sharpness::ears},
                              {"suspicionThreshold", &sbg_sharpness::suspicious_at},
                              {"alarmThreshold", &sbg_sharpness::alarmed_at},
                              {"sightGain", &sbg_sharpness::sight_gain},
                              {"hearGain", &sbg_sharpness::ear_gain},
                              {"eventGain", &sbg_sharpness::noise_gain},
                              {"decayPerSec", &sbg_sharpness::calm},
                              {"shoutRange", &sbg_sharpness::shout},
                              {"memorySeconds", &sbg_sharpness::memory}};
constexpr std::string_view kStates[] = {"unaware", "suspicious", "alerted", "searching"};

float number(const std::string& name, const Json& v) {
    if (!v.is_number()) throw Error("perception profiles: " + name + " is no number");
    return v.as_float();
}

sbg_sharpness read_one(const std::string& type, const Json& o) {
    if (!o.is_object()) throw Error("perception profiles: " + type + " is no object");
    sbg_sharpness out{};
    for (const auto& [name, value] : o.members()) {
        if (name == "alertness") {
            for (const auto& [state, times] : value.members()) {
                const auto* const s = std::find(std::begin(kStates), std::end(kStates), state);
                if (s == std::end(kStates)) throw Error("perception profiles: " + type + " has no state " + state);
                out.eager[s - std::begin(kStates)] = number(state, times);
            }
            continue;
        }
        const auto* const n = std::find_if(std::begin(kNumbers), std::end(kNumbers), [&](const Named& k) { return k.name == name; });
        if (n == std::end(kNumbers)) throw Error("perception profiles: " + type + " has an unknown " + name);
        out.*(n->value) = number(name, value);
    }
    if (!o["alertness"].is_object()) throw Error("perception profiles: " + type + " has no alertness");
    return out;
}

}  // namespace

sbg_sharpness plain_sharpness() {
    return {16, 90, 0, 1, 1, SBG_LOUD_EARS, 35, 100, 60, 18, 18, 12, 0, 10, {1, 1, 1, 1}};
}

void read_sharpness(std::string_view json, sbg_sharpness* out, int32_t* named) {
    std::fill(named, named + SBG_ENTITY_TYPES, 0);
    const Json all = Json::parse(json);
    for (const auto& [name, profile] : all.members()) {
        if (name.starts_with('_')) continue;  // a comment
        int32_t type = 0;
        while (type < SBG_ENTITY_TYPES && name != living::type_of(type)->id) ++type;
        if (type == SBG_ENTITY_TYPES) throw Error("perception profiles: no creature is called " + name);
        out[type] = read_one(name, profile);
        named[type] = 1;
    }
}

Senses::Senses(Entity& self, const sbg_sharpness& sharpness, const sbg_senses_host* host, std::shared_ptr<Roster> roster, Noises* noises)
    : self_(self), sharp_(sharpness), host_(host != nullptr ? *host : sbg_senses_host{}), roster_(std::move(roster)), noises_(noises) {
    v_.player = SBG_NOBODY;
    v_.light = 1;
}

void Senses::remember(const Vec3d& p) {
    v_.x = p.x;
    v_.y = p.y;
    v_.z = p.z;
    v_.known = 1;
}

// ---- Looking around -------------------------------------------------------------------------------------------------------------------------

void Senses::tick(float seconds) {
    if (!self_.alive()) return;
    hoarse_ = java::max(0, hoarse_ - seconds);
    since_look_ += seconds;
    if (since_look_ + 1e-6f >= kPeriod) {
        look_around(since_look_);
        since_look_ = 0;
    }
}

// Everybody near enough, and whom it notices fastest is the one it is after: a quiet player beside it does not hide a loud one further off.
void Senses::look_around(float seconds) {
    std::optional<Noticed> best;
    if (Roster* const players = roster()) players->within(self_.at(), reach(), [&](const sbg_seen& who) { weigh(who, best); });
    Vec3d noise_at;
    const float noise = listen(noise_at);

    const float eager = sharp_.eager[v_.state];
    float rate = java::max(0, best ? best->rate : -1.0f) * eager;
    const bool noticed = rate > 0 || noise > 0;
    if (noticed) {
        v_.meter += rate * seconds + noise * eager;
    } else {
        rate = -sharp_.calm;
        v_.meter += rate * seconds;
    }
    v_.meter = java::max(0, java::min(SBG_METER_MOST, v_.meter));

    const float vision = best ? best->vision : 0, hearing = best ? best->hearing : 0;
    if (vision > 0 || hearing > 0) {
        v_.player = best->who.id;
        remember(at(best->who));
    } else if (noise > 0) {
        remember(noise_at);
    }

    decide(seconds, vision > 0, noticed);
    v_.meter_then = v_.meter;
    v_.rate = rate;
    v_.vision = vision;
    v_.hearing = hearing;
    v_.light = best ? best->light : 1;
    v_.range = best ? best->range : 0;
    v_.memory = v_.state == SBG_SEARCHING ? searching_left_ : 0;
}

// Of those it does not notice at all the nearest is kept, so that one can see what it has to go by.
void Senses::weigh(const sbg_seen& who, std::optional<Noticed>& best) const {
    Noticed n;
    n.who = who;
    const float distance = far(self_.at(), at(who));
    n.light = light_at(at(who));
    n.range = range_at(n.light);
    n.vision = vision(who, distance, n.light, n.range);
    n.hearing = sharp_.ear_gain * loud_strength(who.loudness, distance, sharp_.ears);
    n.rate = (n.vision + n.hearing) * stealth_factor(who.stealth);
    if (n.rate > (best ? best->rate : -1.0f) || (best && n.rate == best->rate && distance < far(self_.at(), at(best->who)))) best = n;
}

// Farther than this nobody can be noticed.
float Senses::reach() const { return java::max(sharp_.sight * java::max(1, sharp_.night_sight), sharp_.ears) + kMargin; }

float Senses::light_at(const Vec3d& p) const { return host_.light != nullptr ? host_.light(host_.user, p.x, p.y, p.z) : light(self_.place(), p); }

float Senses::range_at(float light) const {
    const float dark = 1.0f - java::max(0, java::min(1, light));
    return sharp_.sight * (1.0f + (sharp_.night_sight - 1.0f) * dark);
}

float Senses::vision(const sbg_seen& who, float distance, float light, float range) const {
    if (distance >= range) return 0;
    const float angle = beside(at(who));
    if (angle <= 0 || !sees(at(who))) return 0;
    const float v = sharp_.sight_gain * (1.0f - distance / range) * angle * java::max(light, sharp_.night);
    return (who.flags & SBG_SEEN_STEALTHED) != 0 ? v * SBG_STEALTH_SIGHT : v;
}

float Senses::beside(const Vec3d& p) const {
    const Vec3d me = self_.at();
    const auto dx = static_cast<float>(p.x - me.x), dz = static_cast<float>(p.z - me.z);
    const float length = std::sqrt(dx * dx + dz * dz);
    if (length < 0.01f) return 1;  // on top of it
    const Vec3f front = self_.front();
    const float cos = (front.x * dx + front.z * dz) / length;
    const auto degrees = static_cast<float>(java::to_degrees(java::acos(static_cast<double>(java::max(-1, java::min(1, cos))))));
    if (degrees <= sharp_.cone * 0.5f) return 1;
    return degrees <= SBG_SIDE_LIMIT ? sharp_.aside : 0;
}

// From its eyes to the middle of him.
bool Senses::sees(const Vec3d& p) const {
    const Vec3d me = self_.at();
    const Vec3d eye = {me.x, me.y + self_.type().height * 0.9f, me.z};
    return clear(&self_.place(), eye, {p.x, p.y + SBG_PLAYER_HEIGHT * 0.5f, p.z}, false);
}

// The loudest one and not all together: a blow and the death it was are one commotion.
float Senses::listen(Vec3d& where) {
    Noises* const heard = noises();
    if (heard == nullptr) return 0;
    const int64_t latest = heard->latest();
    if (!heard_) {
        heard_ = latest;
        return 0;
    }
    float loudest = 0;
    heard->since(*heard_, [&](const sbg_noise& n) {
        if (n.source == self_.who()) return;
        const float s = loud_strength(n.loudness, far(self_.at(), {n.x, n.y, n.z}), sharp_.ears);
        if (s > loudest) {
            loudest = s;
            where = {n.x, n.y, n.z};
        }
    });
    heard_ = latest;
    return sharp_.noise_gain * loudest;
}

// ---- What it makes of it --------------------------------------------------------------------------------------------------------------------

void Senses::decide(float seconds, bool saw, bool noticed) {
    switch (v_.state) {
        case SBG_ALERTED:
            if (noticed) {
                nothing_for_ = 0;
            } else if ((nothing_for_ += seconds) >= SBG_LOST_SECONDS) {
                searching_left_ = sharp_.memory;
                become(SBG_SEARCHING, false);
            }
            break;
        case SBG_SEARCHING:
            if (saw) {
                v_.meter = java::max(v_.meter, sharp_.alarmed_at);
                become(SBG_ALERTED, false);
            } else {
                searching_left_ = noticed ? sharp_.memory : searching_left_ - seconds;
                if (searching_left_ <= 0) {
                    v_.meter = 0;
                    v_.known = 0;
                    v_.player = SBG_NOBODY;
                    become(SBG_UNAWARE, false);
                }
            }
            break;
        default: become(v_.meter >= sharp_.alarmed_at ? SBG_ALERTED : v_.meter >= sharp_.suspicious_at ? SBG_SUSPICIOUS : SBG_UNAWARE, false); break;
    }
}

void Senses::become(int32_t state, bool by_shout) {
    if (state == v_.state) return;
    const int32_t before = v_.state;
    v_.state = state;
    if (state == SBG_ALERTED) {
        nothing_for_ = 0;
        self_.cure(SBG_EFFECT_FLAT_FOOTED);  // nobody takes it by surprise now
        // Who was told does not tell on: one sighting would go across the whole land.
        if (!by_shout && sharp_.shout > 0 && v_.known != 0 && hoarse_ <= 0) shout();
    }
    if (host_.changed != nullptr) asked(host_.changed(host_.user, before, state, by_shout ? 1 : 0));
}

void Senses::shout() {
    hoarse_ = SBG_SHOUT_SECONDS;
    const Vec3d where = {v_.x, v_.y, v_.z};
    const int32_t player = v_.player;
    if (host_.shout != nullptr) {
        const double p[3] = {where.x, where.y, where.z};
        asked(host_.shout(host_.user, p, player, sharp_.shout));
        return;
    }
    if (self_.in == nullptr) return;
    const Vec3d here = self_.at();
    for (const living::Ref& e : self_.in->find(-1, false, &here, static_cast<double>(sharp_.shout))) {
        if (e.get() == &self_ || e->s.type != self_.s.type) continue;
        if (const std::shared_ptr<Senses> others = e->senses) others->told(where, player);
    }
}

// ---- What happens to it ---------------------------------------------------------------------------------------------------------------------

void Senses::attacked(const Vec3d* from) {
    if (!self_.alive()) return;
    v_.meter = SBG_METER_MOST;
    remember(from != nullptr ? *from : self_.at());
    if (from != nullptr) v_.player = standing_at(*from);
    nothing_for_ = 0;
    become(SBG_ALERTED, false);
}

void Senses::told(const Vec3d& where, int32_t player) {
    if (!self_.alive() || v_.state == SBG_ALERTED) return;
    if (const auto seen = in_sight()) {
        v_.meter = SBG_METER_MOST;
        v_.player = seen->id;
        remember(at(*seen));
        nothing_for_ = 0;
        become(SBG_ALERTED, true);
        return;
    }
    v_.player = player;
    remember(where);
    if (v_.state == SBG_SEARCHING) {
        searching_left_ = sharp_.memory;  // and goes on over there
    } else {
        v_.meter = java::max(v_.meter, sharp_.suspicious_at);
        become(SBG_SUSPICIOUS, true);
    }
}

std::optional<sbg_seen> Senses::in_sight() const {
    std::optional<sbg_seen> seen;
    Roster* const players = roster();
    if (players == nullptr) return seen;
    players->within(self_.at(), reach(), [&](const sbg_seen& who) {
        const float light = light_at(at(who));
        if (!seen && vision(who, far(self_.at(), at(who)), light, range_at(light)) > 0) seen = who;
    });
    return seen;
}

int32_t Senses::standing_at(const Vec3d& p) const {
    int32_t id = SBG_NOBODY;
    float least = std::numeric_limits<float>::max();
    Roster* const players = roster();
    if (players == nullptr) return id;
    players->within(p, kBlowFrom, [&](const sbg_seen& who) {
        const auto d = static_cast<float>(distance_squared(at(who), p));
        if (d < least) {
            least = d;
            id = who.id;
        }
    });
    return id;
}

}  // namespace stonebreak::minds
