#include "stonebreak/weather.h"

#include "cloud_light.hpp"
#include "lightning.hpp"
#include "pattern_store.hpp"
#include "weather_map.hpp"

#include <cstring>
#include <tuple>

using namespace stonebreak::weather;

static_assert(sizeof(sbw_weather_summon) == sizeof(Summon) && offsetof(sbw_weather_summon, seed) == offsetof(Summon, seed));
static_assert(sizeof(sbw_weather_zone) == sizeof(Zone) && offsetof(sbw_weather_zone, mode) == offsetof(Zone, mode));

struct sbw_weather {
    explicit sbw_weather(int64_t s) : seed(s), field(s), pattern(field) {}

    int64_t seed;
    CloudField field;
    WeatherMap map;
    PatternStore pattern;
    /* The state the map was last brought up to. */
    State now{Mode::Clear, {}, 0.0, 0.0f};
    std::vector<Zone> zones;
    std::vector<Summon> summons;
};

namespace {
State stateOf(const sbw_weather_state& s) {
    return {static_cast<Mode>(s.mode), {reinterpret_cast<const Zone*>(s.zones), static_cast<size_t>(s.zone_count)}, s.seconds, s.day,
            {reinterpret_cast<const Summon*>(s.summons), static_cast<size_t>(s.summon_count)}};
}
} // namespace

void sbw_weather_get_layout(sbw_weather_layout* out) {
    const double lean = static_cast<double>(shared::CLOUD_SHEAR) / std::hypot(WIND_X, WIND_Z);
    *out = {WIND_X, WIND_Z, EPOCH_SECONDS, shared::CLOUD_SLAB_BOTTOM, shared::CLOUD_SLAB_TOP, shared::CLOUD_LOW_TOP,
            shared::CLOUD_RAIN_BASE, static_cast<float>(lean * WIND_X), static_cast<float>(lean * WIND_Z), shared::CLOUD_CELL,
            static_cast<int32_t>(shared::CLOUD_MAP_CELLS), WeatherMap::SIZE, static_cast<int32_t>(LandMap::CELL),
            shared::CLOUD_CALM_TOP};
}

sbw_weather* sbw_weather_create(int64_t seed) { return new sbw_weather(seed); }

void sbw_weather_destroy(sbw_weather* w) { delete w; }

void sbw_weather_force_inversion(sbw_weather* w, float strength) { w->field.forceInversion(strength); }

int32_t sbw_weather_update(sbw_weather* w, const sbw_weather_state* state, double x, double z, float dt, int32_t snap) {
    w->now = stateOf(*state);
    w->zones.assign(w->now.zones.begin(), w->now.zones.end());
    w->summons.assign(w->now.summoned.begin(), w->now.summoned.end());
    w->now.zones = w->zones;
    w->now.summoned = w->summons;
    w->map.update(w->field, w->now, x, z, dt, snap != 0);
    return w->map.version();
}

void sbw_weather_set_land(sbw_weather* w, int32_t cell_x, int32_t cell_z, float heat, float moisture, float swing) {
    w->field.land().set(cell_x, cell_z, {heat, moisture, swing});
}

void sbw_weather_texels(const sbw_weather* w, float* first, float* second, float* span) {
    w->map.copy(first, second);
    std::tie(span[0], span[1]) = w->map.span();
}

void sbw_weather_column(const sbw_weather* w, const sbw_weather_state* state, double x, double z, double seconds,
                        float ground, sbw_cloud_column* out) {
    const CloudLocal local = state != nullptr ? w->field.local(stateOf(*state), x, z) : w->map.sample(x, z);
    const CloudColumn c = w->field.column(local, x, z, seconds);
    /* The ground cuts off the cloud's bottom, and a peak above it stands clear. */
    const float base = std::max(c.base, ground);
    *out = c.cover > 0.0f && base < c.top ? sbw_cloud_column{c.cover, base, c.top, c.rain, c.storm} : sbw_cloud_column{};
}

int32_t sbw_weather_storms(const sbw_weather* w, const sbw_weather_state* state, double x, double z, double range,
                           float* out, int32_t cap) {
    static_assert(sizeof(StormBody) == SBW_STORM_FLOATS * sizeof(float));
    std::vector<StormBody> bodies;
    for (const Storm& s : w->field.storms(stateOf(*state), x, z, range)) bodies.push_back(Storms::body(s, x, z, state->seconds));
    std::sort(bodies.begin(), bodies.end(), [](const StormBody& a, const StormBody& b) {
        return a.super != b.super ? a.super > b.super : std::hypot(a.x, a.z) < std::hypot(b.x, b.z);
    });
    const auto n = std::min(static_cast<int32_t>(bodies.size()), cap);
    std::memcpy(out, bodies.data(), static_cast<size_t>(n) * sizeof(StormBody));
    return n;
}

float sbw_weather_gloom(const sbw_weather* w, double x, double z) { return w->field.gloom(w->now, x, z); }

int32_t sbw_weather_strikes(const sbw_weather* w, double from, double to, double x, double z, double range,
                            sbw_lightning_strike* out, int32_t cap) {
    std::vector<Storm> supers = w->field.storms(w->now, x, z, range + 1500.0);
    std::erase_if(supers, [](const Storm& s) { return !s.super; });
    const auto strikes = strikesBetween(w->seed, from, to, x, z, range, [&](double sx, double sz, double seconds) {
        const CloudColumn c = w->field.column(w->map.sample(sx, sz), sx, sz, seconds);
        if (c.cover <= 0.5f || c.storm <= 0.5f) return 0.0f;
        for (const Storm& s : supers) {
            if (std::hypot(s.x - cloudX(sx, seconds), s.z - cloudZ(sz, seconds)) < 2.6 * static_cast<double>(s.radius())) return FIERCEST;
        }
        return 1.0f;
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
