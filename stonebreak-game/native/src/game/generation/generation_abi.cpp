#include "stonebreak/generation.h"

#include "game/abi.hpp"
#include "game/generation/land.hpp"
#include "game/generation/shade.hpp"
#include "game/generation/spawner.hpp"
#include "game/generation/terrain.hpp"
#include "game/generation/trees.hpp"
#include "game/generation/versions.hpp"
#include "game/handle.hpp"
#include "game/java.hpp"

#include <cstddef>
#include <cstring>

using namespace stonebreak;
using abi::give;
using abi::guard;
using abi::maybe;
using abi::need;
using generation::Closed;
using generation::Land;
using generation::Spot;

static_assert(sizeof(sbg_column) == sizeof(sbw_column_info) && offsetof(sbg_column, moisture) == offsetof(sbw_column_info, moisture));

namespace {

// A question to a generator, which answers 0 or more.
template <class Body>
int32_t ask(const Body& body) {
    return guard(SBG_ERROR, [&]() -> int32_t {
        try {
            return body();
        } catch (const Closed& e) {
            abi::set_error(e.what());
            return SBG_CLOSED;
        }
    });
}

int32_t put(const std::optional<Spot>& spot, double out[3]) {
    if (spot) std::ranges::copy(*spot, &need(out, "place for it"));
    return spot ? 1 : 0;
}

template <class Body>
void quietly(const Body& body) {
    guard(0, [&] { return body(), 0; });
}

}  // namespace

int32_t sbg_tree_cells(sbg_content* content, int32_t species, int32_t x, int32_t y, int32_t z, sbg_tree_cell* out, int32_t cap) {
    return guard(SBG_ERROR, [&] {
        if (species < 0 || species >= trees::SPECIES) throw Error("no tree of kind " + std::to_string(species));
        const trees::Shape tree = trees::grow(need(content, "content").content, static_cast<trees::Species>(species), x, y, z);
        int32_t n = 0;
        for (const trees::Shape::Entry& e : tree.cells()) {
            if (n < cap) out[n] = {.x = e.at.x, .y = e.at.y, .z = e.at.z, .block = e.block};
            n++;
        }
        return n;
    });
}

int32_t sbg_height_curve(int32_t scale, int32_t curve, sbg_curve* out) {
    return guard(SBG_ERROR, [&] {
        const generation::Curve c = generation::curve(scale, curve);
        sbg_curve& to = need(out, "curve");
        to.metres = generation::scale(scale).metres;
        std::ranges::copy(c.rates, to.rates);
        std::ranges::copy(c.knots, to.knots);
        to.shelf_rate = c.shelf_rate;
        to.shelf_base = c.shelf_base;
        to.shelf_blend = c.shelf_blend;
        to.shallow_rate = c.shallow_rate;
        to.shallow_base = c.shallow_base;
        to.shallow_blend = c.shallow_blend;
        return static_cast<int32_t>(SBG_OK);
    });
}

int32_t sbg_height_curve_parse(const char* text) {
    return guard(SBG_ERROR, [&] { return generation::parse_curve(abi::view(text)).value_or(SBG_NONE); });
}

int32_t sbg_feature_sets(const sbg_features** out) {
    if (out != nullptr) *out = &generation::features(0);
    return generation::FEATURES;
}

int32_t sbg_standard_shapes(const sbg_shape_version** out) {
    if (out != nullptr) *out = &generation::shape(1);
    return generation::SHAPES;
}

int32_t sbg_terrain_type_parse(const char* name) {
    return guard(SBG_ERROR, [&] { return generation::parse_type(abi::view(name)).value_or(SBG_NONE); });
}

int32_t sbg_model_ref_path(const char* path, char* out, int32_t cap) {
    return guard(SBG_ERROR, [&] { return give(std::string_view(generation::model_path(abi::view(path))), out, cap); });
}

int32_t sbg_model_ref_title(const char* path, const char* content_id, char* out, int32_t cap) {
    return guard(SBG_ERROR, [&] { return give(std::string_view(generation::model_title(abi::view(path), abi::view(content_id))), out, cap); });
}

int32_t sbg_climate_layout_name(int32_t layout, int32_t label, char* out, int32_t cap) {
    return guard(SBG_ERROR, [&] {
        const generation::Layout& l = generation::layout(layout);
        return give(label != 0 ? l.label : l.value, out, cap);
    });
}

int32_t sbg_climate_layout_parse(const char* text) {
    return guard(SBG_ERROR, [&] { return maybe(text) ? generation::parse_layout(*maybe(text)).value_or(SBG_NONE) : SBG_NONE; });
}

int32_t sbg_shade_region(int64_t seed, int64_t x, int64_t z) {
    return guard(SBG_ERROR, [&] { return generation::is_shade_region(seed, x, z) ? 1 : 0; });
}

