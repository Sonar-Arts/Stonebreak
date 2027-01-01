// How a player looks around, for a creature that must not be caught.
#include "game/abi.hpp"
#include "game/java_math.hpp"
#include "game/vec.hpp"
#include "stonebreak/minds.h"

#include <cmath>
#include <limits>

using namespace stonebreak;

namespace {

constexpr float kWindow = 3.0f;       // seconds that count for how he has been moving
constexpr float kBack = 110.0f;
constexpr float kMoving = 1.5f;

// A second: while he stares right at it, while it is somewhere in his view; out of it, as long as he looks where it was, and when he does not.
constexpr float kStared = 0.8f, kGlimpsed = 0.25f, kLooksThere = 0.04f, kForgets = 0.12f;

float wrapped(float degrees) {
    float d = std::fmod(degrees, 360.0f);
    if (d > 180.0f) d -= 360.0f;
    if (d < -180.0f) d += 360.0f;
    return d;
}

}  // namespace

int32_t sbg_gaze_within(const double eye[3], const float look[3], const double point[3], float degrees, float most) {
    if (eye == nullptr || look == nullptr || point == nullptr) return 0;
    const auto dx = static_cast<float>(point[0] - eye[0]), dy = static_cast<float>(point[1] - eye[1]), dz = static_cast<float>(point[2] - eye[2]);
    const float squared = dx * dx + dy * dy + dz * dz;
    if (squared > most * most) return 0;
    if (squared < 1.0e-6f) return 1;
    const float cos = (dx * look[0] + dy * look[1] + dz * look[2]) / std::sqrt(squared);
    return cos >= static_cast<float>(java::cos(java::to_radians(static_cast<double>(degrees)))) ? 1 : 0;
}

float sbg_gaze_angle(const double eye[3], const float look[3], const double point[3]) {
    if (eye == nullptr || look == nullptr || point == nullptr) return 0;
    const auto dx = static_cast<float>(point[0] - eye[0]), dz = static_cast<float>(point[2] - eye[2]);
    const float far = std::sqrt(dx * dx + dz * dz), along = std::sqrt(look[0] * look[0] + look[2] * look[2]);
    if (far < 1.0e-4f || along < 1.0e-4f) return 0;  // over or under him, or he looks straight up: in front, say
    const float cos = (dx * look[0] + dz * look[2]) / (far * along);
    return static_cast<float>(java::to_degrees(java::acos(static_cast<double>(java::max(-1, java::min(1, cos))))));
}

void sbg_habits_watch(sbg_habits* h, const float look[3], const double player[3], const double watcher[3], float seconds) {
    if (h == nullptr || look == nullptr || player == nullptr || watcher == nullptr || !(seconds > 0)) return;
    const auto yaw = static_cast<float>(java::to_degrees(java::atan2(static_cast<double>(look[2]), static_cast<double>(look[0]))));
    if (h->seen != 0) {
        const float turned = std::fabs(wrapped(yaw - h->yaw));
        const auto moved = static_cast<float>(java::hypot(player[0] - h->x, player[2] - h->z));
        const float k = java::min(1, seconds / kWindow);
        h->turning += (turned / seconds - h->turning) * k;
        h->speed += (moved / seconds - h->speed) * k;
        h->vx += (static_cast<float>(player[0] - h->x) / seconds - h->vx) * k;
        h->vz += (static_cast<float>(player[2] - h->z) / seconds - h->vz) * k;
    }
    h->seen = 1;
    h->yaw = yaw;
    h->x = player[0];
    h->z = player[2];
    if (sbg_gaze_angle(player, look, watcher) >= kBack) {
        h->turned_away += seconds;
    } else {
        h->turned_away = 0;
    }
}

int32_t sbg_habits_moving(const sbg_habits* h) { return h != nullptr && h->speed >= kMoving ? 1 : 0; }

void sbg_habits_predict(const sbg_habits* h, const double player[3], float seconds, double out[3]) {
    if (h == nullptr || player == nullptr || out == nullptr) return;
    const bool moves = sbg_habits_moving(h) != 0;
    out[0] = moves ? player[0] + h->vx * seconds : player[0];
    out[1] = player[1];
    out[2] = moves ? player[2] + h->vz * seconds : player[2];
}

void sbg_hunt_watch(sbg_hunt* h, int32_t in_view, int32_t watched, const double stalker[3], const double eye[3], const float* look, float seconds) {
    if (h == nullptr || stalker == nullptr || !(seconds > 0)) return;
    if (in_view != 0 || watched != 0) {
        h->x = stalker[0];
        h->y = stalker[1];
        h->z = stalker[2];
        h->seen = 1;
        h->level = java::min(1, h->level + (watched != 0 ? kStared : kGlimpsed) * seconds);
        return;
    }
    const double last[3] = {h->x, h->y, h->z};
    const bool looks = h->seen != 0 && look != nullptr && sbg_gaze_within(eye, look, last, SBG_GAZE_VIEW, std::numeric_limits<float>::max()) != 0;
    h->level = java::max(0, h->level - (looks ? kLooksThere : kForgets) * seconds);
}
