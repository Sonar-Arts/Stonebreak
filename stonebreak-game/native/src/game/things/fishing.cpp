// The bobber: it is thrown, comes down, and waits in water for a fish.
#include "game/things/thing.hpp"

#include "game/java_math.hpp"

#include <optional>

namespace stonebreak::things {

namespace {

constexpr float kThrow = 12.0f;
constexpr float kThrowUp = 2.5f;
constexpr float kBiteSoonest = 3.0f, kBiteLatest = 15.0f;  // seconds
constexpr float kBiteLasts = 5.0f;
constexpr float kDip = -0.15f;
constexpr float kBob = 0.05f, kBobSpeed = 2.5f;

constexpr float kFish = 0.75f;  // or it is junk
constexpr float kPull = 6.0f, kPullUp = 4.0f;

class Bobber final : public Thing {
public:
    Bobber(const sbg_entity_desc& desc, const sbg_thing_host& host, const Content& content, const Vec3f& direction) : Thing(desc, host, &content) {
        size(0.2f, 0.2f, 0.2f);
        scale(0.2f, 0.2f, 0.2f);
        const Vec3f way = direction.normalized();
        s.vx = way.x * kThrow;
        s.vy = way.y * kThrow + kThrowUp;
        s.vz = way.z * kThrow;
    }

    int32_t tick(float seconds) override {
        live(seconds);
        return v.settled != 0 ? SBG_LIVED_MOVED : SBG_LIVED;
    }

    float offset() const {
        if (v.floats == 0) return 0;
        return v.bites != 0 ? kDip : static_cast<float>(java::sin(static_cast<double>(s.age * kBobSpeed))) * kBob;
    }

    int32_t caught(const Content& content, const Vec3d& angler, const sbg_random& random, Vec3f& speed) const {
        if (v.bites == 0) return SBG_NONE;
        const int32_t item = random.next_float(random.user) < kFish ? content.items.BASS : content.items.STICK;
        const auto to = static_cast<Vec3f>(angler - at());
        speed = {0, kPullUp, 0};
        if (!(to.length_squared() < 1.0e-6f)) {
            const Vec3f pull = to.normalized() * kPull;
            speed = {pull.x + 0.0f, pull.y + kPullUp, pull.z + 0.0f};
        }
        return item;
    }

    sbg_random own() { return chance(); }

    sbg_bobber_state v{};

private:
    void live(float seconds) {
        s.age += seconds;
        if (v.settled == 0 && (s.on_ground != 0 || s.in_water != 0)) {
            v.settled = 1;
            if (s.in_water != 0) {
                const int64_t x = java::floor_long(s.x), z = java::floor_long(s.z);
                int64_t y = java::floor_long(s.y + s.height / 2.0f);
                while (water(x, y + 1, z)) ++y;
                surface_ = static_cast<float>(y) + 1.0f;
                v.floats = 1;
                v.bite_after = wait();
            }
        }
        if (v.settled != 0) {
            rest();
            if (surface_) s.y = *surface_;
        }
        if (v.floats == 0) return;
        if (v.bites == 0) {
            v.waited += seconds;
            if (v.waited >= v.bite_after) {
                v.bites = 1;
                v.bitten = 0;
            }
        } else {
            v.bitten += seconds;
            if (v.bitten >= kBiteLasts) {
                v.bites = 0;
                v.waited = 0;
                v.bite_after = wait();
            }
        }
    }

    float wait() { return kBiteSoonest + next_float() * (kBiteLatest - kBiteSoonest); }

    std::optional<double> surface_;
};

}  // namespace
}  // namespace stonebreak::things

using namespace stonebreak;
using namespace stonebreak::things;
using abi::guard;
using abi::need;

sbg_entity* sbg_bobber_create(const sbg_entity_desc* desc, const sbg_thing_host* host, sbg_content* content, const float direction[3]) {
    return guard(nullptr, [&]() -> sbg_entity* {
        return new Bobber(need(desc, "description"), need(host, "host of the thing"), need(content, "content").content, floats(&need(direction, "direction")));
    });
}
sbg_bobber_state* sbg_bobber_values(sbg_entity* e) {
    auto* const bobber = dynamic_cast<Bobber*>(e);
    return bobber == nullptr ? nullptr : &bobber->v;
}
float sbg_bobber_offset(const sbg_entity* e) {
    const auto* const bobber = dynamic_cast<const Bobber*>(e);
    return bobber == nullptr ? 0 : bobber->offset();
}
int32_t sbg_bobber_catch(sbg_entity* e, sbg_content* content, const double angler[3], const sbg_random* random, float velocity[3]) {
    return guard(SBG_ERROR, [&] {
        Bobber& bobber = need(dynamic_cast<Bobber*>(e), "bobber");
        const sbg_random own = bobber.own();
        Vec3f speed;
        const int32_t item = bobber.caught(need(content, "content").content, doubles(&need(angler, "angler")), random == nullptr ? own : *random, speed);
        give(speed, &need(velocity, "room for the answer"));
        return item;
    });
}
