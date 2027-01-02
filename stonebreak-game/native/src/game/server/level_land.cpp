// The land of a level: what is loaded, and where players begin.
#include "game/server/level_inside.hpp"

#include "game/java.hpp"
#include "game/java_math.hpp"
#include "stonebreak/options.h"

#include <chrono>
#include <cmath>
#include <string>
#include <thread>

namespace stonebreak::server {

namespace {

using std::chrono::milliseconds;
using std::chrono::seconds;
using std::chrono::steady_clock;

constexpr int32_t kBandBelow = 16, kBandAbove = 8;  // around the surface of each column, blocks
constexpr int64_t kBefore = 4;                      // so many 16 blocks around where players begin are loaded before anybody comes
constexpr int32_t kChosenReach = static_cast<int32_t>(kBefore) * 16 - 1;  // a place that somebody chose moves at most so far: only there is land
constexpr int32_t kMostAttempts = 256;
constexpr auto kPatience = seconds(15);

bool same(const std::vector<cv_center>& a, const std::vector<cv_center>& b) {
    return std::equal(a.begin(), a.end(), b.begin(), b.end(), [](const cv_center& p, const cv_center& q) {
        return p.x == q.x && p.y == q.y && p.z == q.z && p.radius_h == q.radius_h && p.radius_v == q.radius_v && p.band_below == q.band_below && p.band_above == q.band_above;
    });
}

std::string text(const Vec3d& p) { return "(" + java::to_string(p.x) + ", " + java::to_string(p.y) + ", " + java::to_string(p.z) + ")"; }

Vec3d vec(const generation::Spot& s) { return {s[0], s[1], s[2]}; }

}  // namespace

cv_center Level::center(const Vec3d& at, int32_t across, int32_t up) {
    return {java::floor_long(at.x), java::floor_long(at.y), java::floor_long(at.z), across, up, kBandBelow, kBandAbove};
}

// ---- The stream -----------------------------------------------------------------------------------------------------------------------------

void Inside::set_centers(std::vector<cv_center> centers) { centers_ = std::move(centers); }

// Nobody anywhere: the land where players begin stays.
void Inside::apply_centers() {
    if (held_ || stream_ == nullptr) return;
    std::vector<cv_center> now = centers_;
    if (now.empty()) now.push_back(center(idle_, SBG_DEFAULT_RENDER_DISTANCE * 16, SBG_DEFAULT_VERTICAL_RENDER_DISTANCE));
    if (applied_ && same(*applied_, now)) return;
    if (cv_stream_set_centers(stream_, now.data(), static_cast<int32_t>(now.size())) < 0) throw Error(std::string("cv_stream_set_centers: ") + cv_last_error());
    applied_ = std::move(now);
}

void Inside::stream(const cv_budget& budget) {
    if (stream_ == nullptr || held_) return;
    const struct Streaming {
        bool& flag;
        explicit Streaming(bool& f) : flag(f) { flag = true; }
        ~Streaming() { flag = false; }
    } streaming(streaming_);
    world_->stream(stream_, budget);
}

void Inside::hold_stream() {
    held_ = true;
    world_->random().restart();
    world_->settle();
}

// Loads around a place until `done`; not for ever.
template <class Done, class Tell>
void Inside::stream_until(const Vec3d& at, const Done& done, const Tell& tell) {
    const cv_center c = center(at, SBG_DEFAULT_RENDER_DISTANCE * 16, SBG_DEFAULT_VERTICAL_RENDER_DISTANCE);
    if (cv_stream_set_centers(stream_, &c, 1) < 0) throw Error(std::string("cv_stream_set_centers: ") + cv_last_error());
    applied_.reset();
    const auto give_up = steady_clock::now() + kPatience;
    for (;;) {
        may_go_on();
        stream(kUnlimited);
        tell();
        if (done()) return;
        if (steady_clock::now() >= give_up) {
            log::error("The land where players begin is not all there within 15 s");
            return;
        }
        std::this_thread::sleep_for(milliseconds(5));
    }
}

double Inside::drawn(int64_t x, int64_t z) const {
    int32_t all = 0, there = 0;
    for (int64_t dx = -kBefore; dx <= kBefore; ++dx) {
        for (int64_t dz = -kBefore; dz <= kBefore; ++dz) {
            if (dx * dx + dz * dz > kBefore * kBefore) continue;
            ++all;
            if (column_ready((x + dx) * 16 >> 5, (z + dz) * 16 >> 5)) ++there;
        }
    }
    return static_cast<double>(there) / all;
}

// Before anything meets it: as it is with its caves and its trees.
void Inside::load_around(const Vec3d& at) {
    const int64_t x = java::floor_long(at.x / 16.0), z = java::floor_long(at.z / 16.0);
    double part = 0;
    stream_until(at, [&] { return part >= 1; }, [&] { report("terrain", part = drawn(x, z)); });
}

void Inside::load_land(const std::vector<cv_center>& centers, int32_t patience) {
    // What was seen from other places would stay for a while: so first all of it goes.
    if (!centers.empty() && !world_->cubes().empty() && !settles({}, 4 * patience)) throw Error("the land does not go");
    // On a busy machine two plans sometimes go on taking turns: then all of it goes, and is asked for again.
    for (int32_t tries = 0; !settles(centers, tries < 4 ? patience : 4 * patience); ++tries) {
        if (tries >= 4 || !settles({}, 4 * patience)) throw Error("the land does not settle");
    }
}

// The stream looks again and again at what can be seen from the centers; it has settled once three plans in a row changed nothing.
bool Inside::settles(const std::vector<cv_center>& centers, int32_t patience) {
    if (held_) throw Error("the land is held as it is");
    if (cv_stream_set_centers(stream_, centers.data(), static_cast<int32_t>(centers.size())) < 0) throw Error(std::string("cv_stream_set_centers: ") + cv_last_error());
    applied_.reset();
    const auto give_up = steady_clock::now() + seconds(patience);
    std::optional<cv_stream_stats> settled;
    for (;;) {
        stream(kUnlimited);
        cv_stream_stats s{};
        cv_stream_stats_get(stream_, &s);
        const bool idle = s.cubes_queued == 0 && s.cubes_generating == 0 && s.cubes_meshing == 0 && s.populating == 0 && s.installs_pending == 0 && s.meshes_pending == 0 &&
                          s.unloads_pending == 0;
        if (!idle || s.plan_pending != 0 || (settled && s.level_changes_total != settled->level_changes_total)) {
            settled.reset();
        } else if (!settled) {
            settled = s;
        } else if (centers.empty() ? s.cubes_loaded == 0 : s.plans_total >= settled->plans_total + 3) {
            return true;
        }
        if (steady_clock::now() > give_up) return false;
        std::this_thread::sleep_for(milliseconds(1));
    }
}

// ---- Where players begin --------------------------------------------------------------------------------------------------------------------

// The land for who looks for a place on it. What is asked of the generator is only asked while it is there.
sbg_land Inside::land() {
    sbg_land l{};
    l.user = this;
    l.world = world_.get();
    l.ready = [](void* user, int64_t cx, int64_t cz) { return static_cast<Inside*>(user)->column_ready(cx, cz) ? 1 : 0; };
    l.biome = [](void* user, int32_t x, int32_t z) -> int32_t {
        const int32_t biome = static_cast<Inside*>(user)->terrain_->exact().column(x, z).biome;
        return biome >= 0 && biome < SBG_BIOMES ? biome : SBG_BIOME_PLAINS;
    };
    l.height = [](void* user, int32_t x, int32_t z) -> int32_t { return static_cast<Inside*>(user)->terrain_->exact().column(x, z).height; };
    l.made_water = [](void* user, int64_t x, int64_t z) -> int32_t {
        if (x != static_cast<int32_t>(x) || z != static_cast<int32_t>(z)) throw Error("integer overflow");
        return static_cast<Inside*>(user)->terrain_->exact().column(x, z).water_level;
    };
    return l;
}

// The saved place, or the one somebody chose on a map: its column, when that is good on the real land. In a ravine, a sinkhole, the mouth of a cave or
// under water it moves to the nearest column that is; without one it is the floor of its own.
Vec3d Inside::chosen_spawn(const std::array<double, 3>& at) {
    const int32_t x = java::to_int(std::floor(at[0])), z = java::to_int(std::floor(at[2]));
    const Vec3d candidate{static_cast<double>(x), static_cast<double>(terrain_->exact().column(x, z).height + 1), static_cast<double>(z)};
    load_around(candidate);
    const sbg_land l = land();
    const auto surface = generation::nearest_spawn(content(), generation::Land(&l), x, z, kChosenReach);
    if (!surface) return on_surface(candidate);
    const Vec3d found = vec(*surface);
    if (java::floor_long(found.x) != x || java::floor_long(found.z) != z) {
        log::info("Chosen spawn column (" + std::to_string(x) + ", " + std::to_string(z) + ") is a pit or flooded; moved to nearest surface " + text(found));
    }
    return found;
}

Vec3d Inside::find_spawn() {
    generation::SpawnSearch search(seed_, 0);
    const sbg_land l = land();
    const generation::Land looked_at(&l);
    Vec3d last;
    for (int32_t attempt = 0; attempt < kMostAttempts; ++attempt) {
        report("spawn", 1.0 - std::pow(0.5, attempt));  // it moves on, and never says that it is over
        sbg_spawn_place place{};
        const bool found = search.next(looked_at, place);
        last = {static_cast<double>(place.x), static_cast<double>(place.y), static_cast<double>(place.z)};
        if (!found) log::warn("No land surface found within " + std::to_string(place.attempt) + " attempts; falling back to " + text(last));
        stream_until(last, [&] { return column_ready(place.x >> 5, place.z >> 5); }, [] {});
        if (const auto accepted = generation::accept_spawn(content(), looked_at, {last.x, last.y, last.z})) {
            load_around(vec(*accepted));
            return vec(*accepted);
        }
    }
    load_around(last);
    return on_surface(last);
}

// Down to the real ground: the land as it was made knows nothing of what has been cut out of it.
Vec3d Inside::on_surface(const Vec3d& at) {
    const int64_t x = java::floor_long(at.x), z = java::floor_long(at.z);
    const sbg_land l = land();
    const generation::Land looked_at(&l);
    const int64_t y = generation::stand_below(content(), looked_at, x, z, std::min<int64_t>(SBG_MAX_Y - 1, looked_at.top(x, z)));
    return y == SBG_NO_STAND ? at : Vec3d{static_cast<double>(x) + 0.5, static_cast<double>(y), static_cast<double>(z) + 0.5};
}

}  // namespace stonebreak::server
