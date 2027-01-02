#include "game/server/limits.hpp"

#include <algorithm>
#include <cmath>

namespace stonebreak::server {

bool TokenBucket::try_take(double amount, int64_t now) {
    if (available(now) < amount) return false;
    tokens_ -= amount;
    return true;
}

double TokenBucket::available(int64_t now) {
    if (started_) {
        const int64_t elapsed = std::max<int64_t>(0, now - last_);
        tokens_ = std::min(capacity_, tokens_ + static_cast<double>(elapsed) * per_nano_);
    }
    started_ = true;
    last_ = now;
    return tokens_;
}

void TokenBucket::fill(int64_t now) {
    tokens_ = capacity_;
    last_ = now;
    started_ = true;
}

bool MovementGuard::allow_move(double from_x, double from_y, double from_z, double to_x, double to_y, double to_z, int64_t now) {
    const double across = horizontal_distance(from_x, from_z, to_x, to_z);
    const double up = to_y - from_y;
    const double rise = up != up ? up : std::max(0.0, up);  // not a number is no climb of 0
    if (!std::isfinite(across) || !std::isfinite(rise)) {
        refusals_++;
        return false;
    }
    if (budget_.available(now) >= across && climb_.available(now) >= rise) {
        budget_.try_take(across, now);
        climb_.try_take(rise, now);
        return true;
    }
    refusals_++;
    return false;
}

bool MovementGuard::should_correct(int64_t now) {
    if (corrected_ && now - last_correction_ < CORRECTION_INTERVAL_NANOS) return false;
    corrected_ = true;
    last_correction_ = now;
    return true;
}

void MovementGuard::reset(int64_t now) {
    budget_.fill(now);
    climb_.fill(now);
}

double MovementGuard::horizontal_distance(double from_x, double from_z, double to_x, double to_z) {
    const double dx = to_x - from_x, dz = to_z - from_z;
    return std::sqrt(dx * dx + dz * dz);
}

}  // namespace stonebreak::server
