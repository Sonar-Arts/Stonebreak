#include "game/terrain_model/maker.hpp"

#include "game/image.hpp"

#include <algorithm>
#include <cstring>

namespace stonebreak::terrain {

sbg_tile_maker maker_of(const void* function) {
    void* library = image::holding(function);
    if (library == nullptr) throw Error("the terrain library: that address is in no library");
    const auto find = [&](const char* name) {
        void* p = image::symbol(library, name);
        if (p == nullptr) throw Error(std::string("the terrain library: the library of that address has no ") + name);
        return p;
    };
    if (const int32_t have = reinterpret_cast<int32_t (*)()>(find("sbtg_abi_version"))(); have != SBTG_ABI_VERSION) {
        throw Error("the terrain library has version " + std::to_string(have) + ", this library was built for " + std::to_string(SBTG_ABI_VERSION));
    }
    sbg_tile_maker m;
#define F(field, name)                                                            \
    static_assert(std::is_same_v<decltype(m.field), decltype(&::name)>, #name);  \
    m.field = reinterpret_cast<decltype(m.field)>(find(#name));
    F(last_error, sbtg_last_error)
    F(open, sbtg_terrain_open)
    F(close, sbtg_terrain_close)
    F(info, sbtg_terrain_info)
    F(warmup, sbtg_terrain_warmup)
    F(set_world, sbtg_terrain_set_world)
    F(set_lanes, sbtg_terrain_set_lanes)
    F(lanes, sbtg_terrain_lanes)
    F(tile, sbtg_terrain_tile)
    F(tile_lane, sbtg_terrain_tile_lane)
    F(planes, sbtg_tile_planes)
    F(surface_count, sbtg_tile_surface_count)
    F(surface_name, sbtg_tile_surface_name)
    F(surface, sbtg_tile_surface)
    F(tile_free, sbtg_tile_free)
    F(stats, sbtg_terrain_stats)
    F(release, sbtg_terrain_release)
    F(trim, sbtg_terrain_trim)
#undef F
    return m;
}

Maker::Maker(const sbg_tile_maker& functions, const Options& options) : f_(functions) {
    const std::string engine = files::text(options.engine), folder = files::text(options.folder), kernels = files::text(options.kernels), nvrtc = files::text(options.nvrtc);
    sbtg_terrain_options o{};
    o.device = options.device;
    o.cache_dir = kernels.c_str();
    o.nvrtc_path = nvrtc.c_str();
    o.host_cache_bytes = std::max<int64_t>(0, options.host_cache_bytes);
    o.pool_host_keep_bytes = std::max<int64_t>(0, options.pool_keep_bytes);
    terrain_ = f_.open(engine.c_str(), folder.c_str(), &o);
    if (terrain_ == nullptr) throw Error(std::string("sbtg_terrain_open: ") + f_.last_error());
    info_ = f_.info(terrain_);
}

Maker::~Maker() { f_.close(terrain_); }

void Maker::check(int32_t result, const char* what) const {
    if (result != 0) throw Error(std::string(what) + " (" + std::to_string(result) + "): " + f_.last_error());
}

int32_t Maker::lanes() const { return f_.lanes(terrain_); }
void Maker::set_lanes(int32_t n) {
    if (n > 1 && lanes() == 1) check(f_.set_lanes(terrain_, n), "sbtg_terrain_set_lanes");
}
void Maker::warm_up() { check(f_.warmup(terrain_), "sbtg_terrain_warmup"); }
void Maker::set_world(int32_t index, const std::string& json) { check(f_.set_world(terrain_, index, json.c_str()), "sbtg_terrain_set_world"); }
void Maker::release() { check(f_.release(terrain_), "sbtg_terrain_release"); }
void Maker::trim() { check(f_.trim(terrain_), "sbtg_terrain_trim"); }

std::shared_ptr<const TileData> Maker::tile(int32_t lane, int32_t world, int64_t seed, int32_t x, int32_t z, int32_t lod) {
    sbtg_tile* made = nullptr;
    if (lane == 0) check(f_.tile(terrain_, world, seed, x, z, lod, &made), "sbtg_terrain_tile");
    else check(f_.tile_lane(terrain_, lane, world, seed, x, z, lod, &made), "sbtg_terrain_tile_lane");
    const std::unique_ptr<sbtg_tile, sbg_maker_tile_free_fn> tile(made, f_.tile_free);
    auto out = std::make_shared<TileData>();
    const int16_t* values = f_.planes(made, &out->planes, &out->rows, &out->cols);
    out->values.assign(values, values + out->cells() * static_cast<size_t>(out->planes));
    const int32_t n = f_.surface_count(made);
    for (int32_t i = 0; i < n; i++) {
        const uint8_t* plane = f_.surface(made, i);
        out->surface.emplace_back(f_.surface_name(made, i), std::vector<uint8_t>(plane, plane + out->cells()));
    }
    return out;
}

std::string Maker::stats() const {
    const int32_t n = f_.stats(terrain_, nullptr, 0);
    if (n < 0) return "{}";
    std::string out(static_cast<size_t>(n) + 1, '\0');
    f_.stats(terrain_, out.data(), n + 1);
    out.resize(std::strlen(out.c_str()));
    return out;
}

}  // namespace stonebreak::terrain
