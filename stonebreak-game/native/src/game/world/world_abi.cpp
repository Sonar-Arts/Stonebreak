// stonebreak/world.h
#include "game/abi.hpp"
#include "game/error.hpp"
#include "game/handle.hpp"
#include "game/saves/files.hpp"
#include "game/world/bodies.hpp"
#include "game/world/looks.hpp"
#include "game/world/plants.hpp"
#include "game/world/world.hpp"

#include <algorithm>
#include <cstring>
#include <memory>
#include <string>
#include <string_view>
#include <utility>
#include <vector>

using namespace stonebreak;

struct sbg_cube {
    World::CubeRef cube;
};

namespace {

const Content& content_of(sbg_content* c) { return abi::need(c, "content").content; }
World& of(sbg_world* w) { return abi::need(w, "world"); }
const World& of(const sbg_world* w) { return abi::need(w, "world"); }

int64_t give_bytes(std::string_view bytes, void* out, int64_t cap) {
    if (out != nullptr && cap > 0) std::memcpy(out, bytes.data(), std::min(bytes.size(), static_cast<size_t>(cap)));
    return static_cast<int64_t>(bytes.size());
}

const char* not_a_system = "no such system";

}  // namespace

// ---- names of states -----------------------------------------------------------------------------------------------------------------

sbg_states* sbg_states_create(sbg_state_named_fn named, void* user) {
    return abi::guard(nullptr, [&] { return new sbg_states(named, user); });
}
void sbg_states_destroy(sbg_states* states) { delete states; }
int32_t sbg_states_number(sbg_states* states, const char* name) {
    return abi::guard(SBG_ERROR, [&] { return abi::need(states, "table of states").number(abi::maybe(name)); });
}
int32_t sbg_states_find(const sbg_states* states, const char* name) {
    return abi::guard(SBG_ERROR, [&] { return name == nullptr ? 0 : abi::need(states, "table of states").find(name); });
}
const char* sbg_states_name(const sbg_states* states, int32_t number) {
    return abi::guard(nullptr, [&] { return abi::need(states, "table of states").name(number); });
}
int32_t sbg_states_count(const sbg_states* states) {
    return abi::guard(SBG_ERROR, [&] { return abi::need(states, "table of states").count(); });
}
int32_t sbg_states_replace(sbg_states* states, const char* names, int32_t count) {
    return abi::guard(SBG_ERROR, [&] {
        std::vector<std::string_view> all;
        for (int32_t i = 0; i < count; i++) {
            all.emplace_back(names);
            names += all.back().size() + 1;
        }
        abi::need(states, "table of states").replace(all);
        return SBG_OK;
    });
}
int32_t sbg_states_load(sbg_states* states, const char* path) {
    return abi::guard(SBG_ERROR, [&] { return abi::need(states, "table of states").load(saves::path_of(abi::view(path))) ? 1 : 0; });
}
int32_t sbg_states_save(sbg_states* states, const char* path) {
    return abi::guard(SBG_ERROR, [&] {
        abi::need(states, "table of states").save(saves::path_of(abi::view(path)));
        return SBG_OK;
    });
}

// ---- the world ----------------------------------------------------------------------------------------------------------------------

sbg_world* sbg_world_create(const sbg_world_desc* desc) {
    return abi::guard(nullptr, [&] { return new sbg_world(abi::need(desc, "description")); });
}
void sbg_world_close(sbg_world* world) {
    abi::guard(SBG_ERROR, [&] {
        of(world).close();
        return SBG_OK;
    });
}
void sbg_world_destroy(sbg_world* world) { delete world; }
void sbg_world_set_physics(sbg_world* world, void* physics) {
    if (world != nullptr) world->set_physics(static_cast<cp_world*>(physics));
}

int64_t sbg_chance_seed(int64_t seed, const char* name) { return WorldRandom::stream_seed(seed, abi::view(name)); }
void sbg_world_chance_restart(sbg_world* world) {
    if (world != nullptr) world->random().restart();
}

// ---- cells --------------------------------------------------------------------------------------------------------------------------

int32_t sbg_world_set(sbg_world* world, int64_t x, int64_t y, int64_t z, int32_t block, int32_t player, const char* state, int32_t* before) {
    return abi::guard(SBG_ERROR, [&] { return of(world).set({x, y, z}, block, player != 0, state, before); });
}
int32_t sbg_world_set_raw(sbg_world* world, int64_t x, int64_t y, int64_t z, int32_t block) {
    return abi::guard(SBG_ERROR, [&] { return of(world).set_raw({x, y, z}, block) ? 1 : 0; });
}
int32_t sbg_world_set_simulated(sbg_world* world, int64_t x, int64_t y, int64_t z, int32_t block) {
    return abi::guard(SBG_ERROR, [&] { return of(world).set_simulated({x, y, z}, block) ? 1 : 0; });
}

