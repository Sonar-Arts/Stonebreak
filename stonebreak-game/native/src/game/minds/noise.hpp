// What was to be heard in a world in the last second.
#pragma once

#include "game/vec.hpp"
#include "stonebreak/minds.h"

#include <deque>

namespace stonebreak::minds {

float loud_reach(float loudness, float ears);
float loud_strength(float loudness, float distance, float ears);
inline float loud_death(bool unaware) { return unaware ? SBG_LOUD_STEALTH_KILL : SBG_LOUD_DEATH; }
float stealth_factor(float points);

class Noises {
public:
    explicit Noises(const sbg_place_host& clock) : clock_(clock) {}

    void make(const Vec3d& at, float loudness, int64_t source);
    int64_t latest() const { return last_; }

    // Those after a number, the oldest first.
    template <class Heard>
    void since(int64_t number, const Heard& heard) {
        forget_old();
        for (const sbg_noise& n : noises_) {
            if (n.number > number) heard(n);
        }
    }

private:
    int64_t forget_old();

    sbg_place_host clock_;
    std::deque<sbg_noise> noises_;
    int64_t last_ = 0;
};

}  // namespace stonebreak::minds

struct sbg_noises : stonebreak::minds::Noises {
    using Noises::Noises;
};
