// Which clip of its file a creature shows for what it does.
#pragma once

#include "stonebreak/figures.h"

#include <cstdint>
#include <string_view>

namespace stonebreak::behaviours {

// By SBG_COW .. and SBG_MOB_*. A file without that clip shows its rest pose. Null for a number that is none.
const char* clip(int32_t type, int32_t behaviour);
// Back: of those that share a clip the one that stands for them, which is all a client needs to draw it. SBG_MOB_IDLE for what is no clip.
int32_t of_clip(int32_t type, std::string_view clip);

}  // namespace stonebreak::behaviours
