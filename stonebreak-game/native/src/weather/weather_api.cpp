#include "stonebreak/weather.h"

#include "cloud_light.hpp"
#include "lightning.hpp"
#include "pattern_store.hpp"
#include "weather_map.hpp"

using namespace stonebreak::weather;

static_assert(sizeof(sbw_weather_zone) == sizeof(Zone) && offsetof(sbw_weather_zone, mode) == offsetof(Zone, mode));
static_assert(sizeof(CloudLocal) == 4 * sizeof(float));

struct sbw_weather {
    explicit sbw_weather(int64_t s) : seed(s), field(s), pattern(field) {}

    int64_t seed;
    CloudField field;
    WeatherMap map;
    PatternStore pattern;
};

namespace {
State stateOf(const sbw_weather_state& s) {
    return {static_cast<Mode>(s.mode), {reinterpret_cast<const Zone*>(s.zones), static_cast<size_t>(s.zone_count)}, s.seconds};
}
} // namespace

void sbw_weather_get_layout(sbw_weather_layout* out) {
    const double lean = static_cast<double>(shared::CLOUD_SHEAR) / std::hypot(WIND_X, WIND_Z);
    *out = {WIND_X, WIND_Z, EPOCH_SECONDS, shared::CLOUD_SLAB_BOTTOM, shared::CLOUD_SLAB_TOP, shared::CLOUD_HIGH_TOP,
            shared::CLOUD_RAIN_BASE, static_cast<float>(lean * WIND_X), static_cast<float>(lean * WIND_Z), shared::CLOUD_CELL, static_cast<int32_t>(shared::CLOUD_MAP_CELLS), WeatherMap::SIZE};
}

sbw_weather* sbw_weather_create(int64_t seed) { return new sbw_weather(seed); }

void sbw_weather_destroy(sbw_weather* w) { delete w; }

void sbw_weather_force_inversion(sbw_weather* w, float strength) { w->field.forceInversion(strength); }

int32_t sbw_weather_update(sbw_weather* w, const sbw_weather_state* state, double x, double z, float dt, int32_t snap) {
    w->map.update(w->field, stateOf(*state), x, z, dt, snap != 0);
    return w->map.version();
}

const float* sbw_weather_texels(const sbw_weather* w) { return w->map.texels(); }

void sbw_weather_column(const sbw_weather* w, const sbw_weather_state* state, double x, double z, double seconds,
                        float ground, sbw_cloud_column* out) {
    CloudLocal local;
    if (state != nullptr) {
        const State s = stateOf(*state);
        local = w->field.local(w->field.climate(s.mode, s.zones, x, z, seconds), x, z, seconds);
    } else {
        local = w->map.sample(x, z);
    }
    const CloudColumn c = w->field.column(local, x, z, seconds);
    /* The ground cuts off the cloud's bottom, and a peak above it stands clear. */
    const float base = std::max(c.base, ground);
    *out = c.cover > 0.0f && base < c.top ? sbw_cloud_column{c.cover, base, c.top, c.rain, c.storm} : sbw_cloud_column{};
}

int32_t sbw_weather_strikes(const sbw_weather* w, double from, double to, double x, double z, double range,
                            sbw_lightning_strike* out, int32_t cap) {
    const auto strikes = strikesBetween(w->seed, from, to, x, z, range, [w](double sx, double sz, double seconds) {
        const CloudColumn c = w->field.column(w->map.sample(sx, sz), sx, sz, seconds);
        return c.cover > 0.5f && c.storm > 0.5f;
    });
    const auto n = std::min(static_cast<int32_t>(strikes.size()), cap);
    for (int32_t i = 0; i < n; i++) {
        const Strike& s = strikes[static_cast<size_t>(i)];
        out[i] = {s.seconds, s.x, s.z, static_cast<int64_t>(s.seed)};
    }
    return n;
}

void sbw_weather_prepare_pattern(sbw_weather* w, int64_t epoch, int64_t x, int64_t z, int32_t size) {
    w->pattern.prepare(epoch, x, z, size);
}

void sbw_weather_fill_pattern(sbw_weather* w, int64_t epoch, int64_t x, int64_t z, int32_t width, int32_t height,
                              uint32_t* out) {
    w->pattern.fill(epoch, x, z, width, height, out);
}

int32_t sbw_weather_sunlight(float sun_y, float aerosol, float strength, int32_t count, float* rgb) {
    bakeSunlight(sun_y, aerosol, strength, count, rgb);
    return sunLightsHighestCloud(sun_y) ? 1 : 0;
}
