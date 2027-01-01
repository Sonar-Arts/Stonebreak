#include "game/figures/turning.hpp"

#include "game/java_math.hpp"

#include <cmath>

namespace stonebreak::turning {

namespace {

constexpr float kTurnSpeed = 600.0f;  // degrees a second
constexpr float kWalks = 0.5f;        // faster than this it faces where it goes

}  // namespace

float yaw_toward(float dx, float dz) {
    return static_cast<float>(java::to_degrees(java::atan2(static_cast<double>(dx), static_cast<double>(dz)))) + 180.0f;
}

float wrapped(float degrees) {
    degrees = std::fmod(degrees, 360.0f);
    if (degrees > 180.0f) {
        degrees -= 360.0f;
    } else if (degrees <= -180.0f) {
        degrees += 360.0f;
    }
    return degrees;
}

void turn(sbg_turn& body, float seconds, float vx, float vz, float look_yaw) {
    if (body.known == 0) {
        body.yaw = look_yaw;
        body.known = 1;
    }
    const auto speed = static_cast<float>(std::sqrt(static_cast<double>(vx * vx + vz * vz)));
    const float wanted = speed > kWalks ? yaw_toward(vx, vz) : look_yaw;
    const float off = wrapped(wanted - body.yaw);
    const float most = kTurnSpeed * seconds;
    if (std::abs(off) <= most) {
        body.yaw = wanted;
    } else {
        body.yaw += (off > 0 ? 1.0f : off < 0 ? -1.0f : off) * most;
    }
}

void from_state(int32_t flags, float speed, bool seated, float head_yaw, float head_pitch, sbg_pose_inputs& out) {
    const auto has = [&](int32_t bit) { return (flags & bit) != 0 ? 1 : 0; };
    out.speed = std::isfinite(speed) ? java::max(0.0f, speed) : 0.0f;
    out.grounded = has(SBG_STATE_AIRBORNE) == 0 ? 1 : 0;
    out.in_water = has(SBG_STATE_TOUCHES_WATER | SBG_STATE_SWIMMING);
    out.seated = seated ? 1 : 0;
    out.flying = has(SBG_STATE_FLYING);
    out.crouched = has(SBG_STATE_STEALTHED);
    out.attacking = has(SBG_STATE_ATTACKING);
    out.swing_parity = has(SBG_STATE_SWING);
    out.action = (flags >> SBG_STATE_ACTION_SHIFT) & 3;
    out.head_yaw = head_yaw;
    out.head_pitch = head_pitch;
}

}  // namespace stonebreak::turning