int32_t sbg_world_state_number(const sbg_world* world, int64_t x, int64_t y, int64_t z) {
    return abi::guard(SBG_ERROR, [&] { return of(world).state_number({x, y, z}); });
}
int32_t sbg_world_state(const sbg_world* world, int64_t x, int64_t y, int64_t z, char* out, int32_t cap) {
    return abi::guard(SBG_ERROR, [&] { return abi::give(of(world).state({x, y, z}), out, cap); });
}
int32_t sbg_world_state_set(sbg_world* world, int64_t x, int64_t y, int64_t z, const char* state) {
    return abi::guard(SBG_ERROR, [&] {
        of(world).set_state({x, y, z}, abi::maybe(state));
        return SBG_OK;
    });
}
int32_t sbg_world_state_set_raw(sbg_world* world, int64_t x, int64_t y, int64_t z, const char* state) {
    return abi::guard(SBG_ERROR, [&] {
        of(world).set_raw_state({x, y, z}, abi::maybe(state));
        return SBG_OK;
    });
}
int32_t sbg_world_facing_set(sbg_world* world, int64_t x, int64_t y, int64_t z, int32_t facing) {
    return abi::guard(SBG_ERROR, [&] {
        of(world).set_facing({x, y, z}, facing);
        return SBG_OK;
    });
}
int32_t sbg_world_anim_set(sbg_world* world, int64_t x, int64_t y, int64_t z, const char* anim) {
    return abi::guard(SBG_ERROR, [&] {
        of(world).set_anim({x, y, z}, abi::maybe(anim));
        return SBG_OK;
    });
}

int32_t sbg_world_water(const sbg_world* world, int64_t x, int64_t y, int64_t z) {
    return abi::guard(SBG_ERROR, [&] { return of(world).water({x, y, z}); });
}
int32_t sbg_world_water_set(sbg_world* world, int64_t x, int64_t y, int64_t z, int32_t water) {
    return abi::guard(SBG_ERROR, [&] { return of(world).set_water({x, y, z}, water) ? 1 : 0; });
}
int32_t sbg_water_of(int32_t stored) { return water_of(stored); }
int32_t sbg_water_stored(int32_t water) {
    return abi::guard(SBG_ERROR, [&] { return water_stored(water); });
}
float sbg_water_height(int32_t level) { return water_height(level); }

int32_t sbg_world_snow(const sbg_world* world, int64_t x, int64_t y, int64_t z) {
    return abi::guard(SBG_ERROR, [&] { return of(world).snow({x, y, z}); });
}
int32_t sbg_world_snow_set(sbg_world* world, int64_t x, int64_t y, int64_t z, int32_t layers) {
    return abi::guard(SBG_ERROR, [&] {
        of(world).set_snow({x, y, z}, layers);
        return SBG_OK;
    });
}

int32_t sbg_world_drop_torches(sbg_world* world, int64_t x, int64_t y, int64_t z, int32_t gone, int64_t out[15]) {
    return abi::guard(SBG_ERROR, [&] {
        const std::vector<Pos> fell = of(world).drop_torches({x, y, z}, gone != 0);
        for (size_t i = 0; i < fell.size() && out != nullptr; i++) {
            out[i * 3] = fell[i].x;
            out[i * 3 + 1] = fell[i].y;
            out[i * 3 + 2] = fell[i].z;
        }
        return static_cast<int32_t>(fell.size());
    });
}
int32_t sbg_world_known(const sbg_world* world, int64_t x0, int64_t y0, int64_t z0, int64_t x1, int64_t y1, int64_t z1) {
    return abi::guard(SBG_ERROR, [&] { return of(world).known({x0, y0, z0}, {x1, y1, z1}) ? 1 : 0; });
}

void sbg_physics_touched(void* physics, int32_t what, int64_t x, int64_t y, int64_t z) { physics_touched(static_cast<cp_world*>(physics), what, x, y, z); }
void sbg_world_touched(sbg_world* world, int32_t what, int64_t x, int64_t y, int64_t z) {
    if (world != nullptr) world->touched(what, x, y, z);
}

// ---- what the engine is told -----------------------------------------------------------------------------------------------------------

