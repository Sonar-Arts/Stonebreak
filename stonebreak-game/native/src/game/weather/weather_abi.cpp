// stonebreak/weather.h
#include "game/abi.hpp"
#include "game/handle.hpp"
#include "game/java.hpp"
#include "game/weather/clock.hpp"
#include "game/weather/clouds.hpp"
#include "game/weather/lightning.hpp"
#include "game/weather/map.hpp"
#include "game/weather/relief.hpp"
#include "game/weather/surface.hpp"
#include "game/weather/weather.hpp"

#include "game/java_math.hpp"

#include <algorithm>
#include <cstddef>
#include <limits>

using namespace stonebreak;
using abi::give;
using abi::guard;
using abi::need;

struct sbg_clock {
    WorldClock it;
};
struct sbg_clouds {
    CloudField it;
};
struct sbg_weather {
    Weather it;
};
struct sbg_weather_map {
    WeatherMap it;
};
struct sbg_relief {
    TerrainRelief it;
};

// The engine's structs, under our names.
static_assert(sizeof(sbg_celestial) == sizeof(matm_celestial_settings) && offsetof(sbg_celestial, max_speed) == offsetof(matm_celestial_settings, max_speed)
              && offsetof(sbg_celestial, moon_epoch) == offsetof(matm_celestial_settings, moon_epoch_days));
static_assert(sizeof(sbg_sky_key) == sizeof(matm_track_key) && offsetof(sbg_sky_key, ease) == offsetof(matm_track_key, ease));

namespace {

constexpr float NOT = std::numeric_limits<float>::quiet_NaN();

const CloudField& of(const sbg_clouds* c) { return need(c, "clouds").it; }
const Weather& of(const sbg_weather* w) { return need(w, "weather").it; }
Weather& of(sbg_weather* w) { return need(w, "weather").it; }
const WeatherMap& of(const sbg_weather_map* m) { return need(m, "weather map").it; }
const TerrainRelief& of(const sbg_relief* r) { return need(r, "relief").it; }

template <class Act>
int32_t doing(const Act& act) {
    return guard(SBG_ERROR, [&] {
        act();
        return static_cast<int32_t>(SBG_OK);
    });
}

template <class T>
std::span<T> many(T* from, int32_t count) {
    return {from, static_cast<size_t>(std::max(0, count))};
}
std::vector<WeatherZone> zones_of(const sbg_weather_zone* zones, int32_t count) {
    const auto all = many(zones, count);
    for (const WeatherZone& z : all) weather::mode_bias(z.mode);
    return {all.begin(), all.end()};
}
template <class T>
int32_t copied(const std::vector<T>& from, T* out, int32_t cap) {
    std::copy_n(from.begin(), std::min(from.size(), static_cast<size_t>(std::max(0, cap))), out);
    return static_cast<int32_t>(from.size());
}

// The cloud over a place, with the map's weather and the ground that is known there.
Column over(const CloudField& field, const WeatherMap& map, const sbg_relief* relief, double x, double z, double seconds) {
    return flow::column(field, map.at(x, z), relief != nullptr ? relief->it.at(x, z) : Ground{}, x, z, seconds);
}

}  // namespace

// ---- the clock ----------------------------------------------------------------------------------------------------------------------

void sbg_celestial_get(sbg_celestial* out) { std::memcpy(out, &sky::settings(), sizeof *out); }
int32_t sbg_ambient_curve(const sbg_sky_key** out) {
    if (out != nullptr) *out = reinterpret_cast<const sbg_sky_key*>(sky::ambient_curve().keys);
    return sky::ambient_curve().key_count;
}
float sbg_ambient(float elevation) {
    return guard(NOT, [&] { return sky::ambient(elevation); });
}

