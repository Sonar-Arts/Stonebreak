#include "game/figures/gestures.hpp"

#include <iterator>

namespace stonebreak::gestures {

namespace {

constexpr int32_t ONCE = 0, LOOPS = 1;

// One that holds a slot's stream of an element without a cone cantrip: the flame's held-out arm.
constexpr sbg_gesture stream(int32_t cone) { return {"cast_ember_hold", "fp_cast_ember_hold", 0.0f, 1.0f, SBG_HAND_PALM, 0.0f, 0.0f, LOOPS, cone, 0.0f}; }

// The seconds are the clips' (SB_Player). In the order of SBG_GESTURE_*.
constexpr sbg_gesture kAll[] = {
    {nullptr, nullptr, 0.0f, 0.0f, SBG_HAND_PALM, 0.0f, 0.0f, ONCE, SBG_NONE, 0.0f},
    // Out by the shoulder, palm up, it stirs the gust in slow circles and then pushes it forward.
    {"cast_gust", "fp_cast_gust", 0.6f, 0.9f, SBG_HAND_PALM, 0.0f, 0.0f, ONCE, SBG_NONE, 0.0f},
    // Runes are conjured over the open hand, which closes on them when the speed takes hold.
    {"cast_kinetic", "fp_cast_kinetic", 0.75f, 1.0f, SBG_HAND_PALM, 0.0f, 0.0f, ONCE, SBG_NONE, 0.0f},
    // Beside the face, fingers curled round the rot and straining; they fling open as the bolt leaves.
    {"cast_rot", "fp_cast_rot", 1.1f, 1.4f, SBG_HAND_PALM, 0.0f, 0.0f, ONCE, SBG_NONE, 0.0f},
    // It snaps its fingers, where the spark appears, and points: the bolt leaves the tip of the finger.
    {"cast_spark", "fp_cast_spark", 0.6f, 1.3f, SBG_HAND_INDEX_TIP, 0.25f, 0.44f, ONCE, SBG_NONE, 0.0f},
    // Forced back by the rune it holds, then driven out straight; the clip ends in the first pose of the hold.
    {"cast_ember", "fp_cast_ember", 1.3f, 1.5f, SBG_HAND_PALM, 0.0f, 0.0f, ONCE, SBG_CONE_FLAME, 0.0f},
    {"cast_ember_hold", "fp_cast_ember_hold", 0.0f, 1.0f, SBG_HAND_PALM, 0.0f, 0.0f, LOOPS, SBG_CONE_FLAME, 0.0f},
    // The fingertip draws circles while the light climbs the arm; then it points, and the orb leaves it.
    {"cast_light", "fp_cast_light", 1.2f, 1.6f, SBG_HAND_INDEX_TIP, 1.0f, 0.0f, ONCE, SBG_NONE, 0.0f},
    // The rune drops into the open hand, which squeezes it and then opens at the target; ends as the hold begins.
    {"cast_splash", "fp_cast_splash", 0.96f, 1.16f, SBG_HAND_PALM, 0.0f, 0.18f, ONCE, SBG_CONE_SPRAY, 0.5f},
    {"cast_splash_hold", "fp_cast_splash_hold", 0.0f, 1.0f, SBG_HAND_PALM, 0.0f, 0.0f, LOOPS, SBG_CONE_SPRAY, 0.0f},
    stream(SBG_CONE_ARCS),
    stream(SBG_CONE_GALE),
    stream(SBG_CONE_FORCE),
    stream(SBG_CONE_RAYS),
    stream(SBG_CONE_MIASMA),
};
static_assert(std::size(kAll) == SBG_GESTURES);

}  // namespace

const sbg_gesture* get(int32_t gesture) { return gesture < 0 || gesture >= SBG_GESTURES ? nullptr : &kAll[gesture]; }

int32_t hold_of(int32_t cone) {
    for (int32_t g = 0; g < SBG_GESTURES; g++) {
        if (kAll[g].loops != 0 && kAll[g].cone == cone) return g;
    }
    return SBG_GESTURE_NONE;
}

}  // namespace stonebreak::gestures
