#include "game/figures/behaviours.hpp"

#include "stonebreak/living.h"

#include <iterator>

namespace stonebreak::behaviours {

namespace {

// By SBG_MOB_*.
constexpr const char* kClips[] = {"Idle",  "Walking",  "Grazing", "Wingflap", "Walking", "Walking", "Stab",    "Smash", "DrawBow", "ReleaseBow", "PeekLean",
                                  "JerkBack", "Woosh", "Cast",    "Scratch",  "Dissolve", "Glide",  "Swoop",   "Carry", "Peck",    "Threat",     "Sleep"};
static_assert(std::size(kClips) == SBG_MOB_BEHAVIOURS);

struct Named {
    std::string_view clip;
    int32_t behaviour;
};
constexpr Named kBack[] = {
    {"Walking", SBG_MOB_WANDERING}, {"Float", SBG_MOB_WANDERING},   {"Walk", SBG_MOB_WANDERING},    {"Grazing", SBG_MOB_GRAZING},
    {"Wingflap", SBG_MOB_WING_FLAP}, {"Stab", SBG_MOB_STAB},        {"Smash", SBG_MOB_SMASH},       {"DrawBow", SBG_MOB_DRAW_BOW},
    {"ReleaseBow", SBG_MOB_RELEASE_BOW}, {"PeekLean", SBG_MOB_PEEK}, {"JerkBack", SBG_MOB_JERK_BACK}, {"Woosh", SBG_MOB_WOOSH},
    {"Cast", SBG_MOB_CAST},         {"Scratch", SBG_MOB_SCRATCH},   {"Dissolve", SBG_MOB_DISSOLVE}, {"Flap", SBG_MOB_FLYING},
    {"Glide", SBG_MOB_GLIDING},     {"Swoop", SBG_MOB_SWOOP},       {"Carry", SBG_MOB_CARRY},       {"Peck", SBG_MOB_PECK},
    {"Threat", SBG_MOB_THREAT},     {"Sleep", SBG_MOB_SLEEPING},    {"Swim", SBG_MOB_SWIMMING}};

}  // namespace

const char* clip(int32_t type, int32_t behaviour) {
    if (behaviour < 0 || behaviour >= SBG_MOB_BEHAVIOURS) return nullptr;
    switch (type) {
        case SBG_GOOSE:  // its file has small letters, and little to show on the ground
            return behaviour == SBG_MOB_FLYING ? "flying" : behaviour == SBG_MOB_WANDERING ? "walking" : "idle";
        case SBG_BASS: return behaviour == SBG_MOB_IDLE ? "Idle" : "Swim";
        case SBG_VESTIGE:  // it has no legs: whatever moves it, it drifts
            if (behaviour == SBG_MOB_WANDERING || behaviour == SBG_MOB_FLYING || behaviour == SBG_MOB_SWIMMING) return "Float";
            break;
        case SBG_DIRE_VULTURE:
            if (behaviour == SBG_MOB_FLYING) return "Flap";
            if (behaviour == SBG_MOB_WANDERING) return "Walk";  // it hops from claw to claw round its nest
            break;
        default: break;
    }
    return kClips[behaviour];
}

int32_t of_clip(int32_t type, std::string_view clip) {
    if (type == SBG_GOOSE) return clip == "flying" ? SBG_MOB_FLYING : clip == "walking" ? SBG_MOB_WANDERING : SBG_MOB_IDLE;
    for (const Named& n : kBack) {
        if (n.clip == clip) return n.behaviour;
    }
    return SBG_MOB_IDLE;
}

}  // namespace stonebreak::behaviours