int32_t sbg_worldgen(const void* function) {
    return guard(SBG_ERROR, [&] { return generation::bind_worldgen(function), static_cast<int32_t>(SBG_OK); });
}

int32_t sbg_terrain_config(sbg_content* content, const sbg_terrain_desc* world, void* config) {
    return guard(SBG_ERROR, [&] {
        thread_local std::vector<uint16_t> block_flags;
        need(static_cast<sbw_gen_config*>(config), "config") =
            generation::config(need(content, "content").content, need(world, "world"), block_flags);
        return static_cast<int32_t>(SBG_OK);
    });
}

sbg_terrain* sbg_terrain_create(sbg_content* content, const sbg_terrain_desc* world) {
    return guard(nullptr, [&]() -> sbg_terrain* {
        const sbg_content& c = need(content, "content");
        return new sbg_terrain(c.host, c.content, need(world, "world"));
    });
}
void sbg_terrain_close(sbg_terrain* terrain) {
    quietly([&] { need(terrain, "terrain").close(); });
}
void sbg_terrain_destroy(sbg_terrain* terrain) { delete terrain; }
sbg_generator* sbg_terrain_generator(sbg_terrain* terrain) { return terrain == nullptr ? nullptr : &terrain->exact(); }

int32_t sbg_terrain_sample(sbg_terrain* terrain, int64_t x0, int64_t z0, int32_t count, int32_t stride, int32_t carved, int32_t* heights, int32_t* water,
                           uint16_t* surface, int32_t* trees) {
    return ask([&] { return need(terrain, "terrain").sample(x0, z0, count, stride, carved != 0, heights, water, surface, trees), 0; });
}
int32_t sbg_terrain_relief(sbg_terrain* terrain, int64_t x0, int64_t z0, int32_t count, int32_t stride, int32_t* heights) {
    return ask([&] { return need(terrain, "terrain").relief(x0, z0, count, stride, heights), 0; });
}
int32_t sbg_terrain_ring(sbg_terrain* terrain, int32_t inner, int32_t outer, int32_t blocks_per_cell) {
    return ask([&] { return need(terrain, "terrain").ring(inner, outer, blocks_per_cell), 0; });
}
int32_t sbg_terrain_far_open(sbg_terrain* terrain) {
    return ask([&] { return need(terrain, "terrain").open_far(), 0; });
}
int32_t sbg_terrain_tag(const sbg_terrain* terrain, char* out, int32_t cap) {
    return guard(SBG_ERROR, [&] { return give(std::string_view(need(terrain, "terrain").tag()), out, cap); });
}
int32_t sbg_terrain_far(const sbg_terrain* terrain, int32_t quality, const char* tag, sbg_far* out) {
    return guard(SBG_ERROR, [&] { return need(out, "place for it") = need(terrain, "terrain").far(quality, abi::view(tag)), static_cast<int32_t>(SBG_OK); });
}

sbg_generator* sbg_generator_create(const void* config, const sbg_profiles* columns) {
    return guard(nullptr, [&] { return new sbg_generator(need(static_cast<const sbw_gen_config*>(config), "config"), columns); });
}
void sbg_generator_destroy(sbg_generator* generator) { generation::GeneratorPtr(generator).reset(); }
void sbg_generator_close(sbg_generator* generator) {
    quietly([&] { need(generator, "generator").close(); });
}
int32_t sbg_generator_closing(const sbg_generator* generator) { return generator == nullptr || generator->closing() ? 1 : 0; }
int32_t sbg_generator_inside(const sbg_generator* generator) { return generator == nullptr ? 0 : generator->inside(); }
const void* sbg_generator_table(const sbg_generator* generator) {
    return guard(nullptr, [&]() -> const void* { return need(generator, "generator").table(); });
}
int32_t sbg_generator_column(sbg_generator* generator, int64_t x, int64_t z, sbg_column* out) {
    return ask([&] {
        const sbw_column_info info = need(generator, "generator").column(x, z);
        std::memcpy(&need(out, "place for it"), &info, sizeof info);
        return 0;
    });
}
int32_t sbg_generator_sample(sbg_generator* generator, int64_t x0, int64_t z0, int32_t count, int32_t stride, int32_t carved, int32_t* heights,
                             int32_t* water, uint16_t* surface, int32_t* trees) {
    return ask([&] { return need(generator, "generator").sample(x0, z0, count, stride, carved != 0, heights, water, surface, trees), 0; });
}
int32_t sbg_generator_surface(sbg_generator* generator, int64_t cx, int64_t cz, int64_t* sky, int64_t* top) {
    return ask([&] { return need(generator, "generator").surface(cx, cz, sky, top) ? 1 : 0; });
}
int32_t sbg_generator_preview(sbg_generator* generator, int64_t x, int64_t z, int32_t hydro, int32_t* ints, float* fields) {
    return ask([&] { return need(generator, "generator").preview(x, z, hydro != 0, ints, fields), 0; });
}
int32_t sbg_generator_lod_coarse(sbg_generator* generator, int32_t min_cell, sbg_generator* coarse) {
    return ask([&] { return need(generator, "generator").lod_coarse(min_cell, need(coarse, "generator")), 0; });
}
int32_t sbg_far_distance(void) {
    return guard(-1, [] { return generation::worldgen().lod_distance(); });
}

