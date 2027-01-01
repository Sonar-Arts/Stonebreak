// The orb of light that floats beside whoever called it.
#include "game/things/thing.hpp"

#include "game/java_math.hpp"

#include <algorithm>
#include <cmath>
#include <memory>

namespace stonebreak::things {

namespace {

constexpr double kOmega = 4.5;            // of the spring, a second: it is there in two thirds of one
constexpr double kEyeSmoothing = 8.0;     // how fast the eye's speed is believed: it comes 20 times a second
constexpr double kJump = 12.0;            // further from its place than this it is there at once: whoever it follows was moved
constexpr double kLeast = 0.4;            // never nearer to the eye
constexpr double kLongestStep = 1.0 / 60.0;
constexpr float kLingers = 0.2f;          // so that everybody hears that it burst

}  // namespace

// To its place by a spring that does not swing, which is told how fast the eye goes: so it keeps up with a walk, and only changes are late.
void Follow::step(float seconds, const Vec3d& eye, const Vec3f& look, const Solid& solid) {
    if (!(seconds > 0) || !std::isfinite(seconds)) return;
    if (has_eye_) {
        const Vec3d moved = eye - last_eye_;
        if (moved.length_squared() > kJump * kJump) {
            eye_speed_ = {};
        } else {
            const Vec3d speed = moved * (1.0 / static_cast<double>(seconds));
            eye_speed_ = eye_speed_ + (speed - eye_speed_) * (1.0 - java::exp(-kEyeSmoothing * seconds));
        }
    }
    last_eye_ = eye;
    has_eye_ = true;
    const Vec3d target = spot(eye, look, solid);
    if (distance_squared(at_, target) > kJump * kJump) {
        at_ = target;
        speed_ = eye_speed_;
        return;
    }
    for (double left = seconds; left > 1e-9;) {
        const double h = std::min(kLongestStep, left);
        left -= h;
        // The place first, and the spring pulls from there: the other way round it would rest a step ahead of a place that moves.
        at_ = at_ + speed_ * h;
        const auto pull = [](double to, double is, double eye_speed, double speed) { return kOmega * kOmega * (to - is) + 2 * kOmega * (eye_speed - speed); };
        const Vec3d a{pull(target.x, at_.x, eye_speed_.x, speed_.x), pull(target.y, at_.y, eye_speed_.y, speed_.y), pull(target.z, at_.z, eye_speed_.z, speed_.z)};
        speed_ = speed_ + a * h;
    }
    // After a sharp turn the straight way is through the head.
    Vec3d away = at_ - eye;
    const double d = away.length();
    if (d < kLeast) {
        if (d < 1e-6) away = target - eye;
        at_ = eye + away * (kLeast / std::max(away.length(), 1e-6));
    }
}

// Nearer and nearer to the eye while it would be in a wall.
Vec3d Follow::spot(const Vec3d& eye, const Vec3f& look, const Solid& solid) {
    auto ahead = static_cast<Vec3d>(look);
    if (ahead.length_squared() < 1e-12) ahead = {0, 0, -1};
    ahead = ahead.normalized();
    const Vec3d side = ahead.cross({0, 1, 0});
    if (side.length_squared() > 1e-6) right_ = side.normalized();  // straight up or down: as before
    const Vec3d up = right_.cross(ahead).normalized();
    for (double part = 1.0;; part *= 0.6) {
        const Vec3d p = eye + ahead * (SBG_FOLLOW_AHEAD * part) + right_ * (SBG_FOLLOW_RIGHT * part) + up * (SBG_FOLLOW_UP * part);
        if (!solid || part < 0.2 || !solid(p)) return p;
    }
}

namespace {

class Orb final : public Thing {
public:
    Orb(const sbg_entity_desc& desc, const sbg_thing_host& host, const Content& content, float seconds) : Thing(desc, host, &content), follow_(at()) {
        v.left = seconds;
        size(SBG_ORB_SIZE, SBG_ORB_SIZE, SBG_ORB_SIZE);
        scale(SBG_ORB_SIZE, SBG_ORB_SIZE, SBG_ORB_SIZE);
    }

