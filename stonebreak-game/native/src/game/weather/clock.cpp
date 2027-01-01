#include "game/weather/clock.hpp"

#include "game/error.hpp"
#include "game/java.hpp"
#include "game/java_math.hpp"

#include <array>

namespace stonebreak {

namespace {

// Above this a following clock jumps; below it a tenth of what is missing is made up with every word from the server.
constexpr int64_t SNAP_TICKS = 200;
constexpr float CONVERGE = 0.10f;
static_assert(SBG_MAX_TICKS == (int64_t{SBG_MAX_DAY} + 1) * SBG_TICKS_PER_DAY - 1);

void check(int32_t result) {
    if (result != MATM_OK) throw Error(matm_last_error());
}

}  // namespace

WorldClock::WorldClock(int64_t ticks) { check(matm_clock_init(&clock_, &sky::settings(), ticks)); }
int64_t WorldClock::ticks() const { return matm_clock_total(&clock_); }
void WorldClock::advance(float seconds) { check(matm_clock_advance(&clock_, &sky::settings(), seconds)); }
void WorldClock::set(int64_t ticks) { check(matm_clock_set(&clock_, &sky::settings(), ticks)); }
void WorldClock::set_time_of_day(int64_t tick) { check(matm_clock_set_time_of_day(&clock_, &sky::settings(), tick)); }
void WorldClock::follow(int64_t server_ticks) { check(matm_clock_nudge(&clock_, &sky::settings(), server_ticks, SNAP_TICKS, CONVERGE)); }
void WorldClock::set_speed(float speed) { check(matm_clock_set_speed(&clock_, &sky::settings(), speed)); }

namespace sky {

const matm_celestial_settings& settings() {
    static constexpr matm_celestial_settings ALL{
        .max_day = SBG_MAX_DAY,
        .ticks_per_day = SBG_TICKS_PER_DAY,
        .day_length_seconds = SBG_DAY_SECONDS,
        .latitude_deg = SBG_LATITUDE,
        .declination_deg = 0,  // the equinox path, all year
        .twilight_dilation = SBG_TWILIGHT_DILATION,
        .max_speed = SBG_MAX_TIME_SPEED,
        .moon_cycle_days = SBG_MOON_DAYS,
        .moon_epoch_days = static_cast<double>(SBG_MIDNIGHT) / static_cast<double>(SBG_TICKS_PER_DAY),
    };
    return ALL;
}

// With the sun below the horizon it goes by the sun's height (the sine), above it by the angle.
const matm_track& ambient_curve() {
    static constexpr float FULL_DAY = 15;  // degrees
    static constexpr matm_track CURVE{3,
                                      {{SBG_LATITUDE - 90.0f, {SBG_MIDNIGHT_AMBIENT, 0, 0}, MATM_EASE_LINEAR},
                                       {0, {SBG_HORIZON_AMBIENT, 0, 0}, MATM_EASE_LINEAR_SINE},
                                       {FULL_DAY, {1, 0, 0}, MATM_EASE_LINEAR}}};
    return CURVE;
}

float ambient(float elevation) {
    float out[3];
    check(matm_track_eval(&ambient_curve(), elevation, out));
    return out[0];
}

float night_fog(float sun_y) {
    const float t = java::max(0, java::min(1, (SBG_NIGHT_FOG_FORMS - sun_y) / (SBG_NIGHT_FOG_FORMS - SBG_NIGHT_FOG_FULL)));
    return t * t * (3.0f - 2.0f * t);
}

std::string time_text(int64_t ticks) {
    // Whole minutes since midnight; in floats, hours lost one after the wrap.
    const auto minutes = static_cast<int32_t>((ticks % SBG_TICKS_PER_DAY * 60 / SBG_TICKS_PER_HOUR + 6 * 60) % (24 * 60));
    const int32_t hour = minutes / 60, minute = minutes % 60;
    const int32_t shown = hour % 12 == 0 ? 12 : hour % 12;
    return std::to_string(shown) + (minute < 10 ? ":0" : ":") + std::to_string(minute) + (hour >= 12 ? " PM" : " AM");
}

std::optional<int64_t> ticks_at(int32_t hour, int32_t minute) {
    if (hour < 0 || hour > 23 || minute < 0 || minute > 59) return std::nullopt;
    const int64_t since_dawn = java::floor_mod((hour - 6) * 60 + minute, 24 * 60);
    return (since_dawn * SBG_TICKS_PER_HOUR + 59) / 60;
}

std::string_view moon_name(float phase) {
    static constexpr std::array<std::string_view, 8> NAMES = {"New Moon",  "Waxing Crescent", "First Quarter", "Waxing Gibbous",
                                                              "Full Moon", "Waning Gibbous",  "Last Quarter",  "Waning Crescent"};
    constexpr auto COUNT = static_cast<int32_t>(NAMES.size());
    return NAMES[static_cast<size_t>(java::floor_mod(java::round(phase * static_cast<float>(COUNT)), COUNT))];
}

}  // namespace sky

}  // namespace stonebreak