int32_t sbg_lod_qualities(const sbg_lod_quality** out) {
    if (out != nullptr) *out = &generation::lod_quality(0);
    return SBG_LOD_QUALITIES;
}
int32_t sbg_lod_quality_parse(const char* name) {
    for (int32_t i = 0; name != nullptr && i < SBG_LOD_QUALITIES; i++) {
        if (java::equals_ignore_case(name, generation::lod_quality(i).name)) return i;
    }
    return SBG_DEFAULT_LOD_QUALITY;
}
void sbg_lod_policy(int32_t blocks_per_cell, int32_t radius, int32_t near_reach, sbg_lod_bands* out) {
    if (out != nullptr) *out = generation::lod_bands(blocks_per_cell, radius, near_reach);
}
int64_t sbg_lod_content_version(sbg_content* content, int32_t clear_leaves) {
    return guard(int64_t{-1}, [&] { return generation::lod_content_version(need(content, "content").content, clear_leaves != 0); });
}

sbg_spawn_search* sbg_spawn_search_create(int64_t seed, int32_t radius) {
    return guard(nullptr, [&] { return new sbg_spawn_search(seed, radius); });
}
void sbg_spawn_search_destroy(sbg_spawn_search* search) { delete search; }
int32_t sbg_spawn_search_next(sbg_spawn_search* search, const sbg_land* land, sbg_spawn_place* out) {
    return guard(SBG_ERROR, [&] { return need(search, "search").next(Land(land), need(out, "place for it")) ? 1 : 0; });
}
int64_t sbg_stand_below(sbg_content* content, const sbg_land* land, int64_t x, int64_t z, int64_t from) {
    return guard(SBG_NO_STAND, [&] { return generation::stand_below(need(content, "content").content, Land(land), x, z, from); });
}
int32_t sbg_spawn_accept(sbg_content* content, const sbg_land* land, double x, double y, double z, double out[3]) {
    return guard(SBG_ERROR, [&] { return put(generation::accept_spawn(need(content, "content").content, Land(land), {x, y, z}), out); });
}
int32_t sbg_spawn_nearest(sbg_content* content, const sbg_land* land, int64_t x, int64_t z, int32_t radius, double out[3]) {
    return guard(SBG_ERROR, [&] { return put(generation::nearest_spawn(need(content, "content").content, Land(land), x, z, radius), out); });
}
int32_t sbg_fresh_water_spot(const sbg_land* land, int64_t x, int64_t z, double out[3]) {
    return guard(SBG_ERROR, [&] { return put(generation::fresh_water_spot(Land(land), x, z), out); });
}

sbg_spawner* sbg_spawner_create(void) {
    return guard(nullptr, [] { return new sbg_spawner(); });
}
void sbg_spawner_destroy(sbg_spawner* spawner) { delete spawner; }
int32_t sbg_spawner_tick(sbg_spawner* spawner, sbg_content* content, const sbg_land* land, sbg_entities* entities, const sbg_spawn_host* host,
                         const sbg_random* random, float seconds) {
    return guard(SBG_ERROR, [&] {
        const Land l(land);
        generation::LivingCreatures there(need(entities, "entities"));
        generation::Spawning s{.content = need(content, "content").content, .land = l, .there = there, .host = need(host, "host"), .chance = generation::Chance(need(random, "dice"))};
        need(spawner, "spawner").tick(s, seconds);
        return static_cast<int32_t>(SBG_OK);
    });
}
int32_t sbg_spawner_most(sbg_spawner* spawner, const sbg_land* land, const sbg_spawn_host* host) {
    return guard(SBG_ERROR, [&] {
        std::vector<generation::Player> players;
        const sbg_spawn_host& h = need(host, "host");
        players.resize(static_cast<size_t>(std::max(0, h.players(h.user, nullptr, 0))));
        players.resize(std::min(players.size(), static_cast<size_t>(std::max(0, h.players(h.user, players.data(), static_cast<int32_t>(players.size()))))));
        return need(spawner, "spawner").most(Land(land), players);
    });
}
int32_t sbg_animals_begin(sbg_content* content, const sbg_land* land, sbg_entities* entities, const sbg_spawn_host* host, int64_t seed, int64_t cx, int64_t cz) {
    return guard(SBG_ERROR, [&] {
        std::optional<generation::LivingCreatures> there;
        if (entities != nullptr) there.emplace(*entities);
        generation::animals_begin(need(content, "content").content, Land(land), there ? &*there : nullptr, need(host, "host"), seed, cx, cz);
        return static_cast<int32_t>(SBG_OK);
    });
}
