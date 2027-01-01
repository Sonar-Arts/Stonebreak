// The kinds of entities.
#pragma once

#include "stonebreak/items.h"
#include "stonebreak/living.h"

namespace stonebreak::living {

const sbg_entity_type* type_of(int32_t type);  // NULL for none

}  // namespace stonebreak::living