sbg_clock* sbg_clock_create(int64_t ticks) {
    return guard(nullptr, [&] { return new sbg_clock{WorldClock(ticks)}; });
}
void sbg_clock_destroy(sbg_clock* clock) { delete clock; }
int64_t sbg_clock_ticks(const sbg_clock* clock) { return clock->it.ticks(); }
int32_t sbg_clock_advance(sbg_clock* clock, float seconds) {
    return doing([&] { need(clock, "clock").it.advance(seconds); });
}
int32_t sbg_clock_set(sbg_clock* clock, int64_t ticks) {
    return doing([&] { need(clock, "clock").it.set(ticks); });
}
int32_t sbg_clock_set_time_of_day(sbg_clock* clock, int64_t tick) {
    return doing([&] { need(clock, "clock").it.set_time_of_day(tick); });
}
int32_t sbg_clock_follow(sbg_clock* clock, int64_t server_ticks) {
    return doing([&] { need(clock, "clock").it.follow(server_ticks); });
}
float sbg_clock_speed(const sbg_clock* clock) { return clock->it.speed(); }
int32_t sbg_clock_set_speed(sbg_clock* clock, float speed) {
    return doing([&] { need(clock, "clock").it.set_speed(speed); });
}
int32_t sbg_clock_frozen(const sbg_clock* clock) { return clock->it.frozen() ? 1 : 0; }
int32_t sbg_clock_freeze(sbg_clock* clock, int32_t frozen) {
    return doing([&] { need(clock, "clock").it.freeze(frozen != 0); });
}

int32_t sbg_ticks_valid(int64_t ticks) { return ticks >= 0 && ticks <= SBG_MAX_TICKS ? 1 : 0; }
int32_t sbg_time_speed_valid(float speed) { return speed >= 0 && speed <= SBG_MAX_TIME_SPEED ? 1 : 0; }
int32_t sbg_ticks_day(int64_t ticks) { return ticks % SBG_TICKS_PER_DAY < SBG_DUSK ? 1 : 0; }
int32_t sbg_ticks_text(int64_t ticks, char* out, int32_t cap) {
    return guard(SBG_ERROR, [&] { return give(std::string_view(sky::time_text(ticks)), out, cap); });
}
int64_t sbg_ticks_at(int32_t hour, int32_t minute) { return sky::ticks_at(hour, minute).value_or(SBG_ERROR); }

int32_t sbg_moon_name(float phase, char* out, int32_t cap) { return give(sky::moon_name(phase), out, cap); }
float sbg_night_fog(float sun_y) { return sky::night_fog(sun_y); }

// ---- kinds of cloud, and the field --------------------------------------------------------------------------------------------------

int32_t sbg_cloud_types(const sbg_cloud_type** out) {
    if (out != nullptr) *out = clouds::TYPES.data();
    return SBG_CLOUD_TYPES;
}
int32_t sbg_cloud_slab_bottom(void) { return clouds::slab_bottom(); }
int32_t sbg_cloud_slab_top(void) { return clouds::slab_top(); }

void sbg_cloud_sizes(float out[9]) {
    for (const auto& day : clouds::SIZES) out = std::copy(day.begin(), day.end(), out);
}
void sbg_cloud_life(double seconds, float out[6]) { std::ranges::copy(clouds::life(seconds), out); }
void sbg_wind(float out[2]) { std::ranges::copy(clouds::wind(), out); }
double sbg_cloud_drift_x(double seconds) { return clouds::drift_x(seconds); }
double sbg_cloud_drift_z(double seconds) { return clouds::drift_z(seconds); }
int32_t sbg_cloud_cell_x(double world_x, double seconds) { return java::to_int(std::floor((world_x - clouds::drift_x(seconds)) / SBG_CLOUD_CELL)); }
int32_t sbg_cloud_cell_z(double world_z, double seconds) { return java::to_int(std::floor((world_z - clouds::drift_z(seconds)) / SBG_CLOUD_CELL)); }

const uint8_t* sbg_cloud_cells(void) {
    return guard(nullptr, [] { return clouds::cells().data(); });
}
float sbg_cloud_cell(double cloud_x, double cloud_z) {
    return guard(NOT, [&] { return clouds::cell_at(cloud_x, cloud_z); });
}
float sbg_cloud_rain(float density, float build, float wet) { return clouds::rain(density, build, wet); }

