// Which way a player's body faces, and where its head looks from there. Yaws are of models: 0 is the front, -Z.
#pragma once

#include "stonebreak/figures.h"

namespace stonebreak::turning {

float yaw_toward(float dx, float dz);
float wrapped(float degrees);  // into (-180, 180]

// The body turns to where it goes, and while it stands to where its player looks; the head leads.
void turn(sbg_turn& body, float seconds, float vx, float vz, float look_yaw);

// The inputs of a pose from what is sent of a player (SBG_STATE_*).
void from_state(int32_t flags, float speed, bool seated, float head_yaw, float head_pitch, sbg_pose_inputs& out);

}  // namespace stonebreak::turning
