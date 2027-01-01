// What a player's left arm does over everything else: casting.
#pragma once

#include "stonebreak/figures.h"

#include <cstdint>

namespace stonebreak::gestures {

// Null for a number that is none. They stay for good.
const sbg_gesture* get(int32_t gesture);
// The looping one that holds a cone, SBG_GESTURE_NONE when there is none.
int32_t hold_of(int32_t cone);

}  // namespace stonebreak::gestures
