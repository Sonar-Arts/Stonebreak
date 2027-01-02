// The weather of a world: its modes, the regions held at one, and the clock that the clouds drift by.
#pragma once

#include "stonebreak/weather.h"

#include <atomic>
#include <mutex>
#include <optional>
#include <span>
#include <string>
#include <string_view>
#include <vector>

namespace stonebreak {

using Bias = sbg_bias;
using WeatherZone = sbg_weather_zone;

namespace weather {

float smoothstep(float from, float to, float x);

// Terrain piles cloud up and steers it, but does not move the lid or change the air.
inline Bias plus(const Bias& b, float coverage) { return {b.coverage + coverage, b.wetness + 0.0f, b.inversion, b.instability}; }
Bias mixed(const Bias& from, const Bias& to, float t);

std::optional<int32_t> parse_mode(std::string_view name);
std::string_view mode_name(int32_t mode);  // these two throw Error for no mode
const Bias& mode_bias(int32_t mode);

float weight(const WeatherZone& zone, double x, double z);  // 1 inside, 0 outside
inline bool covers(const WeatherZone& zone, double x, double z) { return weight(zone, x, z) > 0; }
std::string format(std::span<const WeatherZone> zones);
std::vector<WeatherZone> parse_zones(std::string_view text);

}  // namespace weather

// Any thread: the server ticks it while its save thread writes it down.
class Weather {
public:
    Weather(double seconds, int32_t mode, std::vector<WeatherZone> zones, double pinned);

    double seconds() const { return seconds_; }
    void advance(float seconds);
    void follow(double server_seconds);
    void set_seconds(double seconds);

    struct Now {
        double seconds;
        int32_t mode;
        std::vector<WeatherZone> zones;
    };
    Now now() const;
    int32_t mode() const;
    void set_mode(int32_t mode);
    void set_zones(std::vector<WeatherZone> zones);
    void place(const WeatherZone& zone);
    int32_t lift(double x, double z);

private:
    const double pinned_;
    std::atomic<double> seconds_;
    mutable std::mutex mutex_;  // of what is below
    int32_t mode_;
    std::vector<WeatherZone> zones_;
};

}  // namespace stonebreak
