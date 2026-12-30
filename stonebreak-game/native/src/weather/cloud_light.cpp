#include "cloud_light.hpp"

#include "cloud_field.hpp"

namespace stonebreak::weather {

namespace {
constexpr double SLAB_BASE_M = 1500.0, SLAB_TOP_M = 4000.0, HIGH_M = 9000.0;
constexpr double EARTH_RADIUS_M = 6.371e6;
/* Half-width of the sun's edge on the cloud's horizon, radians. */
constexpr double SUN_EDGE = 0.005;
constexpr double DEGREES = 57.29577951308232;
/* Zenith optical depth at 610, 550 and 465 nm of the air, and of a clear day's haze. */
constexpr double RAYLEIGH[3] = {0.06, 0.097, 0.19};
constexpr double AEROSOL[3] = {0.10, 0.103, 0.11};

double altitude(float y) {
    const float bottom = shared::CLOUD_SLAB_BOTTOM, top = shared::CLOUD_SLAB_TOP;
    if (y <= top) return SLAB_BASE_M + (SLAB_TOP_M - SLAB_BASE_M) * clamp((y - bottom) / (top - bottom), 0.0f, 1.0f);
    return SLAB_TOP_M + (HIGH_M - SLAB_TOP_M) * clamp((y - top) / (shared::CLOUD_HIGH_TOP - top), 0.0f, 1.0f);
}

/* The sun's elevation over the horizon of a cloud at `metres`, radians. */
double elevation(float sunY, double metres) {
    return std::asin(static_cast<double>(clamp(sunY, -1.0f, 1.0f))) + std::sqrt(2.0 * metres / EARTH_RADIUS_M);
}

double airMass(double e) { return 1.0 / (std::sin(e) + 0.50572 * std::pow(e * DEGREES + 6.07995, -1.6364)); }
} // namespace

bool sunLightsHighestCloud(float sunY) { return elevation(sunY, HIGH_M) > -SUN_EDGE; }

void bakeSunlight(float sunY, float aerosol, float strength, int count, float* rgb) {
    const float bottom = shared::CLOUD_SLAB_BOTTOM, top = shared::CLOUD_HIGH_TOP;
    for (int i = 0; i < count; i++) {
        const double e = elevation(sunY, altitude(bottom + (top - bottom) * static_cast<float>(i) / static_cast<float>(count - 1)));
        const double t = std::clamp((e + SUN_EDGE) / (2.0 * SUN_EDGE), 0.0, 1.0);
        const double lit = t * t * (3.0 - 2.0 * t);
        double through[3] = {};
        if (lit > 0.0) {
            const double m = airMass(std::max(e, -SUN_EDGE)) - 1.0;
            for (int c = 0; c < 3; c++) through[c] = std::exp(-(RAYLEIGH[c] + AEROSOL[c] * static_cast<double>(aerosol)) * m);
        }
        const double scale = lit > 0.0 ? lit * std::cbrt(through[0]) / through[0] : 0.0;
        for (int c = 0; c < 3; c++) rgb[3 * i + c] = static_cast<float>(through[c] * scale) * strength;
    }
}

} // namespace stonebreak::weather
