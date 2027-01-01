// Tabletop damage dice: 1d8+1 is one die of eight sides and one more. A critical hit rolls the dice twice over; the bonus is added once either way.
#pragma once

#include "stonebreak/content.h"

#include <string>
#include <string_view>

namespace stonebreak::dice {

// Throws Error for dice that cannot be: no sides, a bonus that is no number, less than nothing without dice.
sbg_dice make(int32_t count, int32_t sides, float bonus);
inline sbg_dice flat(float damage) { return make(0, 1, damage); }

// "1d6", "2d4+1", "1d8-1" or a plain number. Throws Error.
sbg_dice parse(std::string_view notation);
std::string to_string(const sbg_dice& d);

// The dice nearest to an average that is computed and not authored (a spell's): as few as can reach it, of one size from d4 to d12, and nothing
// flat. Anything above 0 rolls at least 1d4.
sbg_dice closest(float average);
sbg_dice plus(const sbg_dice& d, float bonus);

float roll(const sbg_dice& d, bool crit, const sbg_random& random);  // never below 0
float most(const sbg_dice& d, bool crit);
float average(const sbg_dice& d);

}  // namespace stonebreak::dice
