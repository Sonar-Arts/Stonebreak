#include "game/minds/noise.hpp"

#include "game/java_math.hpp"

namespace stonebreak::minds {

float loud_reach(float loudness, float ears) { return loudness * SBG_LOUD_BLOCKS * (ears / SBG_LOUD_EARS); }

float loud_strength(float loudness, float distance, float ears) {
    const float reach = loud_reach(loudness, ears);
    return reach <= 0 || distance >= reach ? 0 : 1.0f - distance / reach;
}

// So that no number of points makes anybody silent or unseen.
float stealth_factor(float points) { return 1.0f / (1.0f + 0.1f * java::max(0, points)); }

int64_t Noises::forget_old() {
    const int64_t now = clock_.nanos(clock_.user);
    while (!noises_.empty() && now - noises_.front().time > SBG_NOISE_NANOS) noises_.pop_front();
    return now;
}

void Noises::make(const Vec3d& at, float loudness, int64_t source) {
    if (!(loudness > 0)) return;
    const int64_t now = forget_old();
    noises_.push_back({++last_, now, source, at.x, at.y, at.z, loudness, 0});
}

}  // namespace stonebreak::minds
