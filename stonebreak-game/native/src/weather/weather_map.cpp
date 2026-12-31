#include "weather_map.hpp"

namespace stonebreak::weather {

namespace {
constexpr float CloudLocal::* PARTS[] = {&CloudLocal::lift, &CloudLocal::wet, &CloudLocal::deck, &CloudLocal::instability,
                                         &CloudLocal::base, &CloudLocal::grow, &CloudLocal::mid, &CloudLocal::high};
static_assert(sizeof(CloudLocal) == std::size(PARTS) * sizeof(float));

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
    constexpr double HALF = 0.5 * SIZE * TEXEL_BLOCKS;
    const std::vector<Storm> storms = field.storms(state, focusX, focusZ, 1.42 * HALF + Storms::REACH);
    if (snap) {
        for (int r = 0; r < SIZE; r++) refreshRow(field, state, storms, r, 1.0f);
        row_ = 0;
        rowsDue_ = 0;
        version_++;
        return;
    }
    rowsDue_ = std::min(rowsDue_ + SIZE * static_cast<double>(std::max(dt, 0.0f)) / REFRESH_SECONDS, static_cast<double>(SIZE));
    const auto ease = static_cast<float>(1.0 - std::exp(-std::max(REFRESH_SECONDS, static_cast<double>(dt)) / TRANSITION_SECONDS));
    for (; rowsDue_ >= 1.0; rowsDue_ -= 1.0) {
        refreshRow(field, state, storms, row_, ease);
        if (++row_ == SIZE) {
            row_ = 0;
            version_++;
        }
    }
}

void WeatherMap::refreshRow(const CloudField& field, const State& state, std::span<const Storm> storms, int row, float ease) {
    const int64_t cj = cornerZ_ + row;
    for (int i = 0; i < SIZE; i++) {
        const int64_t ci = cornerX_ + i;
        const double x = (static_cast<double>(ci) + 0.5) * TEXEL_BLOCKS, z = (static_cast<double>(cj) + 0.5) * TEXEL_BLOCKS;
        const CloudLocal now = field.local(state, x, z, storms);
        const size_t at = index(ci, cj);
        const auto key = static_cast<int64_t>(static_cast<uint64_t>(ci) << 32 ^ (static_cast<uint64_t>(cj) & 0xFFFFFFFFu));
        const float t = cells_[at] == key ? ease : 1.0f;
        cells_[at] = key;
        CloudLocal& w = texels_[at];
        for (const auto part : PARTS) w.*part = mix(w.*part, now.*part, t);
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
            for (const auto part : PARTS) out.*part += w * t.*part;
        }
    }
    return out;
}

void WeatherMap::copy(float* first, float* second) const {
    for (const CloudLocal& w : texels_) {
        for (size_t i = 0; i < 4; i++) *first++ = w.*PARTS[i];
        for (size_t i = 4; i < 8; i++) *second++ = w.*PARTS[i];
    }
}

std::pair<float, float> WeatherMap::span() const {
    float low = shared::CLOUD_LOW_TOP, high = shared::CLOUD_SLAB_BOTTOM;
    for (const CloudLocal& w : texels_) {
        /* Rain cloud hangs lower than the air alone says. */
        low = std::min(low, w.wet + 0.8f * shared::CLOUD_WET_CELLS > shared::CLOUD_WET_RAIN ? shared::CLOUD_SLAB_BOTTOM : w.base - shared::CLOUD_BASE_SPREAD);
        high = std::max(high, shared::cloudCeiling(w));
    }
    return {low, high};
}

} // namespace stonebreak::weather