sbg_clouds* sbg_clouds_create(int64_t seed, float inversion) {
    return guard(nullptr, [&] { return new sbg_clouds{CloudField(seed, inversion)}; });
}
void sbg_clouds_destroy(sbg_clouds* clouds) { delete clouds; }
int32_t sbg_clouds_rows(const sbg_clouds* clouds, int32_t x, int32_t z, int32_t width, int32_t height, uint32_t* channels, uint32_t* life) {
    return doing([&] {
        const CloudField& field = of(clouds);
        for (int32_t j = 0; j < height; j++) {
            for (int32_t i = 0; i < width; i++) {
                *channels++ = field.raw(java::add(x, i), java::add(z, j));
                *life++ = field.raw_life(java::add(x, i), java::add(z, j));
            }
        }
    });
}
int32_t sbg_clouds_sample(const sbg_clouds* clouds, double cloud_x, double cloud_z, double seconds, float instability, sbg_cloud_channels* out) {
    return doing([&] { *out = of(clouds).sample(cloud_x, cloud_z, seconds, instability); });
}
int32_t sbg_clouds_in_cell(const sbg_clouds* clouds, int32_t x, int32_t z, double seconds, float instability, sbg_cloud_channels* out) {
    return doing([&] { *out = of(clouds).in_cell(x, z, seconds, instability); });
}
int32_t sbg_cloud_resolve(const sbg_cloud_channels* channels, const sbg_bias* bias, sbg_cloud_column* out) {
    return doing([&] { *out = clouds::resolve(need(channels, "channels"), need(bias, "bias")); });
}
float sbg_cloud_wetness(const sbg_cloud_channels* channels, const sbg_bias* bias) { return clouds::wetness(*channels, *bias); }
float sbg_cloud_mass(const sbg_cloud_channels* channels, const sbg_bias* bias) { return clouds::mass(*channels, *bias); }
float sbg_inversion_deck(const sbg_cloud_channels* channels, const sbg_bias* bias) { return clouds::deck(*channels, *bias); }

// ---- the weather --------------------------------------------------------------------------------------------------------------------

int32_t sbg_weather_mode_parse(const char* name) {
    return guard(SBG_ERROR, [&] { return weather::parse_mode(abi::view(name)).value_or(SBG_NONE); });
}
int32_t sbg_weather_mode_bias(int32_t mode, sbg_bias* out) {
    return doing([&] { *out = weather::mode_bias(mode); });
}
int32_t sbg_zones_text(const sbg_weather_zone* zones, int32_t count, char* out, int32_t cap) {
    return guard(SBG_ERROR, [&] { return give(std::string_view(weather::format(many(zones, count))), out, cap); });
}
int32_t sbg_zones_parse(const char* text, sbg_weather_zone* out, int32_t cap) {
    return guard(SBG_ERROR, [&] { return copied(weather::parse_zones(abi::view(text)), out, cap); });
}
int32_t sbg_clouds_bias(const sbg_clouds* clouds, int32_t mode, const sbg_weather_zone* zones, int32_t count, double x, double z, double seconds,
                        sbg_bias* out) {
    return doing([&] { *out = of(clouds).bias(mode, many(zones, count), x, z, seconds); });
}

sbg_weather* sbg_weather_create(double seconds, int32_t mode, const sbg_weather_zone* zones, int32_t count, double pinned) {
    return guard(nullptr, [&] { return new sbg_weather{{seconds, mode, zones_of(zones, count), pinned}}; });
}
void sbg_weather_destroy(sbg_weather* weather) { delete weather; }
double sbg_weather_seconds(const sbg_weather* weather) { return weather->it.seconds(); }
int32_t sbg_weather_advance(sbg_weather* weather, float seconds) {
    return doing([&] { of(weather).advance(seconds); });
}
int32_t sbg_weather_follow(sbg_weather* weather, double server_seconds) {
    return doing([&] { of(weather).follow(server_seconds); });
}
int32_t sbg_weather_set_seconds(sbg_weather* weather, double seconds) {
    return doing([&] { of(weather).set_seconds(seconds); });
}
int32_t sbg_weather_mode(const sbg_weather* weather) {
    return guard(SBG_ERROR, [&] { return of(weather).mode(); });
}
int32_t sbg_weather_set_mode(sbg_weather* weather, int32_t mode) {
    return doing([&] { of(weather).set_mode(mode); });
}
int32_t sbg_weather_zones(const sbg_weather* weather, sbg_weather_zone* out, int32_t cap) {
    return guard(SBG_ERROR, [&] { return copied(of(weather).now().zones, out, cap); });
}
int32_t sbg_weather_set_zones(sbg_weather* weather, const sbg_weather_zone* zones, int32_t count) {
    return doing([&] { of(weather).set_zones(zones_of(zones, count)); });
}
int32_t sbg_weather_place_zone(sbg_weather* weather, const sbg_weather_zone* zone) {
    return doing([&] { of(weather).place(zones_of(&need(zone, "zone"), 1).front()); });
}
int32_t sbg_weather_lift_zones(sbg_weather* weather, double x, double z) {
    return guard(SBG_ERROR, [&] { return of(weather).lift(x, z); });
}

