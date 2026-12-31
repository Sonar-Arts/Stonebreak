/* The weather over the land around the camera: CloudField::local on a coarse world-space grid, addressed toroidally.
 * Every texel is brought up to date once a REFRESH_SECONDS, a few rows a frame, and eased toward its new weather, so a
 * /weather change rolls in. The client's one source of local weather: the shaders filter the same texels (cubic, as
 * `sample`), so what rains is what is drawn. One thread. */
#pragma once

#include "cloud_field.hpp"

#include <utility>
#include <vector>

namespace stonebreak::weather {

class WeatherMap {
public:
    static constexpr int SIZE = 128;
    /* A wrap of the map spans the pattern map's 12288 blocks. */
    static constexpr int TEXEL_BLOCKS = 96;
    static_assert(SIZE * TEXEL_BLOCKS == static_cast<int>(shared::CLOUD_CELL * shared::CLOUD_MAP_CELLS));

    /* Advances by `dt` seconds around a world column. `snap` fills it at once, with no easing (a new world, a jump). */
    void update(const CloudField& field, const State& state, double focusX, double focusZ, float dt, bool snap);

    [[nodiscard]] CloudLocal sample(double x, double z) const;

    /* The texels as two pictures of SIZE^2 x 4 floats, z-major: the first four of CloudLocal, and the rest. */
    void copy(float* first, float* second) const;
    /* No low cloud on the map has its base under the first or its top over the second, blocks. */
    [[nodiscard]] std::pair<float, float> span() const;
    /* Goes up when all of it has been brought up to date: time to upload it. */
    [[nodiscard]] int32_t version() const { return version_; }

private:
    void refreshRow(const CloudField& field, const State& state, std::span<const Storm> storms, int row, float ease);

    std::vector<CloudLocal> texels_ = std::vector<CloudLocal>(static_cast<size_t>(SIZE) * SIZE);
    /* The cell each texel holds. */
    std::vector<int64_t> cells_ = std::vector<int64_t>(static_cast<size_t>(SIZE) * SIZE, INT64_MIN);
    int64_t cornerX_ = 0, cornerZ_ = 0;
    double rowsDue_ = 0;
    int row_ = 0;
    int32_t version_ = 0;
};

} // namespace stonebreak::weather
