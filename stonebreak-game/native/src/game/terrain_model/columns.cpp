#include "game/terrain_model/columns.hpp"

#include "game/generation/shade.hpp"
#include "game/java.hpp"
#include "game/java_math.hpp"

#include <algorithm>
#include <array>

namespace stonebreak::terrain {

namespace {

constexpr int32_t kChunk = 16;

int32_t exact(int64_t v) {
    if (v < INT32_MIN || v > INT32_MAX) throw Error("integer overflow");
    return static_cast<int32_t>(v);
}

bool takes_beach(int32_t biome) {
    switch (biome) {
        case SBW_ICE_FIELDS: case SBW_STONY_PEAKS: case SBW_BADLANDS: case SBW_TUNDRA: case SBW_TAIGA: case SBW_SNOWY_PLAINS: return false;
        default: return true;
    }
}

int16_t value(const int16_t* plane, size_t at, int16_t none) { return plane == nullptr ? none : plane[at]; }

// The highest level of open sea within `reach` columns, or none. What lies in another tile counts only with `others`.
int16_t sea_near(const Tile& tile, int32_t x, int32_t z, int32_t reach, TileSource* others) {
    int16_t best = NO_WATER;
    TileRef other;
    for (int32_t dx = -reach; dx <= reach; dx++) {
        for (int32_t dz = -reach; dz <= reach; dz++) {
            if (dx * dx + dz * dz > reach * reach + reach) continue;
            const int32_t nx = java::add(x, dx), nz = java::add(z, dz);
            const Tile* t = &tile;
            if (!tile.holds(nx, nz)) {
                if (others == nullptr) continue;
                if (!other || !other->holds(nx, nz)) other = others->tile(nx, nz);
                t = &*other;
            }
            const size_t at = t->at(nx, nz);
            if (is_ocean(t->biome[at])) best = std::max(best, t->water[at]);
        }
    }
    return best;
}

int32_t biome_in(TileSource& from, const Tile& tile, const sbg_tile_rule& rule, int32_t x, int32_t z, int32_t height) {
    const int32_t model = tile.biome[tile.at(x, z)];
    // Only low coasts need to look at their neighbours.
    const int32_t sea = height >= SBG_SEA_LEVEL + rule.beach_band || !takes_beach(biome_of(model))
                            ? NO_WATER
                            : sea_near(tile, x, z, rule.beach_reach, rule.across != 0 ? &from : nullptr);
    return shaded(rule, biome_of(model, height, sea, rule.beach_band), model, x, z, [&](int64_t px, int64_t pz) { return is_sea(from, 1, px, pz); });
}

}  // namespace

// ---- Biomes --------------------------------------------------------------------------------------------------------------------------------------

int32_t biome_of(int32_t model) {
    switch (model) {
        case 41: case 44: case 46: return SBW_OCEAN;    // warm, temperate, cold
        case 48: return SBW_ICE_FIELDS;                 // frozen ocean
        case 1: case 8: case 23: return SBW_PLAINS;     // plains, forest, jungle
        case 3: case 116: return SBW_SNOWY_PLAINS;      // and sparse snowy taiga
        case 115: return SBW_MEADOW;                    // sparse taiga has no snow
        case 5: return SBW_DESERT;
        case 205: return SBW_RED_SAND_DESERT;           // a whole desert, never patches of one
        case 206: return SBW_SHADE;
        case 6: return SBW_SWAMP;
        case 29: case 108: return SBW_MEADOW;           // meadow, sparse forest
        case 15: case 16: return SBW_TAIGA;
        case 17: return SBW_PLAINS;                     // savanna, whose thin bands would be stripes of cactus as a desert
        case 19: case 35: return SBW_STONY_PEAKS;
        case 26: return SBW_BADLANDS;
        case 31: return SBW_TUNDRA;
        case 32: case 33: return SBW_ICE_FIELDS;
        default: return SBW_PLAINS;                     // one a newer model may have
    }
}

bool is_ocean(int32_t model) { return model == 41 || model == 44 || model == 46 || model == 48; }

int32_t biome_of(int32_t model, int32_t height, int32_t sea, int32_t band) {
    const int32_t biome = biome_of(model);
    const bool shore = sea != NO_WATER && sea <= SBG_SEA_LEVEL && height >= sea && height < java::add(sea, band);
    return shore && takes_beach(biome) ? SBW_BEACH : biome;
}

bool clear_of_sea(int64_t x, int64_t z, const SeaProbe& sea) {
    constexpr int64_t clearance = 96;
    constexpr std::array<int64_t, 8> ring_x = {1, 1, 0, -1, -1, -1, 0, 1}, ring_z = {0, 1, 1, 1, 0, -1, -1, -1};
    for (int64_t ring = 1; ring <= 2; ring++) {
        const int64_t r = clearance * ring / 2;
        for (size_t d = 0; d < ring_x.size(); d++) {
            const int64_t along = ring_x[d] != 0 && ring_z[d] != 0 ? r * 707 / 1000 : r;  // as far diagonally as along an axis
            if (sea(x + ring_x[d] * along, z + ring_z[d] * along)) return false;
        }
    }
    return true;
}

int32_t shaded(const sbg_tile_rule& rule, int32_t mapped, int32_t model, int64_t x, int64_t z, const SeaProbe& sea) {
    if (rule.shade == 0 || (model != 1 && model != 8 && model != 29 && model != 108) || (mapped != SBW_PLAINS && mapped != SBW_MEADOW)) return mapped;
    return generation::is_shade_region(rule.seed, x, z) && clear_of_sea(x, z, sea) ? SBW_SHADE : mapped;
}

// ---- Columns -------------------------------------------------------------------------------------------------------------------------------------

int32_t ground(int32_t height) { return std::max(1, std::min(height, SBG_MAX_Y - 1)); }

int32_t biome_at(TileSource& from, const sbg_tile_rule& rule, int32_t x, int32_t z) {
    const TileRef tile = from.tile(x, z);
    return biome_in(from, *tile, rule, x, z, tile->height[tile->at(x, z)]);
}

bool is_sea(TileSource& from, int32_t lod, int64_t x, int64_t z) {
    const int32_t sx = exact(java::long_div(x, lod)), sz = exact(java::long_div(z, lod));
    const TileRef tile = from.tile(sx, sz);
    return is_ocean(tile->biome[tile->at(sx, sz)]);
}

void FarLand::open() {
    const std::lock_guard lock(mutex_);
    gate_ = std::make_shared<Gate>();
}

void FarLand::close() {
    std::shared_ptr<Gate> gate;
    {
        const std::lock_guard lock(mutex_);
        gate = gate_;
    }
    gate->close();
}

Columns::Columns(std::shared_ptr<TileSource> from, int32_t lod, const sbg_tile_rule& rule, std::shared_ptr<FarLand> far)
    : from_(std::move(from)), lod_(lod), rule_(rule), far_(std::move(far)) {
    if (lod < 1 || 32 % lod != 0) throw Error("coarse lod must be 2..32 and divide 32, got " + std::to_string(lod));
}

void Columns::fill(int64_t cx, int64_t cz, sbw_column_profile& out) {
    std::optional<Deferred> deferred;
    if (const int32_t distance = far_ == nullptr ? -1 : sbg_far_distance(); distance >= 0) {
        const std::lock_guard lock(far_->mutex_);
        deferred.emplace(lod_priority(distance), far_->gate_);
    }
    if (lod_ == 1) fine(cx, cz, out);
    else coarse(cx, cz, out);
}

namespace {

void put(const Tile& tile, size_t from, int32_t height, int32_t biome, sbw_column_profile& out, size_t to) {
    out.height[to] = height;
    const int16_t water = tile.water[from], flow = value(tile.river_flow, from, NO_FLOW);
    out.water[to] = water == NO_WATER ? SBW_NO_WATER : water;
    out.river_floor[to] = value(tile.river_floor, from, NO_TUNNEL);
    out.river_roof[to] = value(tile.river_roof, from, NO_TUNNEL);
    out.biome[to] = static_cast<uint8_t>(biome);
    out.river_flow[to] = static_cast<int8_t>(flow < 0 || flow > 7 ? -1 : flow);
    out.carve[to] = static_cast<uint16_t>(value(tile.carve, from, 0));
    for (size_t slot = 0; slot < SBG_SURFACE_SLOTS; slot++) {
        if (tile.surface[slot] != nullptr) out.surface[slot][to] = tile.surface[slot][from];
    }
}

}  // namespace

// Four parts of 16 x 16 columns, each of which lies in one tile.
void Columns::fine(int64_t cx, int64_t cz, sbw_column_profile& out) {
    for (int32_t px = 0; px < 2; px++) {
        for (int32_t pz = 0; pz < 2; pz++) {
            const auto first = [](int64_t part) { return static_cast<int32_t>(static_cast<uint32_t>(exact(part)) * static_cast<uint32_t>(kChunk)); };
            const int32_t x0 = first(cx * 2 + px), z0 = first(cz * 2 + pz);
            const TileRef tile = from_->tile(x0, z0);
            for (int32_t x = 0; x < kChunk; x++) {
                for (int32_t z = 0; z < kChunk; z++) {
                    const int32_t wx = x0 + x, wz = z0 + z;
                    const size_t at = tile->at(wx, wz);
                    const int32_t height = ground(tile->height[at]);
                    put(*tile, at, height, biome_in(*from_, *tile, rule_, wx, wz, height), out,
                        static_cast<size_t>((pz * kChunk + z) * 32 + px * kChunk + x));
                }
            }
            from_->tile(x0, z0);  // the last one used, after the neighbours that were looked at
        }
    }
}

void Columns::coarse(int64_t cx, int64_t cz, sbw_column_profile& out) {
    const int32_t n = 32 / lod_;
    const int32_t x0 = exact(java::long_div(cx * 32, lod_)), z0 = exact(java::long_div(cz * 32, lod_));
    const TileRef tile = from_->tile(x0, z0);
    const SeaProbe sea = [&](int64_t x, int64_t z) { return is_sea(*from_, lod_, x, z); };
    for (int32_t a = 0; a < n; a++) {
        for (int32_t b = 0; b < n; b++) {
            const int32_t sx = x0 + a, sz = z0 + b;
            const size_t at = tile->at(sx, sz);
            const int32_t height = ground(tile->height[at]), model = tile->biome[at];
            int32_t biome = biome_of(model, height, sea_near(*tile, sx, sz, 1, nullptr), rule_.beach_band);
            biome = shaded(rule_, biome, model, int64_t{sx} * lod_ + lod_ / 2, int64_t{sz} * lod_ + lod_ / 2, sea);
            for (int32_t x = a * lod_; x < (a + 1) * lod_; x++) {
                for (int32_t z = b * lod_; z < (b + 1) * lod_; z++) put(*tile, at, height, biome, out, static_cast<size_t>(z * 32 + x));
            }
        }
    }
}

}  // namespace stonebreak::terrain
