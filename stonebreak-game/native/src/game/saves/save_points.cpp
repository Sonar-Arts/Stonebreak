#include "game/saves/save_points.hpp"

#include "game/error.hpp"
#include "stonebreak/saves.h"

#include <utility>

namespace stonebreak::saves {

int32_t SavePoints::begin(int32_t kind, int32_t there) {
    const std::lock_guard lock(mutex_);
    if (suspended_) return 0;
    const bool whole = (there & SBG_SAVE_WORLD) != 0 && (there & SBG_SAVE_CUBES) != 0;
    switch (kind) {
        case SBG_SAVE_ALL:
            if (!whole) throw Error("Save service not initialized");
            return there;
        case SBG_SAVE_ONLY_CUBES: return there & SBG_SAVE_CUBES;
        case SBG_SAVE_FLUSH: return whole ? there : there & SBG_SAVE_CUBES;
        case SBG_SAVE_AUTO:
            if (closed_ || !whole || auto_runs_) return 0;
            auto_runs_ = true;
            return there;
        default: throw Error("no kind of save: " + std::to_string(kind));
    }
}

void SavePoints::auto_end() {
    const std::lock_guard lock(mutex_);
    auto_runs_ = false;
}
bool SavePoints::auto_runs() const {
    const std::lock_guard lock(mutex_);
    return auto_runs_;
}

int64_t SavePoints::played(int64_t now) {
    const std::lock_guard lock(mutex_);
    return static_cast<int64_t>(static_cast<uint64_t>(now) - static_cast<uint64_t>(std::exchange(counted_, now)));
}

void SavePoints::suspend() {
    const std::lock_guard lock(mutex_);
    suspended_ = true;
}
void SavePoints::resume(int64_t now) {
    const std::lock_guard lock(mutex_);
    counted_ = now;
    suspended_ = false;
}
bool SavePoints::suspended() const {
    const std::lock_guard lock(mutex_);
    return suspended_;
}

bool SavePoints::close() {
    const std::lock_guard lock(mutex_);
    return !std::exchange(closed_, true);
}
bool SavePoints::closed() const {
    const std::lock_guard lock(mutex_);
    return closed_;
}

}  // namespace stonebreak::saves