// ---- the weather around a camera ----------------------------------------------------------------------------------------------------

sbg_weather_map* sbg_weather_map_create(const sbg_clouds* clouds, const sbg_weather* weather) {
    return guard(nullptr, [&] { return new sbg_weather_map{WeatherMap(of(clouds), of(weather))}; });
}
void sbg_weather_map_destroy(sbg_weather_map* map) { delete map; }
int32_t sbg_weather_map_focus(sbg_weather_map* map, const sbg_clouds* clouds, const sbg_weather* weather, double x, double z) {
    return doing([&] { need(map, "weather map").it.focus(of(clouds), of(weather), x, z); });
}
int32_t sbg_weather_map_update(sbg_weather_map* map, const sbg_clouds* clouds, const sbg_weather* weather, float seconds) {
    return doing([&] { need(map, "weather map").it.update(of(clouds), of(weather), seconds); });
}
int32_t sbg_weather_map_at(const sbg_weather_map* map, double x, double z, sbg_bias* out) {
    return doing([&] { *out = of(map).at(x, z); });
}
int32_t sbg_weather_map_texels(const sbg_weather_map* map, sbg_bias* out) {
    return doing([&] { std::ranges::copy(of(map).texels(), out); });
}
int32_t sbg_weather_map_version(const sbg_weather_map* map) { return map->it.version(); }
int32_t sbg_weather_map_has_deck(const sbg_weather_map* map) { return map->it.has_deck() ? 1 : 0; }

// ---- the ground under the clouds ---------------------------------------------------------------------------------------------------

sbg_relief* sbg_relief_create(int32_t radius) {
    return guard(nullptr, [&] { return new sbg_relief{TerrainRelief(radius)}; });
}
void sbg_relief_destroy(sbg_relief* relief) { delete relief; }
int32_t sbg_relief_focus(sbg_relief* relief, const double* places, int32_t count) {
    return doing([&] {
        std::set<TilePos> tiles;
        for (int32_t i = 0; i < count; i++) tiles.insert(TerrainRelief::tile_of(places[2 * i], places[2 * i + 1]));
        need(relief, "relief").it.focus(std::move(tiles));
    });
}
int32_t sbg_relief_next(sbg_relief* relief, int32_t tile[2]) {
    return guard(SBG_ERROR, [&] {
        const auto wanted = need(relief, "relief").it.next();
        if (!wanted) return 0;
        tile[0] = wanted->x;
        tile[1] = wanted->z;
        return 1;
    });
}
int32_t sbg_relief_heights(sbg_relief* relief, const int32_t tile[2], const int32_t* heights) {
    return doing([&] { need(relief, "relief").it.heights({tile[0], tile[1]}, heights); });
}
int32_t sbg_relief_close(sbg_relief* relief) {
    return doing([&] { need(relief, "relief").it.close(); });
}
int32_t sbg_relief_at(const sbg_relief* relief, double x, double z, sbg_relief_sample* out) {
    return doing([&] { *out = of(relief).at(x, z); });
}
int32_t sbg_relief_tile(const sbg_relief* relief, int32_t x, int32_t z, float* height, float* flow) {
    return guard(SBG_ERROR, [&] {
        const auto tile = of(relief).tile({x, z});
        if (tile == nullptr) return 0;
        constexpr size_t PLANE = size_t{SBG_RELIEF_TILE} * SBG_RELIEF_TILE;
        if (height != nullptr) std::copy_n(tile->data() + SBG_RELIEF_HEIGHT * PLANE, PLANE, height);
        for (size_t k = 0; flow != nullptr && k < PLANE; k++) {
            for (const size_t c : {SBG_RELIEF_PILEUP, SBG_RELIEF_SHIFT_X, SBG_RELIEF_SHIFT_Z, SBG_RELIEF_STEER}) *flow++ = (*tile)[c * PLANE + k];
        }
        return 1;
    });
}
int32_t sbg_relief_derive(const float* heights, float* out) {
    return doing([&] {
        constexpr size_t SIDE = SBG_RELIEF_TILE + 2 * SBG_RELIEF_MARGIN;
        std::ranges::copy(TerrainRelief::derive({heights, SIDE * SIDE}), out);
    });
}