int32_t sbg_block_stops_sky(sbg_content* content, int32_t block) {
    return abi::guard(SBG_ERROR, [&] { return stops_sky(content_of(content), block) ? 1 : 0; });
}
int32_t sbg_block_flags(sbg_content* content, const sbg_looks* looks, uint16_t* out, int32_t cap) {
    return abi::guard(SBG_ERROR, [&] {
        const std::vector<uint16_t> flags = block_flags(content_of(content), abi::need(looks, "looks"));
        if (out != nullptr && cap > 0) std::copy_n(flags.begin(), std::min(flags.size(), static_cast<size_t>(cap)), out);
        return static_cast<int32_t>(flags.size());
    });
}
int32_t sbg_voxels_define(sbg_content* content, void* voxels, const sbg_looks* looks) {
    return abi::guard(SBG_ERROR, [&] {
        define_voxels(content_of(content), static_cast<cv_world*>(voxels), abi::need(looks, "looks"));
        return SBG_OK;
    });
}

sbg_bodies* sbg_bodies_create(sbg_content* content, const sbg_world* world) {
    return abi::guard(nullptr, [&] { return new sbg_bodies(abi::need(content, "content"), world); });
}
void sbg_bodies_destroy(sbg_bodies* bodies) { delete bodies; }
void sbg_bodies_bind(sbg_bodies* bodies, void* physics) {
    if (bodies != nullptr) bodies->bind(static_cast<cp_world*>(physics));
}
void* sbg_bodies_filler(void) {
    const cp_fill_fn fill = [](void* user, int64_t x0, int64_t y0, int64_t z0, int32_t sx, int32_t sy, int32_t sz, uint16_t* shapes, uint16_t* fluids) {
        const int32_t known = abi::guard(SBG_ERROR, [&] { return static_cast<sbg_bodies*>(user)->fill({x0, y0, z0}, sx, sy, sz, shapes, fluids) ? 1 : 0; });
        if (known < 0) log::error(std::string("Physics source failed; treating the cells as unloaded: ") + sbg_last_error());
        return std::max(0, known);
    };
    return reinterpret_cast<void*>(fill);
}
int32_t sbg_bodies_fill(sbg_bodies* bodies, const sbg_cells* cells, int64_t x0, int64_t y0, int64_t z0, int32_t sx, int32_t sy, int32_t sz, uint16_t* shapes,
                        uint16_t* fluids) {
    return abi::guard(SBG_ERROR, [&] {
        abi::need(bodies, "bodies").fill(Cells(cells), {x0, y0, z0}, sx, sy, sz, shapes, fluids);
        return 1;
    });
}

// ---- cubes ------------------------------------------------------------------------------------------------------------------------

int64_t sbg_world_cubes(const sbg_world* world, int64_t* out, int64_t cap) {
    return abi::guard(SBG_ERROR, [&] {
        const auto all = of(world).cubes();
        for (size_t i = 0; i < all.size() && out != nullptr && static_cast<int64_t>(i) < cap; i++) {
            out[i * 3] = all[i]->pos.x;
            out[i * 3 + 1] = all[i]->pos.y;
            out[i * 3 + 2] = all[i]->pos.z;
        }
        return static_cast<int64_t>(all.size());
    });
}
int32_t sbg_world_has_cube(const sbg_world* world, int64_t cx, int64_t cy, int64_t cz) {
    return abi::guard(SBG_ERROR, [&] { return of(world).cube({cx, cy, cz}) ? 1 : 0; });
}
int32_t sbg_world_need_cube(sbg_world* world, int64_t cx, int64_t cy, int64_t cz) {
    return abi::guard(SBG_ERROR, [&] { return of(world).need_cube({cx, cy, cz}) ? 1 : 0; });
}
sbg_cube* sbg_cube_create(int64_t cx, int64_t cy, int64_t cz) {
    return abi::guard(nullptr, [&] { return new sbg_cube{std::make_shared<Cube>(CubePos{cx, cy, cz})}; });
}
sbg_cube* sbg_world_cube(const sbg_world* world, int64_t cx, int64_t cy, int64_t cz) {
    return abi::guard(nullptr, [&]() -> sbg_cube* {
        auto cube = of(world).cube({cx, cy, cz});
        return cube ? new sbg_cube{std::move(cube)} : nullptr;
    });
}
void sbg_cube_drop(sbg_cube* cube) { delete cube; }

