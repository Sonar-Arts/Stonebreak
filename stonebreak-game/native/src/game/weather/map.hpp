// The weather around a camera: a grid of places of the world, each texel a place modulo its size, which the GPU gets as it is. Made anew twice a
// second, and every place eases into its new weather, so /weather rolls clouds in instead of switching them.
#pragma once

#include "game/weather/clouds.hpp"

#include <cstdint>
#include <limits>
#include <span>
#include <vector>

namespace stonebreak {

class WeatherMap {
public:
    WeatherMap(const CloudField& field, const Weather& weather);

    void focus(const CloudField& field, const Weather& weather, double x, double z);
    void update(const CloudField& field, const Weather& weather, float seconds);

    Bias at(double x, double z) const;
    std::span<const Bias> texels() const { return texels_; }
    int32_t version() const { return version_; }
    bool has_deck() const { return strongest_inversion_ > SBG_INVERSION_ONSET; }

private:
    static constexpr int32_t SIZE = SBG_WEATHER_MAP, TEXEL = SBG_WEATHER_MAP_TEXEL;

    void snap(const CloudField& field, const Weather& weather);
    void refresh(const CloudField& field, const Weather& weather, float ease);

    struct Place {
        int64_t x = std::numeric_limits<int64_t>::min(), z = 0;  // none
        bool operator==(const Place&) const = default;
    };
    std::vector<Bias> texels_;
    std::vector<Place> places_;
    double x_ = 0, z_ = 0;
    bool focused_ = false;
    float strongest_inversion_ = 0;
    float since_ = 0;
    int32_t version_ = 0;
};

}  // namespace stonebreak