int32_t sbg_flow_around(const sbg_relief_sample* ground, float mass, float out[3]) {
    const flow::Steer s = flow::around(*ground, mass).value_or(flow::Steer{0, 0, 0});
    out[0] = s.shift_x;
    out[1] = s.shift_z;
    out[2] = s.coverage;
    return SBG_OK;
}
float sbg_flow_clip(float height, float y) { return weather::smoothstep(height - SBG_FLOW_CLIP_SINK, height, y); }
int32_t sbg_flow_above_ground(const sbg_cloud_column* column, float height, sbg_cloud_column* out) {
    *out = flow::above_ground(*column, height);
    return SBG_OK;
}

// ---- the cloud over a place --------------------------------------------------------------------------------------------------------

int32_t sbg_sky_columns(const sbg_clouds* clouds, const sbg_weather_map* map, const sbg_relief* relief, double seconds, const double* places, int32_t count,
                        sbg_cloud_column* columns, float* rain) {
    return doing([&] {
        for (int32_t i = 0; i < count; i++) {
            const Column c = over(of(clouds), of(map), relief, places[2 * i], places[2 * i + 1], seconds);
            if (columns != nullptr) columns[i] = c;
            if (rain != nullptr) rain[i] = clouds::rain(c);
        }
    });
}
int32_t sbg_sky_grid(const sbg_clouds* clouds, const sbg_weather_map* map, const sbg_relief* relief, double seconds, int32_t x, int32_t z, int32_t step,
                     int32_t size, float* rain, int32_t* base_y) {
    return doing([&] {
        for (int32_t j = 0; j < size; j++) {
            for (int32_t i = 0; i < size; i++) {
                const Column c = over(of(clouds), of(map), relief, java::add(x, i * step), java::add(z, j * step), seconds);
                *rain++ = clouds::rain(c);
                *base_y++ = c.base_y;
            }
        }
    });
}
int32_t sbg_sky_rain(const sbg_clouds* clouds, const sbg_weather* weather, const sbg_relief* relief, const double* places, int32_t count, float* rain,
                     int32_t* top_y) {
    return doing([&] {
        const Weather::Now now = of(weather).now();
        for (int32_t i = 0; i < count; i++) {
            const double x = places[2 * i], z = places[2 * i + 1];
            const Column c = flow::column(of(clouds), of(clouds).bias(now.mode, now.zones, x, z, now.seconds), of(relief).at(x, z), x, z, now.seconds);
            rain[i] = clouds::rain(c);
            top_y[i] = c.top_y;
        }
    });
}
int32_t sbg_sky_strikes(const sbg_clouds* clouds, const sbg_weather_map* map, const sbg_relief* relief, double from, double to, double x, double z,
                        double range, sbg_strike* out, int32_t cap) {
    return guard(SBG_ERROR, [&] {
        const CloudField& field = of(clouds);
        const WeatherMap& local = of(map);
        return copied(lightning::between(field.seed(), from, to, x, z, range,
                                         [&](double sx, double sz, double seconds) { return over(field, local, relief, sx, sz, seconds); }),
                      out, cap);
    });
}

// ---- where rain lands ------------------------------------------------------------------------------------------------------------

int32_t sbg_surface_ground(int64_t top, int32_t known) { return surface::ground(top, known != 0); }
double sbg_surface_cover(int32_t ground, double y) { return surface::cover(ground, y); }
void sbg_surface_around(double x, double z, int64_t out[18]) { std::ranges::copy(surface::around(x, z), out); }
double sbg_surface_cover_around(const int32_t grounds[9], double y) {
    return surface::cover_around(std::span<const int32_t, SBG_SURFACE_AROUND>(grounds, SBG_SURFACE_AROUND), y);
}
int32_t sbg_surface_snows(const sbg_content* content, int32_t block) {
    return guard(SBG_ERROR, [&] {
        const auto& b = need(content, "content").content.blocks;
        return block == b.SNOW || block == b.SNOWY_DIRT || block == b.ICE ? 1 : 0;
    });
}
