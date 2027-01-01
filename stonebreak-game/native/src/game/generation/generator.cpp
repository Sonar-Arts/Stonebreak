#include "game/generation/generator.hpp"

#include <array>
#include <cstddef>
#include <cstring>
#include <memory>

namespace stonebreak::generation {

Generator::Generator(const sbw_gen_config& config, const sbg_profiles* columns) : worldgen_(worldgen()) {
    sbw_gen_config c = config;
    if (c.kind == SBW_KIND_PROFILE) {
        if (columns == nullptr || columns->fill == nullptr) throw Error("a generator of somebody else's columns needs them");
        columns_ = *columns;
        c.column_fn = fill;
        c.column_user = this;
    } else if (c.standard_shape > worldgen_.standard_shape_max()) {
        // An older library ignores the field and would build land that does not fit what the world has.
        throw Error("libstonebreak_worldgen generates Standard shapes up to " + std::to_string(worldgen_.standard_shape_max()) + ", the world needs " +
                    std::to_string(c.standard_shape) + " (rebuild stonebreak-game/native)");
    }
    generator_ = worldgen_.cv_generator_create(&c);
    if (generator_ == nullptr) throw Error(std::string("sbw_cv_generator_create failed: ") + worldgen_.last_error());
}

int32_t Generator::fill(void* self, int64_t cx, int64_t cz, sbw_column_profile* out) {
    const auto& g = *static_cast<const Generator*>(self);
    if (g.closing()) return 0;
    std::memset(out, 0, offsetof(sbw_column_profile, surface));
    std::memset(out->surface, SBW_SURF_NO_DATA, sizeof out->surface);
    return g.columns_.fill(g.columns_.user, cx, cz, out) == 1 ? 1 : 0;
}

Generator::Visit::Visit(Generator& of) : of_(of) {
    uint32_t inside = of.inside_.load();
    do {
        if ((inside & CLOSING) != 0) throw Closed("generator closed");
    } while (!of.inside_.compare_exchange_weak(inside, inside + 1));
}

Generator::Visit::~Visit() {
    uint32_t inside = of_.inside_.load();
    while ((inside & CLOSING) == 0) {
        if (of_.inside_.compare_exchange_weak(inside, inside - 1)) return;
    }
    // Somebody waits, and may take the generator away once the last one has let go of the lock.
    const std::lock_guard lock(of_.mutex_);
    of_.inside_.fetch_sub(1);
    of_.out_.notify_all();
}

void Generator::close_columns() {
    std::call_once(columns_closed_, [&] {
        if (columns_.close != nullptr) columns_.close(columns_.user);
    });
}

bool Generator::close() {
    begin_close();
    close_columns();
    const std::lock_guard one(closing_);
    if (closed_) return !left_behind_;
    closed_ = true;
    {
        std::unique_lock lock(mutex_);
        left_behind_ = !out_.wait_for(lock, PATIENCE, [&] { return inside_.load() == CLOSING; });
    }
    if (left_behind_) {
        log::error("Native generator still has " + std::to_string(inside()) + " call(s) in flight after " + std::to_string(PATIENCE.count()) +
                   " s; leaking it instead of freeing it under them");
        return false;
    }
    worldgen_.cv_generator_destroy(generator_);
    return true;
}

void Generator::check(int32_t result, const char* what) const {
    if (result >= 0) return;
    const std::string why = worldgen_.last_error();
    if (closing()) throw Closed(std::string(what) + " refused: generator closing (" + why + ")");
    throw Error(std::string(what) + " failed: " + why);
}

const cv_generator* Generator::table() const {
    if (closing()) throw Closed("generator closed");
    return generator_;
}

sbw_column_info Generator::column(int64_t x, int64_t z) {
    const Visit visit(*this);
    sbw_column_info info{};
    check(worldgen_.query_column(generator_, x, z, &info), "sbw_query_column");
    return info;
}

void Generator::sample(int64_t x0, int64_t z0, int32_t count, int32_t stride, bool carved, int32_t* heights, int32_t* water, uint16_t* surface,
                       int32_t* trees) {
    const Visit visit(*this);
    check(worldgen_.sample_columns(generator_, x0, z0, count, stride, carved ? SBW_SAMPLE_CARVED : 0, heights, water, surface, trees), "sbw_sample_columns");
}

bool Generator::surface(int64_t cx, int64_t cz, int64_t* sky, int64_t* top) {
    const Visit visit(*this);
    return worldgen_.column_surface(generator_, cx, cz, sky, top) == 1;
}

void Generator::preview(int64_t x, int64_t z, bool hydro, int32_t* ints, float* fields) {
    const Visit visit(*this);
    check(worldgen_.preview_column(generator_, x, z, hydro ? 1 : 0, ints, fields), "sbw_preview_column");
}

int32_t Generator::biome(int64_t x, int64_t z) {
    const Visit visit(*this);
    if (columns_.fill == nullptr) {
        std::array<int32_t, 4> ints{};
        check(worldgen_.preview_column(generator_, x, z, 0, ints.data(), nullptr), "sbw_preview_column");
        return ints[2];
    }
    const auto profile = std::make_unique<sbw_column_profile>();
    if (fill(this, x >> 5, z >> 5, profile.get()) != 1) {
        if (closing()) throw Closed("no columns: generator closing");
        throw Error("no columns at " + std::to_string(x) + ", " + std::to_string(z));
    }
    return profile->biome[static_cast<size_t>((z & 31) * 32 + (x & 31))];
}

void Generator::lod_coarse(int32_t min_cell, const Generator& coarse) {
    const Visit visit(*this);
    check(worldgen_.lod_coarse(generator_, min_cell, coarse.table()), "sbw_lod_coarse");
}

}  // namespace stonebreak::generation
