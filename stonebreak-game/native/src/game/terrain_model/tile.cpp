#include "game/terrain_model/tile.hpp"

#include "game/java.hpp"
#include "stonebreak/worldgen.h"

#include <algorithm>
#include <array>

namespace stonebreak::terrain {

static_assert(SBG_SURFACE_SLOTS == SBW_SURFACE_SLOTS && SBG_NO_DATA == SBW_SURF_NO_DATA);

std::optional<int32_t> surface_slot(std::string_view name) {
    static constexpr std::pair<std::string_view, int32_t> all[] = {
        {"canopy_cover", SBW_SURF_CANOPY_COVER},   {"canopy_height", SBW_SURF_CANOPY_HEIGHT},
        {"clearing", SBW_SURF_CLEARING},           {"ground_grass", SBW_SURF_GROUND_GRASS},
        {"ground_shrub", SBW_SURF_GROUND_SHRUB},   {"ground_moss", SBW_SURF_GROUND_MOSS},
        {"ground_bare", SBW_SURF_GROUND_BARE},     {"ground_wetland", SBW_SURF_GROUND_WETLAND},
        {"rock_exposure", SBW_SURF_ROCK_EXPOSURE}, {"scree", SBW_SURF_SCREE},
        {"boulder_density", SBW_SURF_BOULDER_DENSITY}, {"boulder_size", SBW_SURF_BOULDER_SIZE},
        {"surface_roughness", SBW_SURF_ROUGHNESS},
    };
    for (const auto& [n, slot] : all) {
        if (n == name) return slot;
    }
    return std::nullopt;
}

// ---- Tile ----------------------------------------------------------------------------------------------------------------------------------------

namespace {

int32_t times(int32_t a, int32_t b) { return static_cast<int32_t>(static_cast<uint32_t>(a) * static_cast<uint32_t>(b)); }

}  // namespace

const Tile* Tile::of(std::shared_ptr<const TileData> data, int32_t tile_x, int32_t tile_z, int32_t size) {
    if (data->planes < PLANES) throw Error("a tile with " + std::to_string(data->planes) + " planes");
    const auto only = [&](int32_t p, int16_t v) {
        const int16_t* from = data->plane(p);
        return std::all_of(from, from + data->cells(), [v](int16_t x) { return x == v; });
    };
    auto* t = new Tile();
    t->tile_x = tile_x;
    t->tile_z = tile_z;
    t->x0 = times(tile_x, size);
    t->z0 = times(tile_z, size);
    t->rows = data->rows;
    t->cols = data->cols;
    t->height = data->plane(0);
    t->biome = data->plane(1);
    t->water = data->plane(2);
    if (!only(3, NO_TUNNEL)) {
        t->river_floor = data->plane(3);
        t->river_roof = data->plane(4);
    }
    if (!only(5, NO_FLOW)) t->river_flow = data->plane(5);
    if (!only(6, 0)) t->carve = data->plane(6);
    for (const auto& [name, plane] : data->surface) {
        const std::optional<int32_t> slot = surface_slot(name);
        if (slot && !std::all_of(plane.begin(), plane.end(), [](uint8_t b) { return b == SBG_NO_DATA; })) t->surface[*slot] = plane.data();
    }
    t->data_ = std::move(data);
    return t;
}

const Tile* Tile::copy(const sbg_tile& from) {
    if (from.rows < 0 || from.cols < 0 || from.height == nullptr || from.biome == nullptr || from.water == nullptr) throw Error("a tile without values");
    const size_t cells = static_cast<size_t>(from.rows) * static_cast<size_t>(from.cols);
    auto data = std::make_shared<TileData>();
    data->values.reserve(cells * PLANES);
    const std::array<const int16_t*, PLANES> planes = {from.height, from.biome, from.water, from.river_floor, from.river_roof, from.river_flow, from.carve};
    std::array<std::ptrdiff_t, PLANES> at{};
    for (size_t p = 0; p < planes.size(); p++) {
        at[p] = planes[p] == nullptr ? -1 : static_cast<std::ptrdiff_t>(data->values.size());
        if (planes[p] != nullptr) data->values.insert(data->values.end(), planes[p], planes[p] + cells);
    }
    const auto plane = [&](size_t p) { return at[p] < 0 ? nullptr : data->values.data() + at[p]; };
    auto* t = new Tile();
    static_cast<sbg_tile&>(*t) = from;
    t->height = plane(0);
    t->biome = plane(1);
    t->water = plane(2);
    t->river_floor = plane(3);
    t->river_roof = plane(4);
    t->river_flow = plane(5);
    t->carve = plane(6);
    for (size_t slot = 0; slot < SBG_SURFACE_SLOTS; slot++) {
        if (from.surface[slot] == nullptr) continue;
        data->surface.emplace_back("", std::vector<uint8_t>(from.surface[slot], from.surface[slot] + cells));
        t->surface[slot] = data->surface.back().second.data();
    }
    t->data_ = std::move(data);
    return t;
}

size_t Tile::at(int32_t x, int32_t z) const {
    if (!holds(x, z)) {
        const auto n = [](int32_t v) { return std::to_string(v); };
        const auto sum = [](int32_t a, int32_t b) { return std::to_string(java::add(a, b)); };
        throw Error("world (" + n(x) + "," + n(z) + ") is outside tile (" + n(tile_x) + "," + n(tile_z) + ") bounds i[" + n(x0) + "," + sum(x0, rows) + ") j[" + n(z0) + "," +
                    sum(z0, cols) + ") \xE2\x80\x94 likely a tile-size mismatch between the tile cache and its tiles");
    }
    return size_t{from(x0, x)} * static_cast<size_t>(cols) + from(z0, z);
}

// ---- Asking --------------------------------------------------------------------------------------------------------------------------------------

void Gate::close() {
    closed_ = true;
    const std::lock_guard lock(mutex_);
    for (TileAsk* ask : waiting_) {
        const std::lock_guard its(ask->mutex_);  // who waits looks at closed_ under this one
        ask->changed_.notify_all();
    }
}

bool TileAsk::done() const {
    const std::lock_guard lock(mutex_);
    return done_;
}

bool TileAsk::decide(const std::function<void()>& how) {
    std::vector<std::function<void(const TileAsk&)>> calls;
    {
        const std::lock_guard lock(mutex_);
        if (done_) return false;
        how();
        done_ = true;
        calls.swap(calls_);
        changed_.notify_all();
    }
    for (const auto& call : calls) call(*this);
    return true;
}

bool TileAsk::answer(TileRef tile) {
    return decide([&] { tile_ = std::move(tile); });
}

bool TileAsk::refuse(const TileError& why) {
    return decide([&] { failure_ = why; });
}

void TileAsk::then(std::function<void(const TileAsk&)> call) {
    {
        const std::lock_guard lock(mutex_);
        if (!done_) {
            calls_.push_back(std::move(call));
            return;
        }
    }
    call(*this);
}

TileRef TileAsk::wait(Gate* until) {
    if (until != nullptr && !done()) {
        {
            const std::lock_guard lock(until->mutex_);
            until->waiting_.push_back(this);
        }
        bool came = false;
        {
            std::unique_lock lock(mutex_);
            changed_.wait(lock, [&] { return done_ || until->closed_; });
            came = done_;
        }
        {
            const std::lock_guard lock(until->mutex_);
            until->waiting_.erase(std::find(until->waiting_.begin(), until->waiting_.end(), this));
        }
        if (!came) throw cancelled("the far terrain is closed");
    }
    std::unique_lock lock(mutex_);
    changed_.wait(lock, [&] { return done_; });
    if (failure_) throw TileError(*failure_);
    return tile_;
}

}  // namespace stonebreak::terrain
