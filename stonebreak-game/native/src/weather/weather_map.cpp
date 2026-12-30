#include "weather_map.hpp"

namespace stonebreak::weather {

namespace {
constexpr double REFRESH_SECONDS = 1.0;
/* Time constant of the ease toward a new weather. */
constexpr double TRANSITION_SECONDS = 12.0;

size_t index(int64_t ci, int64_t cj) {
    return static_cast<size_t>(floorMod64(cj, WeatherMap::SIZE) * WeatherMap::SIZE + floorMod64(ci, WeatherMap::SIZE));
}
} // namespace

void WeatherMap::update(const CloudField& field, const State& state, double focusX, double focusZ, float dt, bool snap) {
    cornerX_ = static_cast<int64_t>(std::floor(focusX / TEXEL_BLOCKS)) - SIZE / 2;
    cornerZ_ = static_cast<int64_t>(std::floor(focusZ / TEXEL_BLOCKS)) - SIZE / 2;
    if (snap) {
        for (int r = 0; r < SIZE; r++) refreshRow(field, state, r, 1.0f);
        row_ = 0;
        rowsDue_ = 0;
        version_++;
        return;
    }
    rowsDue_ = std::min(rowsDue_ + SIZE * static_cast<double>(std::max(dt, 0.0f)) / REFRESH_SECONDS, static_cast<double>(SIZE));
    const auto ease = static_cast<float>(1.0 - std::exp(-std::max(REFRESH_SECONDS, static_cast<double>(dt)) / TRANSITION_SECONDS));
    for (; rowsDue_ >= 1.0; rowsDue_ -= 1.0) {
        refreshRow(field, state, row_, ease);
        if (++row_ == SIZE) {
            row_ = 0;
            version_++;
        }
    }
}

void WeatherMap::refreshRow(const CloudField& field, const State& state, int row, float ease) {
    const int64_t cj = cornerZ_ + row;
    for (int i = 0; i < SIZE; i++) {
        const int64_t ci = cornerX_ + i;
        const double x = (static_cast<double>(ci) + 0.5) * TEXEL_BLOCKS, z = (static_cast<double>(cj) + 0.5) * TEXEL_BLOCKS;
        const CloudLocal now = field.local(field.climate(state.mode, state.zones, x, z, state.seconds), x, z, state.seconds);
        const size_t at = index(ci, cj);
        const auto key = static_cast<int64_t>(static_cast<uint64_t>(ci) << 32 ^ (static_cast<uint64_t>(cj) & 0xFFFFFFFFu));
        const float t = cells_[at] == key ? ease : 1.0f;
        cells_[at] = key;
        CloudLocal& w = texels_[at];
        w.lift = mix(w.lift, now.lift, t);
        w.wet = mix(w.wet, now.wet, t);
        w.deck = mix(w.deck, now.deck, t);
        w.instability = mix(w.instability, now.instability, t);
    }
}

CloudLocal WeatherMap::sample(double x, double z) const {
    const double u = x / TEXEL_BLOCKS - 0.5, v = z / TEXEL_BLOCKS - 0.5;
    const double i0 = std::floor(u), j0 = std::floor(v);
    const Spline wu(static_cast<float>(u - i0)), wv(static_cast<float>(v - j0));
    CloudLocal out{};
    for (int b = 0; b < 4; b++) {
        for (int a = 0; a < 4; a++) {
            const CloudLocal& t = texels_[index(static_cast<int64_t>(i0) - 1 + a, static_cast<int64_t>(j0) - 1 + b)];
            const float w = wu.w[a] * wv.w[b];
            out.lift += w * t.lift;
            out.wet += w * t.wet;
            out.deck += w * t.deck;
            out.instability += w * t.instability;
        }
    }
    return out;
}

} // namespace stonebreak::weather
