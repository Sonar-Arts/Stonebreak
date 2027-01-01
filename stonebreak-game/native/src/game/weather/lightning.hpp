// Where and when lightning strikes. Nobody sends it: time is cut into buckets and the sky into cells, a hash of seed, bucket and cell says whether the
// cell flashes, and it only does out of a storm cloud. Everybody with the same seed and clock sees the same bolt.
#pragma once

#include "game/weather/clouds.hpp"

#include <functional>
#include <vector>

namespace stonebreak::lightning {

// The cloud over a place of the world at a moment.
using Columns = std::function<Column(double x, double z, double seconds)>;

std::vector<sbg_strike> between(int64_t seed, double from, double to, double x, double z, double range, const Columns& columns);

}  // namespace stonebreak::lightning
