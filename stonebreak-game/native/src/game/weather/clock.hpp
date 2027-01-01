// The clock of a world's sky, and what gameplay asks of the sky. The sun, the moon and the arithmetic of the clock are the engine's; the values are ours.
#pragma once

#include "stonebreak/weather.h"

#include "mason/atmosphere.h"

#include <optional>
#include <string>
#include <string_view>

namespace stonebreak {

// One thread writes it; ticks() is for all: day and tick are one number, so they are always of the same moment.
class WorldClock {
public:
    explicit WorldClock(int64_t ticks);  // throws Error, like all that take a value no clock has

    int64_t ticks() const;
    void advance(float seconds);
    void set(int64_t ticks);
    void set_time_of_day(int64_t tick);
    void follow(int64_t server_ticks);

    float speed() const { return clock_.speed; }
    void set_speed(float speed);
    bool frozen() const { return clock_.frozen != 0; }
    void freeze(bool frozen) { clock_.frozen = frozen ? 1 : 0; }

private:
    matm_clock clock_{};
};

namespace sky {

const matm_celestial_settings& settings();
const matm_track& ambient_curve();
float ambient(float elevation);
float night_fog(float sun_y);

std::string time_text(int64_t ticks);
std::optional<int64_t> ticks_at(int32_t hour, int32_t minute);
std::string_view moon_name(float phase);

}  // namespace sky

}  // namespace stonebreak
