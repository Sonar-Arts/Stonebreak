// The two oars: what keys do to them, and how they are seen to row.
//
// Every oar goes round by itself, as fast as it pulls: a gentle turn rows the inner one slower, a hard one only the outer. In one round the blade swings
// from the bow (0) to the stern (pi) in the water and comes back over it.
#include "game/java.hpp"
#include "game/java_math.hpp"
#include "game/vehicles/boat.hpp"
#include "stonebreak/player.h"

#include <cmath>
#include <numbers>

namespace stonebreak::vehicles {

namespace {

// The inner oar's part of a gentle turn.
constexpr float kInner = 0.5f;

constexpr float kSweep = 30.0f;  // degrees to each side
constexpr float kDip = 10.0f;
constexpr auto kRound = static_cast<float>(2.0 * std::numbers::pi / 1.1);  // radians a second at full pull
constexpr float kFade = 4.0f;                                              // a second: a stroke begins and ends
constexpr float kInStep = 3.0f;                                            // a second: oars that pull alike come together

float wrapped(float a) {
    constexpr double kWhole = 2.0 * std::numbers::pi;
    double w = std::fmod(a + std::numbers::pi, kWhole);
    if (w < 0) w += kWhole;
    return static_cast<float>(w - std::numbers::pi);
}

void row_one(sbg_stroke& s, int oar, float pull, float seconds) {
    s.phase[oar] = wrapped(s.phase[oar] + pull * kRound * seconds);
    const float goal = pull != 0 ? 1.0f : 0.0f;
    const float step = kFade * seconds;
    float& now = s.amount[oar];
    now = now < goal ? java::min(goal, now + step) : java::max(goal, now - step);
}

}  // namespace

float oar(float pull) { return pull != pull ? 0.0f : java::max(-1.0f, java::min(1.0f, pull)); }
float thrust(float left, float right) { return (left + right) * 0.5f; }
float turn_right(float left, float right) { return left - right; }
int32_t oar_steps(float pull) { return java::round(pull * 2.0f); }
float oar_of_steps(int32_t steps) { return oar(static_cast<float>(steps) / 2.0f); }

void row_oars(sbg_stroke& s, float left, float right, float seconds) {
    row_one(s, 0, left, seconds);
    row_one(s, 1, right, seconds);
    if (left != 0 && left == right) {
        const float apart = wrapped(s.phase[1] - s.phase[0]);
        const float pull = java::min(1.0f, kInStep * seconds) * 0.5f;
        s.phase[0] += apart * pull;
        s.phase[1] -= apart * pull;
    }
}

}  // namespace stonebreak::vehicles

using namespace stonebreak;
using namespace stonebreak::vehicles;

float sbg_oar(float pull) { return oar(pull); }

// A right turn works the left oar harder: pulling, that one; backing, the right one. So "right" turns the bow to the right either way.
void sbg_oars_of_keys(int32_t keys, float out[2]) {
    const auto held = [&](int32_t key) { return (keys & key) != 0 ? 1 : 0; };
    const int drive = held(SBG_KEY_FORWARD) - held(SBG_KEY_BACKWARD), turn = held(SBG_KEY_RIGHT) - held(SBG_KEY_LEFT);
    if (drive == 0) {
        out[0] = turn > 0 ? 1.0f : 0.0f;
        out[1] = turn < 0 ? 1.0f : 0.0f;
        return;
    }
    const auto full = static_cast<float>(drive);
    const float inner = full * kInner;
    const bool left_works = (turn > 0) == (drive > 0);
    out[0] = turn == 0 || left_works ? full : inner;
    out[1] = turn == 0 || !left_works ? full : inner;
}

float sbg_oars_thrust(float left, float right) { return thrust(left, right); }
float sbg_oars_turn(float left, float right) { return turn_right(left, right); }
int32_t sbg_oar_steps(float pull) { return oar_steps(pull); }
float sbg_oar_of_steps(int32_t steps) { return oar_of_steps(steps); }

void sbg_stroke_step(sbg_stroke* stroke, float left, float right, float seconds) {
    if (stroke != nullptr) row_oars(*stroke, left, right, seconds);
}
int32_t sbg_stroke_turn(const sbg_stroke* stroke, int32_t oar, float out[3]) {
    if (stroke == nullptr || out == nullptr || oar < 0 || oar > 1 || stroke->amount[oar] <= 0) return 0;
    // The left oar is the right one mirrored. Turned to +Y a blade on the right goes to the bow, turned to -Z it dips.
    const float side = oar == 0 ? -1.0f : 1.0f;
    const double phase = stroke->phase[oar];
    const float sweep = kSweep * static_cast<float>(java::cos(phase)) * stroke->amount[oar];
    const float dip = kDip * static_cast<float>(java::sin(phase)) * stroke->amount[oar];
    out[0] = 0;
    out[1] = side * sweep;
    out[2] = -side * dip;
    return 1;
}