int64_t sbg_cube_section(const sbg_cube* cube, const char* name, void* out, int64_t cap) {
    return abi::guard(SBG_ERROR, [&]() -> int64_t {
        std::string bytes;
        if (!abi::need(cube, "cube").cube->section(abi::view(name), bytes)) return SBG_NONE;
        return give_bytes(bytes, out, cap);
    });
}
int32_t sbg_cube_section_set(sbg_cube* cube, const char* name, const void* bytes, int64_t size) {
    return abi::guard(SBG_ERROR, [&] {
        const std::string_view view(static_cast<const char*>(bytes), size < 0 ? 0 : static_cast<size_t>(size));
        abi::need(cube, "cube").cube->set_section(abi::view(name), size < 0 ? nullptr : &view);
        return SBG_OK;
    });
}
int64_t sbg_cube_bytes(sbg_cube* cube, void* out, int64_t cap) {
    return abi::guard(SBG_ERROR, [&] { return give_bytes(abi::need(cube, "cube").cube->bytes(static_cast<size_t>(std::max<int64_t>(0, cap))), out, cap); });
}
int32_t sbg_cube_bytes_set(sbg_cube* cube, const void* bytes, int64_t size) {
    return abi::guard(SBG_ERROR, [&] {
        abi::need(cube, "cube").cube->read({static_cast<const char*>(bytes), static_cast<size_t>(std::max<int64_t>(0, size))});
        return SBG_OK;
    });
}
int32_t sbg_cube_dirty(const sbg_cube* cube) { return cube != nullptr && cube->cube->dirty() ? 1 : 0; }
void sbg_cube_touch(sbg_cube* cube) {
    if (cube != nullptr) cube->cube->touch();
}
int32_t sbg_cube_text(const sbg_cube* cube, int32_t cell, char* out, int32_t cap) {
    return abi::guard(SBG_ERROR, [&]() -> int32_t {
        std::string text;
        if (!abi::need(cube, "cube").cube->text(static_cast<uint16_t>(cell), text)) return SBG_NONE;
        return abi::give(std::string_view(text), out, cap);
    });
}
int32_t sbg_cube_text_set(sbg_cube* cube, int32_t cell, const char* raw) {
    return abi::guard(SBG_ERROR, [&] {
        const std::string text(abi::view(raw));
        abi::need(cube, "cube").cube->set_text(static_cast<uint16_t>(cell), raw == nullptr ? nullptr : &text);
        return SBG_OK;
    });
}
int32_t sbg_cube_texts(const sbg_cube* cube, sbg_text_visit_fn visit, void* user) {
    return abi::guard(SBG_ERROR, [&] {
        const auto texts = abi::need(cube, "cube").cube->texts();
        for (const auto& [cell, text] : texts) visit(user, cell, text.c_str());
        return static_cast<int32_t>(texts.size());
    });
}
int32_t sbg_world_states(const sbg_world* world, const sbg_cube* cube, int32_t raw, sbg_cell_visit_fn visit, void* user) {
    return abi::guard(SBG_ERROR, [&] {
        const World& w = of(world);
        int32_t n = 0;
        const auto each = [&](const Pos& p, const std::string& state) {
            visit(user, p.x, p.y, p.z, state.c_str());
            n++;
        };
        if (raw != 0) {
            w.each_state(*abi::need(cube, "cube").cube, each);
        } else {
            w.each_own_state(*abi::need(cube, "cube").cube, each);
        }
        return n;
    });
}
const sbg_cells* sbg_world_cells(sbg_world* world) { return world == nullptr ? nullptr : world->cells(); }

// ---- what happens by itself ---------------------------------------------------------------------------------------------------------

int32_t sbg_world_stream(sbg_world* world, void* stream, int32_t installs, int32_t meshes, int64_t mesh_bytes, int32_t unloads) {
    return abi::guard(SBG_ERROR, [&] {
        of(world).stream(static_cast<cv_stream*>(stream), {installs, meshes, mesh_bytes, unloads, {}});
        return SBG_OK;
    });
}
int32_t sbg_world_reload(sbg_world* world, int64_t cx, int64_t cy, int64_t cz) {
    return abi::guard(SBG_ERROR, [&] {
        of(world).reload({cx, cy, cz});
        return SBG_OK;
    });
}
int32_t sbg_world_settle(sbg_world* world) {
    return abi::guard(SBG_ERROR, [&] {
        of(world).settle();
        return SBG_OK;
    });
}
int32_t sbg_world_flush(sbg_world* world, int32_t closing) {
    return abi::guard(SBG_ERROR, [&] {
        of(world).flush(closing != 0);
        return SBG_OK;
    });
}

