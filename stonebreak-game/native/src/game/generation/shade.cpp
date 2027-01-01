#include "game/generation/shade.hpp"

#include "java_compat.hpp"

#include <cmath>
#include <limits>

namespace stonebreak::generation {

namespace {

constexpr double WARP = 200.0;     // how far the borders wander, in blocks
constexpr int64_t WARP_CELL = 384;  // and over what length

constexpr uint64_t SALT_REGION = 0x5348414445524547U;
constexpr uint64_t SALT_JITTER_X = 0x534841444A495458U;
constexpr uint64_t SALT_JITTER_Z = 0x534841444A49545AU;
constexpr uint64_t SALT_WARP_X = 0x5348414457415258U;
constexpr uint64_t SALT_WARP_Z = 0x534841445741525AU;

// By chance, from 0 to 1 without 1, for a cell of some lattice.
double chance(int64_t seed, int64_t a, int64_t b, uint64_t salt) {
    uint64_t h = static_cast<uint64_t>(seed) ^ salt;
    h = splitmix64Finalize(h + static_cast<uint64_t>(a) * 0x9E3779B97F4A7C15U);
    h = splitmix64Finalize(h + static_cast<uint64_t>(b) * 0xC2B2AE3D27D4EB4FU);
    return static_cast<double>(h >> 11) * 0x1.0p-53;
}

double value_noise(int64_t seed, int64_t x, int64_t z, uint64_t salt) {
    const int64_t ix = floorDiv64(x, WARP_CELL);
    const int64_t iz = floorDiv64(z, WARP_CELL);
    double fx = static_cast<double>(x - ix * WARP_CELL) / static_cast<double>(WARP_CELL);
    double fz = static_cast<double>(z - iz * WARP_CELL) / static_cast<double>(WARP_CELL);
    fx = fx * fx * (3.0 - 2.0 * fx);
    fz = fz * fz * (3.0 - 2.0 * fz);
    const double v00 = chance(seed, ix, iz, salt);
    const double v10 = chance(seed, ix + 1, iz, salt);
    const double v01 = chance(seed, ix, iz + 1, salt);
    const double v11 = chance(seed, ix + 1, iz + 1, salt);
    const double a = v00 + (v10 - v00) * fx;
    const double b = v01 + (v11 - v01) * fx;
    return a + (b - a) * fz;
}

}  // namespace

bool is_shade_region(int64_t seed, int64_t x, int64_t z) {
    const double wx = static_cast<double>(x) + WARP * (2.0 * value_noise(seed, x, z, SALT_WARP_X) - 1.0);
    const double wz = static_cast<double>(z) + WARP * (2.0 * value_noise(seed, x, z, SALT_WARP_Z) - 1.0);
    const auto cx = static_cast<int64_t>(std::floor(wx / SHADE_REGION));
    const auto cz = static_cast<int64_t>(std::floor(wz / SHADE_REGION));
    double best = std::numeric_limits<double>::max();
    int64_t bx = cx;
    int64_t bz = cz;
    for (int64_t gz = cz - 1; gz <= cz + 1; gz++) {
        for (int64_t gx = cx - 1; gx <= cx + 1; gx++) {
            const double px = (static_cast<double>(gx) + 0.15 + 0.7 * chance(seed, gx, gz, SALT_JITTER_X)) * SHADE_REGION;
            const double pz = (static_cast<double>(gz) + 0.15 + 0.7 * chance(seed, gx, gz, SALT_JITTER_Z)) * SHADE_REGION;
            const double d = (px - wx) * (px - wx) + (pz - wz) * (pz - wz);
            if (d < best) {
                best = d;
                bx = gx;
                bz = gz;
            }
        }
    }
    return chance(seed, bx, bz, SALT_REGION) < SHADE_CHANCE;
}

}  // namespace stonebreak::generation
