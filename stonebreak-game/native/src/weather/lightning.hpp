/* Where and when lightning strikes, with nothing sent over the network: weather time is cut into short buckets and the
 * sky into cells that ride the wind; a hash of (seed, bucket, cell) says whether a cell flashes in a bucket, and the
 * strike lands if a thundercloud stands there. Everyone sees the same bolt at the same moment. */
#pragma once

#include "cloud_field.hpp"

#include <functional>
#include <vector>

namespace stonebreak::weather {

struct Strike {
    double seconds, x, z;
    uint64_t seed;  /* for the bolt's shape and sound */
};

/* How fiercely it storms over a world column at a weather time: 0 = no thundercloud, 1 = one, up to FIERCEST. */
constexpr float FIERCEST = 3.0f;
using StormsAt = std::function<float(double x, double z, double seconds)>;

/* Strikes with from <= seconds < to within `range` blocks of a world column, in time order. */
std::vector<Strike> strikesBetween(int64_t seed, double from, double to, double x, double z, double range,
                                   const StormsAt& storms);

} // namespace stonebreak::weather
