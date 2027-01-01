#include "game/weather/map.hpp"

#include "game/java.hpp"
#include "game/java_math.hpp"

#include <algorithm>
#include <cmath>

namespace stonebreak {

namespace {

constexpr float REFRESH_SECONDS = 0.5f, TRANSITION_SECONDS = 12;

}  // namespace

WeatherMap::WeatherMap(const CloudField& field, const Weather& weather)
    : texels_(static_cast<size_t>(SIZE) * SIZE), places_(texels_.size()) {
    snap(field, weather);
}

void WeatherMap::focus(const CloudField& field, const Weather& weather, double x, double z) {
    const bool jumped = !focused_ || std::abs(x - x_) + std::abs(z - z_) > SIZE * TEXEL / 4.0;
    x_ = x;
    z_ = z;
    focused_ = true;
    if (jumped) snap(field, weather);
}

void WeatherMap::update(const CloudField& field, const Weather& weather, float seconds) {
    since_ += java::max(0, seconds);
    if (since_ < REFRESH_SECONDS) return;
    const float elapsed = java::min(since_, 60);
    since_ = 0;
    refresh(field, weather, 1.0f - static_cast<float>(java::exp(-elapsed / TRANSITION_SECONDS)));
}

void WeatherMap::snap(const CloudField& field, const Weather& weather) {
    std::fill(places_.begin(), places_.end(), Place{});
    refresh(field, weather, 1);
    since_ = 0;
}

void WeatherMap::refresh(const CloudField& field, const Weather& weather, float ease) {
    const int64_t x0 = java::floor_long(x_ / TEXEL) - SIZE / 2, z0 = java::floor_long(z_ / TEXEL) - SIZE / 2;
    const Weather::Now now = weather.now();
    float strongest = 0;
    for (int64_t z = z0; z < z0 + SIZE; z++) {
        for (int64_t x = x0; x < x0 + SIZE; x++) {
            const auto k = static_cast<size_t>(java::long_mod(z, SIZE) * SIZE + java::long_mod(x, SIZE));
            const Bias b = field.bias(now.mode, now.zones, (static_cast<double>(x) + 0.5) * TEXEL, (static_cast<double>(z) + 0.5) * TEXEL, now.seconds);
            const Place here{x, z};
            const float t = places_[k] == here ? ease : 1;  // what is new to the map has its weather at once
            places_[k] = here;
            texels_[k] = weather::mixed(texels_[k], b, t);
            strongest = java::max(strongest, texels_[k].inversion);
        }
    }
    strongest_inversion_ = strongest;
    version_ = java::add(version_, 1);
}

Bias WeatherMap::at(double x, double z) const {
    const double u = x / TEXEL - 0.5, v = z / TEXEL - 0.5;
    const int64_t i0 = java::floor_long(u), j0 = java::floor_long(v);
    const auto fu = static_cast<float>(u - static_cast<double>(i0)), fv = static_cast<float>(v - static_cast<double>(j0));
    const auto texel = [&](int64_t i, int64_t j) -> const Bias& {
        return texels_[static_cast<size_t>(java::long_mod(j, SIZE) * SIZE + java::long_mod(i, SIZE))];
    };
    const Bias &a = texel(i0, j0), &b = texel(i0 + 1, j0), &c = texel(i0, j0 + 1), &d = texel(i0 + 1, j0 + 1);
    const float w00 = (1 - fu) * (1 - fv), w10 = fu * (1 - fv), w01 = (1 - fu) * fv, w11 = fu * fv;
    const auto blend = [&](float Bias::* of) { return w00 * a.*of + w10 * b.*of + w01 * c.*of + w11 * d.*of; };
    return {blend(&Bias::coverage), blend(&Bias::wetness), blend(&Bias::inversion), blend(&Bias::instability)};
}

}  // namespace stonebreak
