// What a place has for the minds in it, and what they ask about it.
#pragma once

#include "game/living/place.hpp"
#include "game/minds/noise.hpp"
#include "game/minds/paths.hpp"
#include "game/minds/roster.hpp"

#include <limits>
#include <memory>
#include <mutex>

namespace stonebreak::minds {

constexpr double kNoHeight = -std::numeric_limits<double>::infinity();

struct Around {
    std::unique_ptr<sbg_noises> noises;
    std::shared_ptr<Roster> roster;
    std::mutex paths_mutex;  // other threads ask how busy it is
    std::shared_ptr<Paths> paths;
    bool paths_over = false;
};

float light(const living::Place& place, const Vec3d& p);
double ground(const living::Place& place, double x, double z, double y);
double water(const living::Place& place, const Vec3d& p);
double peak(const living::Place& place, double x, double z, double y);
double cover(const living::Place& place, const Vec3d& p, int32_t around);
bool is_free(const living::Place& place, const Vec3d& p, float around);

}  // namespace stonebreak::minds
