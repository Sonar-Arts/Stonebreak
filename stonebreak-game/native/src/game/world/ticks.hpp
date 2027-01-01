// Twenty ticks a second out of whatever time a frame brings. What a slow frame cannot make up for in two ticks stays for the next ones.
#pragma once

#include <algorithm>
#include <cmath>
#include <cstdint>

namespace stonebreak {

class Ticks {
public:
    int32_t take(float seconds) {
        left_ += std::isfinite(seconds) ? std::max(0.0f, seconds) : 0.0f;
        int32_t n = 0;
        while (left_ >= kTick && n < kMost) {
            left_ -= kTick;
            n++;
        }
        return n;
    }

private:
    static constexpr float kTick = 1.0f / 20.0f;
    static constexpr int32_t kMost = 2;
    float left_ = 0;
};

}  // namespace stonebreak
