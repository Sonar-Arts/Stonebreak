#include "game/minds/around.hpp"

#include "game/java_math.hpp"

#include <algorithm>
#include <cmath>

namespace stonebreak::living {

Place::Place(const World* world, int32_t flags, const sbg_place_host& host)
    : world_(world), flags_(flags), host_(host), around_(std::make_unique<minds::Around>()) {
    if (world != nullptr) around_->noises = std::make_unique<sbg_noises>(host_);
}
Place::~Place() = default;

minds::Noises* Place::noises() const { return around_->noises.get(); }
minds::Roster* Place::roster() const { return around_->roster.get(); }
std::shared_ptr<minds::Roster> Place::roster_kept() const { return around_->roster; }
void Place::watch(std::shared_ptr<minds::Roster> roster) const { around_->roster = std::move(roster); }

std::shared_ptr<minds::Paths> Place::paths(bool start) const {
    const std::lock_guard lock(around_->paths_mutex);
    if (around_->paths == nullptr && start && world_ != nullptr && !around_->paths_over) {
        if (cp_world* const physics = ground()) around_->paths = std::make_shared<minds::Paths>(physics, world_->min_y(), world_->max_y());
    }
    return around_->paths;
}

void Place::end_paths() const {
    const std::lock_guard lock(around_->paths_mutex);
    around_->paths_over = true;
    if (around_->paths != nullptr) around_->paths->end();
    around_->paths.reset();
}

}  // namespace stonebreak::living

namespace stonebreak::minds {

namespace {

constexpr float kCovered = 0.1f;

}  // namespace

// Torches do not count: the cells keep no light that could be asked for.
float light(const living::Place& place, const Vec3d& p) {
    const float day = place.daylight();
    const World* const world = place.world();
    if (world == nullptr) return day;
    int64_t top = world->min_y();
    if (!world->closed() && cv_surface_y(world->voxels(), java::floor_long(p.x), java::floor_long(p.z), &top) < 0) throw Error("cv_surface_y failed");
    return std::floor(p.y + 1) < static_cast<double>(top) ? java::min(kCovered, day) : day;
}

double ground(const living::Place& place, double x, double z, double y) {
    cp_world* const w = place.ground();
    if (w == nullptr) return kNoHeight;
    const living::Origin o(w);
    return cn_probe_ground_level(w, x - o.x, z - o.z, y - o.y, 5, 10, SBG_STOPS_MOB) + o.y;
}

double water(const living::Place& place, const Vec3d& p) {
    cp_world* const w = place.ground();
    if (w == nullptr) return kNoHeight;
    const living::Origin o(w);
    return cn_probe_fluid_top(w, p.x - o.x, p.y - o.y, p.z - o.z, 1, 3, SBG_FLUID_WATER) + o.y;
}

double peak(const living::Place& place, double x, double z, double y) {
    cp_world* const w = place.ground();
    if (w == nullptr) return kNoHeight;
    const living::Origin o(w);
    return cn_probe_column_peak(w, x - o.x, z - o.z, y - o.y, 32, SBG_STOPS_MOB) + o.y;
}

double cover(const living::Place& place, const Vec3d& p, int32_t around) {
    double top = p.y;
    for (int32_t dx = -around; dx <= around; ++dx) {
        for (int32_t dz = -around; dz <= around; ++dz) top = std::max(top, peak(place, p.x + dx, p.z + dz, p.y));
    }
    return top;
}

// Land that is not loaded counts as free: who asks decides whether to swerve now, and would swerve from nothing at the edge of the known world.
bool is_free(const living::Place& place, const Vec3d& p, float around) {
    cp_world* const w = place.ground();
    if (w == nullptr) return true;
    const living::Origin o(w);
    return cn_probe_clear(w, p.x - o.x, p.y - o.y, p.z - o.z, around, SBG_STOPS_MOB) != 0;
}

}  // namespace stonebreak::minds
