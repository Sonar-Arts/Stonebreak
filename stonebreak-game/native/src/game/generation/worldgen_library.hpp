// The land's generator (libstonebreak_worldgen, stonebreak/worldgen.h), a library of its own. Its host hands over the address of one of its
// functions (sbg_worldgen), as it does with the engine.
#pragma once

#include "stonebreak/worldgen.h"

#define STONEBREAK_WORLDGEN_FUNCTIONS(F) \
    F(last_error)                        \
    F(config_size)                       \
    F(config_defaults)                   \
    F(standard_shape_max)                \
    F(cv_generator_create)               \
    F(cv_generator_destroy)              \
    F(column_surface)                    \
    F(sample_columns)                    \
    F(query_column)                      \
    F(preview_column)                    \
    F(lod_coarse)                        \
    F(lod_distance)                      \
    F(register_rock_bank)

namespace stonebreak::generation {

struct Worldgen {
#define F(name) decltype(&::sbw_##name) name = nullptr;
    STONEBREAK_WORLDGEN_FUNCTIONS(F)
#undef F
};

void bind_worldgen(const void* function);  // throws Error
const Worldgen& worldgen();                // throws Error when there is none

}  // namespace stonebreak::generation