    int32_t tick(float seconds) override {
        live(seconds);
        return SBG_LIVED_MOVED;
    }

    bool shines() const { return v.out == 0 && alive(); }

    sbg_orb_state v{};

private:
    void live(float seconds) {
        s.age += seconds;
        rest();
        s.on_ground = 0;
        if (v.out != 0) {
            v.since += seconds;
            if (v.since >= kLingers) s.alive = 0;
            return;
        }
        v.left -= seconds;
        double eye[3];
        float look[3];
        if (v.left <= 0 || asked(things().sees(things().user, who(), eye, look)) == SBG_SEES_NOTHING) {
            s.alive = 0;
            return;
        }
        follow_.step(seconds, doubles(eye), floats(look), [this](const Vec3d& p) { return solid(p); });
        put(follow_.at());
        if (s.shadow == 0 && in_world() && around().here != 0) showed(SBG_SHOWED_GLOW, seconds);
    }

    Follow follow_;
};

Solid of(sbg_solid_fn solid, void* user) {
    if (solid == nullptr) return {};
    return [solid, user](const Vec3d& p) { return asked(solid(user, p.x, p.y, p.z)) != 0; };
}

}  // namespace
}  // namespace stonebreak::things

using namespace stonebreak;
using namespace stonebreak::things;
using abi::guard;
using abi::need;

struct sbg_follow {
    Follow it;
};

sbg_entity* sbg_orb_create(const sbg_entity_desc* desc, const sbg_thing_host* host, sbg_content* content, float seconds) {
    return guard(nullptr, [&]() -> sbg_entity* {
        return new Orb(need(desc, "description"), need(host, "host of the thing"), need(content, "content").content, seconds);
    });
}
sbg_orb_state* sbg_orb_values(sbg_entity* e) {
    auto* const orb = dynamic_cast<Orb*>(e);
    return orb == nullptr ? nullptr : &orb->v;
}
int32_t sbg_orb_relight(sbg_entity* e, float seconds) {
    return guard(SBG_ERROR, [&] {
        Orb& orb = need(dynamic_cast<Orb*>(e), "orb");
        if (!orb.shines()) return 0;
        orb.v.left = seconds;
        ++orb.v.relit;
        return 1;
    });
}
int32_t sbg_orb_put_out(sbg_entity* e) {
    return guard(SBG_ERROR, [&] {
        Orb& orb = need(dynamic_cast<Orb*>(e), "orb");
        if (!orb.shines()) return 0;
        orb.v.out = 1;
        orb.v.since = 0;
        return 1;
    });
}
int32_t sbg_orbs_shot(sbg_entities* all, sbg_entity* const* some, int32_t count, const double from[3], const double to[3], float margin, int32_t shooter) {
    return guard(SBG_ERROR, [&] {
        sbg_around around{};
        around.all = all;
        around.some = some;
        around.count = some == nullptr ? 0 : count;
        return shoot_orb(Others(around), doubles(&need(from, "place")), doubles(&need(to, "place")), margin, shooter) ? 1 : 0;
    });
}

sbg_follow* sbg_follow_create(const double at[3]) {
    return guard(nullptr, [&] { return new sbg_follow{Follow(doubles(&need(at, "place")))}; });
}
void sbg_follow_destroy(sbg_follow* f) { delete f; }
int32_t sbg_follow_step(sbg_follow* f, float seconds, const double eye[3], const float look[3], sbg_solid_fn solid, void* user) {
    return guard(SBG_ERROR, [&] {
        need(f, "follower").it.step(seconds, doubles(&need(eye, "eye")), floats(&need(look, "look")), of(solid, user));
        return SBG_OK;
    });
}
int32_t sbg_follow_spot(sbg_follow* f, const double eye[3], const float look[3], sbg_solid_fn solid, void* user, double out[3]) {
    return guard(SBG_ERROR, [&] {
        give(need(f, "follower").it.spot(doubles(&need(eye, "eye")), floats(&need(look, "look")), of(solid, user)), &need(out, "room for the answer"));
        return SBG_OK;
    });
}
void sbg_follow_at(const sbg_follow* f, double out[3]) {
    if (f != nullptr && out != nullptr) give(f->it.at(), out);
}
