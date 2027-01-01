#include "game/vehicles/rider.hpp"

#include <utility>

namespace stonebreak::vehicles {

namespace {

// The server has so long to answer.
constexpr float kAnswerSeconds = 1.5f;
// So long a seat that was left may go on naming him.
constexpr float kLeftSeconds = 1.5f;
constexpr float kReportSeconds = 0.05f;
// The boat he was saved in has so long to come, once there is ground, and may have drifted so far.
constexpr float kSavedSeconds = 5.0f;
constexpr float kSavedRadius = 2.0f;

void follow_now(Entity& e, int32_t how) {
    const sbg_entity_host& host = e.host();
    if (host.follow != nullptr) living::asked(host.follow(host.user, e.who(), how));
}

// The server has it again.
void hand_back(Boat& boat) {
    if (boat.b.rowed_here == 0) return;
    boat.b.rowed_here = 0;
    follow_now(boat, SBG_FOLLOW_AGAIN);
}

// A seat that was left is forgotten when it names him no more, or goes on doing so.
void forget_left(Ref& left, float& age, int32_t me, float seconds) {
    if (!left) return;
    age += seconds;
    if (age > kLeftSeconds || left->seats->seat_naming(me) < 0) left = Ref();
}

Entity* captor_naming(std::span<const Ref> all, int32_t me, const Entity* but) {
    if (me < 0) return nullptr;
    for (const Ref& e : all) {
        if (e->seats && e->seats->captor() && e.get() != but && e->alive() && e->seats->seat_naming(me) >= 0) return e.get();
    }
    return nullptr;
}

Entity* nearest_boat(std::span<const Ref> all, const Vec3d& at) {
    Entity* best = nullptr;
    float nearest = kSavedRadius * kSavedRadius;
    for (const Ref& e : all) {
        if (as_boat(e.get()) == nullptr || !e->alive() || e->s.network < 0) continue;
        const auto far = static_cast<float>(distance_squared(e->at(), at));
        if (far <= nearest) {
            nearest = far;
            best = e.get();
        }
    }
    return best;
}

void put(double to[3], const Vec3d& p) {
    to[0] = p.x;
    to[1] = p.y;
    to[2] = p.z;
}

}  // namespace

void Rider::keys(int32_t keys) { sbg_oars_of_keys(keys, oars_); }

int32_t Rider::ask(Entity* boat) {
    if (boat_ || captor_ || boat == nullptr || boat->s.network < 0) return -1;
    asked_ = Ref(&static_cast<Entity&>(boat_of(*boat)));
    asked_age_ = 0;
    return boat->s.network;
}

void Rider::resume(const std::optional<Vec3d>& at) {
    saved_at_ = at;
    saved_age_ = 0;
    asked_for_saved_ = false;
}

Ref Rider::get_out() {
    Ref from = std::move(boat_);
    hand_back(boat_of(*from));
    seat_ = -1;
    oars_[0] = oars_[1] = 0;
    left_ = from;
    left_age_ = 0;
    return from;
}

void Rider::stand_up(sbg_riding& out) {
    const Ref from = get_out();
    put(out.at, beside(boat_of(*from)));
    out.did |= SBG_RIDER_STANDS;
}

bool Rider::leave(sbg_riding& out) {
    if (!boat_) return false;
    out.vehicle = boat_->s.network;
    out.did |= SBG_RIDER_LEAVES;
    stand_up(out);
    return true;
}

bool Rider::escape() {
    if (!captor_) return false;
    escaped_ = std::move(captor_);
    escaped_age_ = 0;
    return true;
}

bool Rider::moved(const Vec3d& to) { return captor_ && captor_->seats->beyond(to) && escape(); }

void Rider::step(std::span<const Ref> all, const sbg_rider_now& now, float seconds, sbg_riding& out) {
    if (held(all, now.me, seconds, out)) return;
    forget_left(left_, left_age_, now.me, seconds);
    wait(all, now.me, seconds, out);
    if (!boat_) {
        if (saved_at_ || asked_for_saved_) out.did |= SBG_RIDER_WAITS;
        return;
    }
    if (now.dead != 0) {
        leave(out);
        return;
    }
    sit(now, seconds, out);
}

// A captor has him while its seat names him, whatever he was doing.
bool Rider::held(std::span<const Ref> all, int32_t me, float seconds, sbg_riding& out) {
    forget_left(escaped_, escaped_age_, me, seconds);
    Entity* const holder = captor_naming(all, me, escaped_.get());
    if (holder == nullptr) {
        if (captor_) {
            captor_ = Ref();
            out.did |= SBG_RIDER_DROPPED;
        }
        return false;
    }
    if (!captor_) {
        if (boat_) get_out();
        asked_ = Ref();
        saved_at_.reset();
        out.did |= SBG_RIDER_SEIZED;
    }
    captor_ = Ref(holder);
    follow_now(*holder, SBG_FOLLOW_NOW);  // or he trails it by a frame
    const sbg_seat grip = holder->seats->at(0);
    put(out.at, {grip.x, grip.y + holder->seats->player_offset(), grip.z});
    out.did |= SBG_RIDER_HANGS;
    return true;
}

// For the boat he was saved in, and for the server's answer.
void Rider::wait(std::span<const Ref> all, int32_t me, float seconds, sbg_riding& out) {
    if (saved_at_) {
        saved_age_ += seconds;
        Entity* const saved = nearest_boat(all, *saved_at_);
        if (saved != nullptr || saved_age_ > kSavedSeconds) {
            saved_at_.reset();
            if (const int32_t number = ask(saved); number >= 0) {
                out.vehicle = number;
                out.did |= SBG_RIDER_ASKS;
            }
            asked_for_saved_ = static_cast<bool>(asked_);
        }
    }
    if (asked_) {
        asked_age_ += seconds;
        const int32_t seat = asked_->seats->seat_naming(me);
        if (seat >= 0 && asked_.get() != left_.get()) {
            boat_ = std::move(asked_);
            seat_ = seat;
        } else if (asked_age_ > kAnswerSeconds || !asked_->alive()) {
            asked_ = Ref();
        }
    }
    if (!asked_) asked_for_saved_ = false;
}

void Rider::sit(const sbg_rider_now& now, float seconds, sbg_riding& out) {
    Boat& boat = boat_of(*boat_);
    const int32_t seat = boat.seats->seat_naming(now.me);
    if (!boat.alive() || seat < 0) {  // it broke, or the server gave the seat to somebody else
        stand_up(out);
        return;
    }
    seat_ = seat;
    if (seat == SBG_BOAT_ROWER) {
        boat.b.rowed_here = 1;
        boat.oars(oars_[0], oars_[1]);
        boat.row(oars_[0], oars_[1], power_of(now.strength), seconds);
        row_oars(boat.b.stroke, oars_[0], oars_[1], seconds);
        since_report_ += seconds;
        if (since_report_ >= kReportSeconds) {
            since_report_ = 0;
            put(out.boat, boat.at());
            out.boat_yaw = boat.s.yaw;
            out.left = oar_steps(boat.b.left);
            out.right = oar_steps(boat.b.right);
            out.vehicle = boat.s.network;
            out.did |= SBG_RIDER_REPORTS;
        }
    } else {
        hand_back(boat);
        follow_now(boat, SBG_FOLLOW_NOW);  // it is this frame's before he sits on it
    }
    const sbg_seat bench = boat.seats->at(seat);
    put(out.at, {bench.x, bench.y - SBG_SIT_DROP, bench.z});
    out.did |= SBG_RIDER_SITS;
}

}  // namespace stonebreak::vehicles