int32_t sbg_world_tick(sbg_world* world, float seconds) {
    return abi::guard(SBG_ERROR, [&] {
        of(world).tick(seconds);
        return SBG_OK;
    });
}
int32_t sbg_world_advance(sbg_world* world, int32_t system, int32_t ticks) {
    return abi::guard(SBG_ERROR, [&] {
        World& w = of(world);
        switch (system) {
            case SBG_SYSTEM_WATER: w.flowing.advance(ticks); break;
            case SBG_SYSTEM_LEAVES: w.leaves.advance(ticks); break;
            case SBG_SYSTEM_SAPLINGS: w.saplings.advance(ticks); break;
            case SBG_SYSTEM_BUSHES: w.bushes.advance(ticks); break;
            case SBG_SYSTEM_KELP: w.kelp.advance(ticks); break;
            case SBG_SYSTEM_SOIL: w.soil.advance(ticks); break;
            case SBG_SYSTEM_WHEAT: w.wheat.advance(ticks); break;
            default: throw Error(not_a_system);
        }
        return SBG_OK;
    });
}
int32_t sbg_world_waiting(const sbg_world* world, int32_t system) {
    return abi::guard(SBG_ERROR, [&] {
        const World& w = of(world);
        switch (system) {
            case SBG_SYSTEM_WATER: return w.flowing.waiting();
            case SBG_SYSTEM_LEAVES: return w.leaves.falling();
            case SBG_SYSTEM_SAPLINGS: return w.saplings.growing();
            case SBG_SYSTEM_BUSHES: return w.bushes.growing();
            case SBG_SYSTEM_KELP: return w.kelp.growing();
            case SBG_SYSTEM_SOIL: return w.soil.looked_after();
            case SBG_SYSTEM_WHEAT: return w.wheat.growing();
            default: throw Error(not_a_system);
        }
    });
}
int32_t sbg_world_remaining(const sbg_world* world, int32_t system, int64_t x, int64_t y, int64_t z) {
    return abi::guard(SBG_ERROR, [&] {
        const World& w = of(world);
        switch (system) {
            case SBG_SYSTEM_SAPLINGS: return w.saplings.left({x, y, z});
            case SBG_SYSTEM_BUSHES: return w.bushes.left({x, y, z});
            case SBG_SYSTEM_KELP: return w.kelp.left({x, y, z});
            case SBG_SYSTEM_WHEAT: return w.wheat.left({x, y, z});
            default: throw Error(not_a_system);
        }
    });
}
int32_t sbg_world_pick_bush(sbg_world* world, int64_t x, int64_t y, int64_t z) {
    return abi::guard(SBG_ERROR, [&] { return of(world).bushes.pick({x, y, z}) ? 1 : 0; });
}
int32_t sbg_bush_ticks(int32_t stage, float roll) { return Bushes::ticks(stage, roll); }

// ---- what can grow where ---------------------------------------------------------------------------------------------------------------

int32_t sbg_block_is_soil(sbg_content* content, int32_t block) {
    return abi::guard(SBG_ERROR, [&] { return is_soil(content_of(content), block) ? 1 : 0; });
}
int32_t sbg_block_is_sapling(sbg_content* content, int32_t block) {
    return abi::guard(SBG_ERROR, [&] { return is_sapling(content_of(content), block) ? 1 : 0; });
}
int32_t sbg_block_is_washed_away(sbg_content* content, int32_t block) {
    return abi::guard(SBG_ERROR, [&] { return washes_away(content_of(content), block) ? 1 : 0; });
}
int32_t sbg_block_roots_on(sbg_content* content, int32_t plant, int32_t below) {
    return abi::guard(SBG_ERROR, [&] { return plants::roots_on(content_of(content), plant, below) ? 1 : 0; });
}
int32_t sbg_world_can_root(const sbg_world* world, int32_t plant, int64_t x, int64_t y, int64_t z) {
    return abi::guard(SBG_ERROR, [&] { return plants::can_root(of(world), plant, {x, y, z}) ? 1 : 0; });
}
int32_t sbg_world_can_till(const sbg_world* world, int64_t x, int64_t y, int64_t z) {
    return abi::guard(SBG_ERROR, [&] { return farmland::can_till(of(world), {x, y, z}) ? 1 : 0; });
}
int32_t sbg_world_till(sbg_world* world, int64_t x, int64_t y, int64_t z) {
    return abi::guard(SBG_ERROR, [&] { return farmland::till(of(world), {x, y, z}) ? 1 : 0; });
}
int32_t sbg_world_can_sow(const sbg_world* world, int64_t x, int64_t y, int64_t z) {
    return abi::guard(SBG_ERROR, [&] { return farmland::can_sow(of(world), {x, y, z}) ? 1 : 0; });
}
