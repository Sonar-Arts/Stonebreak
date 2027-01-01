#include "game/weather/relief.hpp"

#include "game/java.hpp"
#include "game/java_math.hpp"

#include <algorithm>
#include <cmath>
#include <cstdlib>
#include <limits>

namespace stonebreak {

using weather::smoothstep;

// ---- What ground does to cloud. cloudTerrainFlow, cloudPileup and cloudTerrainClip in cloud_field.glsl ----------------------------------------

namespace flow {

std::optional<Steer> steer(float smooth, float grad_x, float grad_z) {
    // Low in the clouds' slab, where the bases of rain clouds are and ground matters most; ground goes from below cloud to blocking it over the margin.
    constexpr float Y = 168, MARGIN = 16;
    const float block = smoothstep(Y - MARGIN, Y + MARGIN, smooth);
    const auto slope = static_cast<float>(java::hypot(grad_x, grad_z));
    const float uphill = smooth + slope * SBG_FLOW_REACH;  // the height a shift's length from here
    const float much = smoothstep(Y - MARGIN, Y + MARGIN, uphill) * (1.0f - block);
    if (much <= 0 || slope <= 1e-4f) return std::nullopt;
    return Steer{grad_x / slope * SBG_FLOW_REACH * much, grad_z / slope * SBG_FLOW_REACH * much, SBG_FLOW_CONVERGE * much};
}

std::optional<Steer> around(const Ground& ground, float mass) {
    const float hold = 1.0f - smoothstep(SBG_FLOW_PASS_FROM, SBG_FLOW_PASS_TO, mass);
    if (hold <= 0 || ground.steer <= 0) return std::nullopt;
    return Steer{ground.shift_x * hold, ground.shift_z * hold, SBG_FLOW_CONVERGE * ground.steer * hold};
}

Column above_ground(const Column& column, float height) {
    if (clouds::clear(column) || height <= static_cast<float>(column.base_y)) return column;
    const int32_t base = java::to_int(std::ceil(height / SBG_CLOUD_VOXEL)) * SBG_CLOUD_VOXEL;
    if (base >= column.top_y) return clouds::CLEAR;
    Column left = column;
    left.base_y = base;
    return left;
}

Column column(const CloudField& field, const Bias& local, const Ground& ground, double x, double z, double seconds) {
    Bias bias = weather::plus(local, SBG_FLOW_PILEUP * ground.pileup);
    const double cx = x - clouds::drift_x(seconds), cz = z - clouds::drift_z(seconds);
    Channels ch = field.sample(cx, cz, seconds, bias.instability);
    if (const auto moved = around(ground, clouds::mass(ch, bias))) {
        ch = field.sample(cx + moved->shift_x, cz + moved->shift_z, seconds, bias.instability);
        bias = weather::plus(bias, moved->coverage);
    }
    return above_ground(clouds::resolve(ch, bias), ground.height);
}

}  // namespace flow

// ---- A tile from heights --------------------------------------------------------------------------------------------------------------------

namespace {

constexpr int32_t CELLS = TerrainRelief::CELLS, MARGIN = SBG_RELIEF_MARGIN, SIDE = CELLS + 2 * MARGIN;
constexpr int32_t BLUR = 4;             // cells: the scale a mountain blocks air at
constexpr int32_t PILEUP_CELLS = 10;    // pile-up is the rise over so many cells upwind,
constexpr float PILEUP_FULL = 0.35f;    // whole at this slope,
constexpr float PILEUP_LOW = 96, PILEUP_HIGH = 160;  // on ground that reaches up towards the clouds
constexpr int32_t FLOW_BLUR = 6;        // cells: cloud bends over a few hundred blocks, never in a step
// Blocks of shift for each block. Below 1, so that neighbouring air never swaps places: the cloud map is bent, not folded (a fold drew a cloud twice).
constexpr float MAX_SHEAR = 0.5f;
static_assert(MARGIN == BLUR + PILEUP_CELLS + 2 + 2 * FLOW_BLUR + 2 && MARGIN < CELLS);

using Grid = std::vector<float>;  // SIDE x SIDE, [z][x]

constexpr size_t GRID = static_cast<size_t>(SIDE) * SIDE;
constexpr size_t index(int32_t x, int32_t z) { return static_cast<size_t>(z) * SIDE + static_cast<size_t>(x); }

// Runs over the rows and then over the columns; outside the edges it is the edge.
template <class Line>
Grid separable(const Grid& from, int32_t radius, const Line& line) {
    Grid rows(GRID), out(GRID);
    const auto inside = [](int32_t i) { return std::clamp(i, 0, SIDE - 1); };
    for (int32_t z = 0; z < SIDE; z++) {
        for (int32_t x = 0; x < SIDE; x++) rows[index(x, z)] = line(radius, [&](int32_t k) { return from[index(inside(x + k), z)]; });
    }
    for (int32_t z = 0; z < SIDE; z++) {
        for (int32_t x = 0; x < SIDE; x++) out[index(x, z)] = line(radius, [&](int32_t k) { return rows[index(x, inside(z + k))]; });
    }
    return out;
}

Grid blurred(const Grid& from, int32_t radius) {  // by a triangle
    return separable(from, radius, [](int32_t r, const auto& at) {
        const float norm = (static_cast<float>(r) + 1.0f) * (static_cast<float>(r) + 1.0f);
        float sum = 0;
        for (int32_t k = -r; k <= r; k++) sum += static_cast<float>(r + 1 - std::abs(k)) * at(k);
        return sum / norm;
    });
}

Grid least(const Grid& from, int32_t radius) {
    return separable(from, radius, [](int32_t r, const auto& at) {
        float m = std::numeric_limits<float>::max();
        for (int32_t k = -r; k <= r; k++) m = java::min(m, at(k));
        return m;
    });
}

// The slope between the neighbours of k.
constexpr float STEP = 2.0f * SBG_CLOUD_CELL;
float across_x(const Grid& g, size_t k) { return (g[k + 1] - g[k - 1]) / STEP; }
float across_z(const Grid& g, size_t k) { return (g[k + SIDE] - g[k - SIDE]) / STEP; }

struct Steering {
    Grid x, z, much;
};

// flow::steer of every cell, blurred, and eased off where it would change faster than MAX_SHEAR.
Steering steering(const Grid& smooth) {
    Steering s{Grid(GRID), Grid(GRID), Grid(GRID)};
    for (int32_t z = 1; z < SIDE - 1; z++) {
        for (int32_t x = 1; x < SIDE - 1; x++) {
            const size_t k = index(x, z);
            if (const auto f = flow::steer(smooth[k], across_x(smooth, k), across_z(smooth, k))) {
                s.x[k] = f->shift_x;
                s.z[k] = f->shift_z;
                s.much[k] = f->coverage / SBG_FLOW_CONVERGE;
            }
        }
    }
    s = {blurred(s.x, FLOW_BLUR), blurred(s.z, FLOW_BLUR), blurred(s.much, FLOW_BLUR)};
    Grid ease(GRID, 1.0f);
    for (int32_t z = 1; z < SIDE - 1; z++) {
        for (int32_t x = 1; x < SIDE - 1; x++) {
            const size_t k = index(x, z);
            const float xx = across_x(s.x, k), xz = across_z(s.x, k), zx = across_x(s.z, k), zz = across_z(s.z, k);
            const float shear = std::sqrt(xx * xx + xz * xz + zx * zx + zz * zz);
            if (shear > MAX_SHEAR) ease[k] = MAX_SHEAR / shear;
        }
    }
    ease = blurred(least(ease, FLOW_BLUR), FLOW_BLUR);  // so that the easing is gentle too
    for (size_t k = 0; k < GRID; k++) {
        s.x[k] *= ease[k];
        s.z[k] *= ease[k];
        s.much[k] *= ease[k];
    }
    return s;
}

float between(const Grid& g, float x, float z) {
    const int32_t x0 = std::clamp(java::to_int(std::floor(x)), 0, SIDE - 2), z0 = std::clamp(java::to_int(std::floor(z)), 0, SIDE - 2);
    const float fx = java::clamp(x - static_cast<float>(x0), 0, 1), fz = java::clamp(z - static_cast<float>(z0), 0, 1);
    const size_t k = index(x0, z0);
    const float a = g[k] + (g[k + 1] - g[k]) * fx;
    const float b = g[k + SIDE] + (g[k + SIDE + 1] - g[k + SIDE]) * fx;
    return a + (b - a) * fz;
}

constexpr size_t PLANE = static_cast<size_t>(CELLS) * CELLS;

}  // namespace

TerrainRelief::Tile TerrainRelief::derive(std::span<const float> heights) {
    const Grid h(heights.begin(), heights.end());
    const Grid smooth = blurred(h, BLUR);
    const Steering steered = steering(smooth);
    const auto [wind_x, wind_z] = clouds::wind();

    Tile out(SBG_RELIEF_CHANNELS * PLANE);
    for (int32_t z = 0; z < CELLS; z++) {
        for (int32_t x = 0; x < CELLS; x++) {
            const int32_t gx = x + MARGIN, gz = z + MARGIN;
            const size_t k = index(gx, gz);
            const float s = smooth[k];
            const float upwind = between(smooth, static_cast<float>(gx) - wind_x * PILEUP_CELLS, static_cast<float>(gz) - wind_z * PILEUP_CELLS);
            const float slope = java::max(0, s - upwind) / (PILEUP_CELLS * SBG_CLOUD_CELL);
            const std::array<float, SBG_RELIEF_CHANNELS> cell = {h[k],
                                                                 s,
                                                                 across_x(smooth, k),
                                                                 across_z(smooth, k),
                                                                 java::min(1, slope / PILEUP_FULL) * smoothstep(PILEUP_LOW, PILEUP_HIGH, s),
                                                                 steered.x[k],
                                                                 steered.z[k],
                                                                 steered.much[k]};
            const size_t at = static_cast<size_t>(z) * CELLS + static_cast<size_t>(x);
            for (size_t c = 0; c < cell.size(); c++) out[c * PLANE + at] = cell[c];
        }
    }
    return out;
}

// ---- The tiles there are --------------------------------------------------------------------------------------------------------------------

namespace {

// Tile numbers are an int's, and at the end of the world they wrap.
int32_t moved(int32_t a, int32_t by) { return java::add(a, by); }

int64_t ring(TilePos a, TilePos b) {
    const auto away = [](int32_t p, int32_t q) { return std::abs(static_cast<int64_t>(static_cast<int32_t>(static_cast<uint32_t>(p) - static_cast<uint32_t>(q)))); };
    return std::max(away(a.x, b.x), away(a.z, b.z));
}

bool near(const std::set<TilePos>& places, TilePos tile, int32_t distance) {
    return std::any_of(places.begin(), places.end(), [&](TilePos p) { return ring(tile, p) <= distance; });
}

TilePos tile_of_cell(int64_t x, int64_t z) {
    return {static_cast<int32_t>(java::long_div(x, CELLS)), static_cast<int32_t>(java::long_div(z, CELLS))};
}

}  // namespace

TilePos TerrainRelief::tile_of(double x, double z) {
    constexpr int64_t BLOCKS = CELLS * SBG_CLOUD_CELL;
    return {static_cast<int32_t>(java::long_div(java::floor_long(x), BLOCKS)), static_cast<int32_t>(java::long_div(java::floor_long(z), BLOCKS))};
}

void TerrainRelief::focus(std::set<TilePos> places) {
    {
        const std::lock_guard lock(mutex_);
        if (places == places_) return;
        places_ = std::move(places);
    }
    changed_.notify_all();
}

void TerrainRelief::close() {
    {
        const std::lock_guard lock(mutex_);
        closed_ = true;
    }
    changed_.notify_all();
}

std::optional<TilePos> TerrainRelief::next() {
    while (true) {
        std::set<TilePos> places;
        {
            const std::lock_guard lock(mutex_);
            if (closed_) return std::nullopt;
            places = places_;
        }
        bool done = false;
        if (const auto wanted = work(places, done)) return wanted;
        if (!done) continue;
        std::unique_lock lock(mutex_);
        changed_.wait(lock, [&] { return closed_ || places_ != places; });
    }
}

// One step for these places: nearest first, so that the mountains in view are ready before the far ones. Returns a tile whose heights it needs.
std::optional<TilePos> TerrainRelief::work(const std::set<TilePos>& places, bool& done) {
    std::erase_if(raw_, [&](const auto& t) { return !near(places, t.first, radius_ + 1); });
    {
        const std::lock_guard lock(tiles_mutex_);
        std::erase_if(tiles_, [&](const auto& t) { return !near(places, t.first, radius_); });
    }
    for (int32_t d = 0; d <= radius_; d++) {
        for (const TilePos place : places) {
            for (int32_t dx = -d; dx <= d; dx++) {
                for (int32_t dz = -d; dz <= d; dz++) {
                    if (std::max(std::abs(dx), std::abs(dz)) != d) continue;
                    const TilePos at{moved(place.x, dx), moved(place.z, dz)};
                    if (tile(at) != nullptr) continue;
                    for (int32_t nx = -1; nx <= 1; nx++) {
                        for (int32_t nz = -1; nz <= 1; nz++) {
                            const TilePos beside{moved(at.x, nx), moved(at.z, nz)};
                            if (!raw_.contains(beside)) return beside;
                        }
                    }
                    auto made = std::make_shared<const Tile>(derive(around(at)));
                    const std::lock_guard lock(tiles_mutex_);
                    tiles_[at] = std::move(made);
                    return std::nullopt;
                }
            }
        }
    }
    done = true;
    return std::nullopt;
}

void TerrainRelief::heights(TilePos tile, const int32_t* of) {
    std::vector<float> here(PLANE);
    for (size_t x = 0; of != nullptr && x < CELLS; x++) {
        for (size_t z = 0; z < CELLS; z++) here[z * CELLS + x] = static_cast<float>(of[x * CELLS + z]);
    }
    raw_[tile] = std::move(here);
}

// The heights derive() needs, out of the tile and the eight around it.
std::vector<float> TerrainRelief::around(TilePos tile) const {
    std::vector<float> out(GRID);
    const int64_t x0 = int64_t{tile.x} * CELLS - MARGIN, z0 = int64_t{tile.z} * CELLS - MARGIN;
    for (int32_t z = 0; z < SIDE; z++) {
        for (int32_t x = 0; x < SIDE; x++) {
            const int64_t cx = x0 + x, cz = z0 + z;
            const auto it = raw_.find(tile_of_cell(cx, cz));
            if (it != raw_.end()) out[index(x, z)] = it->second[static_cast<size_t>(java::long_mod(cz, CELLS) * CELLS + java::long_mod(cx, CELLS))];
        }
    }
    return out;
}

std::shared_ptr<const TerrainRelief::Tile> TerrainRelief::tile(TilePos at) const {
    const std::shared_lock lock(tiles_mutex_);
    const auto it = tiles_.find(at);
    return it == tiles_.end() ? nullptr : it->second;
}

Ground TerrainRelief::at(double x, double z) const {
    const double u = x / SBG_CLOUD_CELL - 0.5, v = z / SBG_CLOUD_CELL - 0.5;
    const int64_t i0 = java::floor_long(u), j0 = java::floor_long(v);
    const auto fu = static_cast<float>(u - static_cast<double>(i0)), fv = static_cast<float>(v - static_cast<double>(j0));
    std::array<float, SBG_RELIEF_CHANNELS> out{};
    const std::shared_lock lock(tiles_mutex_);
    const auto take = [&](int64_t i, int64_t j, float w) {
        const auto it = w > 0 ? tiles_.find(tile_of_cell(i, j)) : tiles_.end();
        if (it == tiles_.end()) return;
        const auto at = static_cast<size_t>(java::long_mod(j, CELLS) * CELLS + java::long_mod(i, CELLS));
        for (size_t c = 0; c < out.size(); c++) out[c] += w * (*it->second)[c * PLANE + at];
    };
    take(i0, j0, (1 - fu) * (1 - fv));
    take(i0 + 1, j0, fu * (1 - fv));
    take(i0, j0 + 1, (1 - fu) * fv);
    take(i0 + 1, j0 + 1, fu * fv);
    return {out[0], out[1], out[2], out[3], out[4], out[5], out[6], out[7]};
}

}  // namespace stonebreak
