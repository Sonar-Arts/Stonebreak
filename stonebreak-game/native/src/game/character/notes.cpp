// Buffs, counts, discoveries, and who is in sight.
#include "game/character/notes.hpp"

#include "stonebreak/character.h"

#include "game/java.hpp"
#include "game/java_math.hpp"
#include "game/vec.hpp"

#include <algorithm>
#include <cmath>

namespace stonebreak::character {

void Discoveries::add(Seen& to, std::string name) {
    const auto [at, is_new] = to.names.insert(std::move(name));
    if (is_new) to.rows.insert(to.rows.begin() + std::distance(to.names.begin(), at), at->c_str());
}
void Discoveries::see(int32_t type, std::string_view variant) { add(seen_[type], java::lower(variant)); }
bool Discoveries::seen(int32_t type, std::string_view variant) const {
    const auto it = seen_.find(type);
    return it != seen_.end() && it->second.names.contains(java::lower(variant));
}
void Discoveries::clear() {
    seen_.clear();
    weaknesses_.clear();
}
void Discoveries::put(int32_t type, const std::vector<std::string>& variants) {
    Seen& of = seen_[type];
    of = {};
    for (const std::string& name : variants) add(of, name);
}
const std::vector<const char*>* Discoveries::variants(int32_t type) const {
    const auto it = seen_.find(type);
    return it == seen_.end() ? nullptr : &it->second.rows;
}

}  // namespace stonebreak::character

using namespace stonebreak;

// ---- buffs -----------------------------------------------------------------------------------------------------------------------------------------------------------------

void sbg_buffs_clear(sbg_buffs* b) { *b = {}; }
void sbg_buffs_put(sbg_buffs* b, int32_t kind, float seconds, float strength) {
    if (kind < 0 || kind >= SBG_BUFFS || !(seconds > 0) || !std::isfinite(seconds)) return;
    b->seconds[kind] = java::max(b->seconds[kind], seconds);
    b->strength[kind] = java::max(b->strength[kind], strength);
}
void sbg_buffs_tick(sbg_buffs* b, float seconds) {
    if (!(seconds > 0) || !std::isfinite(seconds)) return;
    for (int32_t i = 0; i < SBG_BUFFS; i++) {
        if (b->seconds[i] > 0 && (b->seconds[i] -= seconds) <= 0) b->seconds[i] = b->strength[i] = 0;
    }
}
float sbg_buffs_pace(const sbg_buffs* b) { return 1 + b->strength[SBG_BUFF_SPEED]; }

// ---- counts -----------------------------------------------------------------------------------------------------------------------------------------------------------------

namespace {
int64_t sum(int64_t a, int64_t b) { return static_cast<int64_t>(static_cast<uint64_t>(a) + static_cast<uint64_t>(b)); }
}  // namespace

void sbg_tally_count(sbg_tally* t, int32_t what, int64_t more) {
    if (what >= 0 && what < SBG_TALLY_COUNTS) t->counts[what] = sum(t->counts[what], more);
}
void sbg_tally_add(sbg_tally* t, int32_t what, double more) {
    if (what >= 0 && what < SBG_TALLY_AMOUNTS) t->amounts[what] += more;
}
void sbg_tally_kill(sbg_tally* t, int32_t type, int64_t more) {
    if (type < 0 || type >= SBG_TALLY_TYPES) return;
    t->kills[type] = sum(t->kills[type], more);
    t->known = static_cast<int64_t>(static_cast<uint64_t>(t->known) | uint64_t{1} << type);
}
void sbg_tally_kills_forget(sbg_tally* t) {
    std::fill(std::begin(t->kills), std::end(t->kills), 0);
    t->known = 0;
}

// ---- sight -------------------------------------------------------------------------------------------------------------------------------------------------------------------

int32_t sbg_sight_due(float* timer, float seconds) {
    *timer += seconds;
    if (*timer < SBG_SIGHT_INTERVAL) return 0;
    *timer = 0;
    return 1;
}

int32_t sbg_sight(const double eye[3], const float front[3], const double* at, int32_t count, uint8_t* seen) {
    const Vec3f ahead{front[0], front[1], front[2]};
    const float length = ahead.length();
    if (length < 0.001f) {
        std::fill_n(seen, std::max(0, count), uint8_t{0});
        return 0;
    }
    const float scale = 1 / length;
    int32_t found = 0;
    for (int32_t i = 0; i < count; i++) {
        const auto dx = static_cast<float>(at[3 * i] - eye[0]), dy = static_cast<float>(at[3 * i + 1] - eye[1]), dz = static_cast<float>(at[3 * i + 2] - eye[2]);
        const bool near = !(dx * dx + dy * dy + dz * dz > SBG_SIGHT_DISTANCE * SBG_SIGHT_DISTANCE);
        seen[i] = near && !((dx * ahead.x + dy * ahead.y + dz * ahead.z) * scale < SBG_SIGHT_CONE) ? 1 : 0;
        found += seen[i];
    }
    return found;
}
