#include "game/weather/weather.hpp"

#include "game/error.hpp"
#include "game/java.hpp"
#include "game/java_math.hpp"

#include <array>
#include <cmath>
#include <utility>

namespace stonebreak {

namespace weather {

namespace {

struct Mode {
    std::string_view name;
    Bias bias;
};
// Fair cloudy weather has a lid, but a weaker one than a deck needs; rain and storms break theirs.
constexpr std::array<Mode, SBG_WEATHER_MODES> MODES = {{
    //         coverage  wetness  inversion  instability
    {"CLEAR", {-1.00f, -0.40f, 0.00f, 0.40f}},
    {"CLOUDY", {0.25f, -0.20f, 0.40f, 0.50f}},
    {"RAIN", {0.55f, 0.05f, 0.10f, 0.40f}},
    {"STORM", {0.75f, 0.30f, 0.05f, 0.80f}},
    {"AUTO", {0.00f, 0.00f, 0.00f, 0.50f}},
}};

const Mode& at(int32_t mode) {
    if (mode < 0 || mode >= SBG_WEATHER_MODES) throw Error("no weather mode " + std::to_string(mode));
    return MODES[static_cast<size_t>(mode)];
}

}  // namespace

float smoothstep(float from, float to, float x) {
    const float t = java::clamp((x - from) / (to - from), 0, 1);
    return t * t * (3.0f - 2.0f * t);
}

Bias mixed(const Bias& from, const Bias& to, float t) {
    return {from.coverage + (to.coverage - from.coverage) * t, from.wetness + (to.wetness - from.wetness) * t,
            from.inversion + (to.inversion - from.inversion) * t, from.instability + (to.instability - from.instability) * t};
}

std::optional<int32_t> parse_mode(std::string_view name) {
    name = java::trim(name);
    for (int32_t i = 0; i < SBG_WEATHER_MODES; i++) {
        if (java::equals_ignore_case(MODES[static_cast<size_t>(i)].name, name)) return i;
    }
    return std::nullopt;
}

std::string_view mode_name(int32_t mode) { return at(mode).name; }
const Bias& mode_bias(int32_t mode) { return at(mode).bias; }

float weight(const WeatherZone& zone, double x, double z) {
    constexpr float EDGE = 1.0f / 3.0f;  // of the radius
    const double dx = x - zone.x, dz = z - zone.z;
    return 1.0f - smoothstep(zone.radius * (1.0f - EDGE), zone.radius, static_cast<float>(std::sqrt(dx * dx + dz * dz)));
}

std::string format(std::span<const WeatherZone> zones) {
    std::string out;
    for (const WeatherZone& z : zones) {
        if (!out.empty()) out += ';';
        out += java::to_string(z.x) + ',' + java::to_string(z.z) + ',' + java::to_string(z.radius) + ',';
        out += at(z.mode).name;
    }
    return out;
}

std::vector<WeatherZone> parse_zones(std::string_view text) {
    std::vector<WeatherZone> out;
    if (java::blank(text)) return out;
    for (const std::string_view entry : java::split(text, ';')) {
        const auto parts = java::split(entry, ',');
        if (parts.size() != 4) continue;
        const auto mode = parse_mode(parts[3]);
        if (!mode || *mode == SBG_WEATHER_AUTO) continue;
        const auto x = java::parse_double(parts[0]), z = java::parse_double(parts[1]);
        const auto radius = java::parse_float(parts[2]);
        if (x && z && radius) out.push_back({*x, *z, *radius, *mode});
    }
    return out;
}

}  // namespace weather

Weather::Weather(double seconds, int32_t mode, std::vector<WeatherZone> zones, double pinned)
    : pinned_(pinned), seconds_(std::isnan(pinned) ? seconds : pinned), mode_(mode), zones_(std::move(zones)) {
    weather::mode_bias(mode);
}

void Weather::advance(float seconds) {
    if (std::isnan(pinned_) && seconds > 0) seconds_ = seconds_ + seconds;
}

void Weather::follow(double server_seconds) {
    constexpr double SNAP = 10, CONVERGE = 0.25;
    if (!std::isnan(pinned_)) return;
    const double now = seconds_, missing = server_seconds - now;
    seconds_ = now + (std::abs(missing) > SNAP ? missing : missing * CONVERGE);
}

void Weather::set_seconds(double seconds) {
    if (std::isfinite(seconds) && std::isnan(pinned_)) seconds_ = seconds;
}

Weather::Now Weather::now() const {
    const std::lock_guard lock(mutex_);
    return {seconds_, mode_, zones_};
}

int32_t Weather::mode() const {
    const std::lock_guard lock(mutex_);
    return mode_;
}

void Weather::set_mode(int32_t mode) {
    weather::mode_bias(mode);
    const std::lock_guard lock(mutex_);
    mode_ = mode;
    zones_.clear();
}

void Weather::set_zones(std::vector<WeatherZone> zones) {
    const std::lock_guard lock(mutex_);
    zones_ = std::move(zones);
}

void Weather::place(const WeatherZone& zone) {
    const std::lock_guard lock(mutex_);
    std::erase_if(zones_, [&](const WeatherZone& z) { return weather::covers(zone, z.x, z.z); });
    zones_.push_back(zone);
    if (zones_.size() > SBG_ZONES_MOST) zones_.erase(zones_.begin(), zones_.end() - SBG_ZONES_MOST);
}

int32_t Weather::lift(double x, double z) {
    const std::lock_guard lock(mutex_);
    return static_cast<int32_t>(std::erase_if(zones_, [&](const WeatherZone& zone) { return weather::covers(zone, x, z); }));
}

}  // namespace stonebreak
