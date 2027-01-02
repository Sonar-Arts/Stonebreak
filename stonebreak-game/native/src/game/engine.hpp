// The engine's C API for this library. Its functions are called by their names, as a program that links the engine does; here each is a short
// function of our own that goes on to the one sbg_engine found (engine.cpp). A native game that links the engine leaves that file out.
#pragma once

#include "cenda/anim_clip.h"
#include "cenda/appearance.h"
#include "cenda/behavior.h"
#include "cenda/character.h"
#include "cenda/anim_graph.h"
#include "cenda/retarget.h"
#include "cenda/socket.h"
#include "cenda/entity.h"
#include "cenda/model.h"
#include "cenda/nav.h"
#include "cenda/physics.h"
#include "cenda/rig.h"
#include "cenda/voxel_world.h"
#include "mason/assets.h"
#include "mason/atmosphere.h"
#include "mason/container.h"
#include "mason/fixed_step.h"
#include "mason/model_load.h"
#include "mason/net.h"
#include "mason/replication.h"
#include "mason/stamp.h"

namespace stonebreak::engine {

// Takes the engine from the image `function` lies in. Throws Error.
void bind(const void* function);
bool bound();

}  // namespace stonebreak::engine
