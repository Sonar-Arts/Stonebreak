// How fast a walk carries its body.
#pragma once

#include "game/figures/figure.hpp"

namespace stonebreak {

// The ground speed at which the planted feet stay put, in model units a second at play rate 1, measured from `seconds` of the pose: how far planted
// feet go back in a second of contact. 0 for a clip whose feet never touch down. `retargeter` may be null: the clip is the figure's own. Throws
// Error when the character has no feet.
float stance_speed(const Figure& figure, const Clip& clip, cc_retargeter* retargeter, float seconds);

}  // namespace stonebreak
