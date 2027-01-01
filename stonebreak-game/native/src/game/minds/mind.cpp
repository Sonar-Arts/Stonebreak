#include "game/minds/mind.hpp"

#include "game/living/entities.hpp"
#include "game/minds/around.hpp"
#include "game/minds/senses.hpp"

#include <algorithm>
#include <limits>
#include <numeric>
#include <string>

namespace stonebreak::living {

// An entity forgets them when it goes; they never ask it for anything then.
void Entity::think(float seconds) {
    if (const auto with = senses) with->tick(seconds);
    if (const auto with = mind) with->tick(seconds);
}

// Nothing in the air slows it but this; it stays solid, and slides along what it meets.
void Entity::glide(float seconds) {
    int32_t stopped[2];
    fly(seconds, stopped);
    s.blocked_across = stopped[0];
    s.blocked_up = stopped[1];
    constexpr float kDamping = 0.99f;
    s.vx *= kDamping;
    s.vy *= kDamping;
    s.vz *= kDamping;
}

}  // namespace stonebreak::living

namespace stonebreak::minds {

using living::asked;
using living::Entity;

namespace {

constexpr float kFar = std::numeric_limits<float>::max();
constexpr float kScanEvery = 0.25f;
constexpr float kFacing = 360.0f;  // turned in a second, by one that closes in

}  // namespace

bool once(int32_t behaviour) {
    switch (behaviour) {
        case SBG_MOB_WING_FLAP:
        case SBG_MOB_STAB:
        case SBG_MOB_SMASH:
        case SBG_MOB_DRAW_BOW:
        case SBG_MOB_RELEASE_BOW:
        case SBG_MOB_PEEK:
        case SBG_MOB_JERK_BACK:
        case SBG_MOB_WOOSH:
        case SBG_MOB_CAST:
        case SBG_MOB_SCRATCH:
        case SBG_MOB_DISSOLVE:
        case SBG_MOB_PECK:
        case SBG_MOB_THREAT: return true;  // the wings beat once, then they are held
        default: return false;
    }
}

Mind::Mind(Entity* self, std::shared_ptr<Roster> roster) : self_(self), roster_(std::move(roster)) {
    s.prefers = SBG_NOBODY;
    s.way = SBG_WAY_NONE;
}

Entity& Mind::self() const {
    if (self_ == nullptr) throw Error("this mind has no body");
    return *self_;
}
Roster* Mind::roster() const { return roster_ != nullptr ? roster_.get() : self().place().roster(); }

Legs& Mind::legs() const {
    if (legs_ == nullptr) throw Error("nobody said how this mind steers");
    return *legs_;
}
Wings& Mind::wings() const {
    if (wings_ == nullptr) throw Error("this mind has no wings");
    return *wings_;
}
const Route* Mind::route(bool air) const { return air ? (wings_ == nullptr ? nullptr : &wings_->route) : legs_ == nullptr ? nullptr : &legs_->route; }

void Mind::steer(float turn, float hop_speed, float hop_seconds) { legs_ = std::make_unique<Legs>(self(), s, turn, hop_speed, hop_seconds); }
void Mind::walk(const sbg_walk* walk) { legs().walk(walk != nullptr ? *walk : walk_of(self(), false)); }
void Mind::fly(const sbg_wings& wings) { wings_ = std::make_unique<Wings>(self(), s, wings); }

// ---- What it chooses ------------------------------------------------------------------------------------------------------------------------

void Mind::behave(const sbg_mind_host& host, const sbg_behaviour* all, int32_t count) {
    if (choice_ != nullptr) throw Error("this mind has its behaviours already");
    if (count < 0 || (count > 0 && all == nullptr)) throw Error("no behaviours");
    std::vector<cb_behavior_desc> descs;
    descs.reserve(static_cast<size_t>(count));
    for (int32_t i = 0; i < count; ++i) descs.push_back({all[i].urgency, all[i].weight, static_cast<uint32_t>(all[i].uses), 0});
    choice_.reset(cb_scheduler_create(descs.data(), count));
    if (choice_ == nullptr) throw Error(std::string("cb_scheduler_create: ") + cb_last_error());
    host_ = host;
    by_urgency_.resize(static_cast<size_t>(count));
    std::iota(by_urgency_.begin(), by_urgency_.end(), 0);
    std::stable_sort(by_urgency_.begin(), by_urgency_.end(), [&](int32_t a, int32_t b) { return all[a].urgency < all[b].urgency; });
}

// The engine's questions, each passed on to the script. Nothing is thrown through the engine: a failure is its answer.
int32_t Mind::ask(void* mind, int32_t what, int32_t which, float seconds, float* out) {
    const Mind& m = *static_cast<const Mind*>(mind);
    const sbg_mind_host& h = m.host_;
    switch (what) {
        case CB_OP_SHOULD_CONTINUE: return h.goes_on(h.user, which);
        case CB_OP_CAN_START: return h.can_begin(h.user, which);
        case CB_OP_START: return h.begin(h.user, which);
        case CB_OP_STOP: return h.end(h.user, which);
        case CB_OP_TICK: return h.tick(h.user, which, seconds);
        case CB_OP_RANDOM:
            if (h.chance != nullptr) return h.chance(h.user, out);
            if (m.self_ == nullptr) return SBG_ERROR;
            *out = m.self_->next_float();
            return SBG_OK;
        default: return SBG_ERROR;
    }
}

namespace {

void done(int32_t answer) {
    if (answer == CB_ERR_HOST) throw Error("the script of a mind failed");
    if (answer != CB_OK) throw Error(std::string("the engine's choice of behaviours: ") + cb_last_error());
}

}  // namespace

void Mind::choose(float seconds) {
    s.seconds = seconds;
    if (choice_ != nullptr) done(cb_scheduler_tick(choice_.get(), ask, this, seconds));
}

void Mind::stop() {
    if (choice_ != nullptr) done(cb_scheduler_stop_all(choice_.get(), ask, this));
}

int32_t Mind::leader() const {
    const int32_t which = choice_ == nullptr ? -1 : cb_scheduler_leader(choice_.get());
    return which < 0 ? SBG_NONE : which;
}
bool Mind::does(int32_t which) const { return choice_ != nullptr && cb_scheduler_is_running(choice_.get(), which) == 1; }
int32_t Mind::doing(int32_t* out, int32_t cap) const { return choice_ == nullptr ? 0 : cb_scheduler_running(choice_.get(), out, cap); }

// Who decides to go somewhere sets off in the same tick.
void Mind::tick(float seconds) {
    Entity& me = self();
    if (!me.alive()) return;
    me.s.clip_state_time += seconds;
    choose(seconds);
    if (legs_ != nullptr && legs_->walks()) legs_->walk_on(seconds);
    const int32_t first = leader();
    const int32_t shows = first == SBG_NONE ? SBG_MOB_IDLE : asked(host_.shows(host_.user, first));
    me.set_clip(shows, once(shows));
}

// The one that does something about it is hardly the one that is at it now.
void Mind::hurt(float damage) {
    if (self_ != nullptr) blame(self_->attacker);
    for (const int32_t which : by_urgency_) asked(host_.hurt(host_.user, which, damage));
}

void Mind::blame(const std::optional<Vec3d>& at) {
    s.attacker_known = at ? 1 : 0;
    if (!at) return;
    s.attacker[0] = at->x;
    s.attacker[1] = at->y;
    s.attacker[2] = at->z;
}

// ---- Players --------------------------------------------------------------------------------------------------------------------------------

int32_t Mind::target_id() const {
    if (s.prefers != SBG_NOBODY) return s.prefers;
    const auto& senses = self().senses;
    return senses != nullptr ? senses->values().player : SBG_NOBODY;
}

std::optional<sbg_seen> Mind::target() const {
    Roster* const players = roster();
    return players == nullptr ? std::nullopt : players->find(target_id(), self().at());
}

bool Mind::alerted() const {
    const auto& senses = self().senses;
    return senses == nullptr || senses->values().state == SBG_ALERTED;
}

bool Mind::sees_target(const Vec3d& eye, bool through_leaves) const {
    Roster* const players = roster();
    // Without players nothing is in the way to them.
    return players == nullptr || players->sees(&self().place(), target_id(), self().at(), eye, through_leaves);
}

bool Mind::hurt_target(float amount, float knockback) const {
    Roster* const players = roster();
    return players != nullptr && players->hurt(target_id(), self().at(), amount, knockback);
}

// ---- Others ---------------------------------------------------------------------------------------------------------------------------------

float Mind::chance() const {
    float out = 0;
    if (host_.chance == nullptr) return self().next_float();
    asked(host_.chance(host_.user, &out));
    return out;
}

// It looks for them a few times a second, and in between follows with its eyes the one it saw.
std::optional<Vec3d> Mind::threat(uint32_t types, float scan, float range) {
    const Entity& me = self();
    const float age = me.s.age;
    if (!fear_again_) fear_again_ = age + chance() * kScanEvery;  // or a herd that came together would look in the same tick
    if (age >= *fear_again_) {
        fear_again_ = age + kScanEvery;
        feared_ = living::Ref();
        if (me.in != nullptr) {
            const Vec3d here = me.at();
            float least = kFar;
            for (const living::Ref& e : me.in->find(-1, false, &here, static_cast<double>(scan))) {
                if (e.get() == &me || e->s.type < 0 || e->s.type >= 32 || (types >> e->s.type & 1U) == 0) continue;
                const auto d = static_cast<float>(distance_squared(e->at(), here));
                if (d < least) {
                    least = d;
                    feared_ = e;
                }
            }
        }
    }
    if (!feared_ || !feared_->alive()) return std::nullopt;
    const Vec3d at = feared_->at();
    return far_from(&at) <= range ? std::optional(at) : std::nullopt;
}

float Mind::far_from(const Vec3d* point) const { return point == nullptr ? kFar : static_cast<float>(distance(self().at(), *point)); }

// ---- Where it looks -------------------------------------------------------------------------------------------------------------------------

void Mind::turn(float x, float z, float turn, float seconds) const {
    sbg_entity_state& e = self().s;
    e.yaw = cn_steer_turn(e.yaw, cn_steer_yaw_for(x, z), turn * seconds);
}
float Mind::turn_left(float x, float z) const { return cn_steer_yaw_error(self().s.yaw, cn_steer_yaw_for(x, z)); }

float Mind::face(const Vec3d* point, float degrees) {
    if (point == nullptr) return kFar;
    const Vec3d me = self().at();
    const Vec3f way = {static_cast<float>(point->x - me.x), 0, static_cast<float>(point->z - me.z)};
    if (way.length_squared() < 1.0e-6f) return 0;
    turn(way.x, way.z, degrees, s.seconds);
    return turn_left(way.x, way.z);
}

bool Mind::close_in(const Vec3d* point, float distance, float speed, bool holding) {
    if (far_from(point) > distance) {
        if (point == nullptr) throw Error("nowhere to close in on");
        legs().go_to(*point, std::max(1.0f, distance * 0.8f), speed);
        return false;
    }
    if (!holding) legs().stay();
    legs().halt();
    face(point, kFacing);
    return true;
}

}  // namespace stonebreak::minds
