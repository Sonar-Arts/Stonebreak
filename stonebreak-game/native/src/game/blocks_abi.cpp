// stonebreak/blocks.h
#include "game/abi.hpp"
#include "game/block_state.hpp"
#include "game/drops.hpp"
#include "game/halves.hpp"
#include "game/handle.hpp"
#include "game/world_rules.hpp"

#include <algorithm>

using namespace stonebreak;
using abi::give;
using abi::guard;
using abi::maybe;

namespace {

const Content& of(sbg_content* c) { return abi::need(c, "content").content; }
Shapes& shapes(sbg_content* c) { return abi::need(c, "content").shapes; }

template <class Made>
int32_t text(char* out, int32_t cap, const Made& make) {
    return guard(SBG_ERROR, [&] {
        const auto made = make();
        if constexpr (std::is_same_v<std::decay_t<decltype(made)>, TextView>) {
            return made ? give(*made, out, cap) : SBG_NONE;
        } else if constexpr (std::is_same_v<std::decay_t<decltype(made)>, std::string>) {
            return give(std::string_view(made), out, cap);
        } else {
            return give(made, out, cap);
        }
    });
}

template <class To, class Made>
void write(To* out, To otherwise, const Made& make) {
    if (out == nullptr) return;
    *out = otherwise;
    guard(SBG_ERROR, [&] {
        *out = make();
        return SBG_OK;
    });
}

template <class To, class Made>
int32_t write_maybe(To* out, const Made& make) {
    return guard(SBG_ERROR, [&] {
        const std::optional<To> made = make();
        if (made && out != nullptr) *out = *made;
        return made ? 1 : 0;
    });
}

int32_t rolled(const std::vector<sbg_rolled>& from, sbg_rolled* out, int32_t cap) {
    std::copy_n(from.begin(), std::min(from.size(), static_cast<size_t>(std::max(0, cap))), out);
    return static_cast<int32_t>(from.size());
}

template <class Do>
int32_t in_world(sbg_content* content, const sbg_stalagmite_world* world, const Do& act) {
    return guard(SBG_ERROR, [&] {
        const sbg_stalagmite_world& w = abi::need(world, "world");
        const Cells cells(w.cells);
        return act(Stalagmites(of(content), cells, w.min_y, w.max_y));
    });
}

const float* plain(const std::vector<Box>& boxes) { return boxes.empty() ? nullptr : boxes.front().data(); }

}  // namespace

// ---- any cell ----------------------------------------------------------------------------------------------------------------------

int32_t sbg_state_payload(const char* raw, char* out, int32_t cap) { return text(out, cap, [&] { return state::payload(maybe(raw)); }); }
int32_t sbg_state_meta(const char* raw, char* out, int32_t cap) { return text(out, cap, [&] { return state::meta(maybe(raw)); }); }
int32_t sbg_state_whole(const char* raw, char* out, int32_t cap) { return text(out, cap, [&] { return state::whole(maybe(raw)); }); }
int32_t sbg_state_compose(const char* payload, const char* meta, char* out, int32_t cap) {
    return text(out, cap, [&] { return state::compose(maybe(payload), maybe(meta)); });
}
int32_t sbg_state_get(const char* raw, const char* key, char* out, int32_t cap) { return text(out, cap, [&] { return state::get(maybe(raw), abi::view(key)); }); }
int32_t sbg_state_with(const char* raw, const char* key, const char* value, char* out, int32_t cap) {
    return text(out, cap, [&] { return state::with(maybe(raw), abi::view(key), maybe(value)); });
}
int32_t sbg_state_facing(const char* raw) {
    return guard(SBG_ERROR, [&] { return state::facing(maybe(raw)); });
}
int32_t sbg_state_with_facing(const char* raw, int32_t facing, char* out, int32_t cap) {
    return text(out, cap, [&] { return state::with_facing(maybe(raw), facing); });
}
int32_t sbg_state_storable(const char* value) { return value != nullptr && state::storable(value) ? 1 : 0; }
int32_t sbg_state_mesh_key(const char* raw, char* out, int32_t cap) { return text(out, cap, [&] { return state::mesh_key(maybe(raw)); }); }
int32_t sbg_state_facing_key(const char* variant, int32_t facing, char* out, int32_t cap) {
    return text(out, cap, [&] { return state::facing_key(maybe(variant), facing); });
}

int32_t sbg_block_turns(sbg_content* content, int32_t block, const char* raw) {
    return guard(SBG_ERROR, [&] { return state::quarter_turns(of(content), block, maybe(raw)); });
}
int32_t sbg_block_facing_state(sbg_content* content, int32_t block, int32_t facing, char* out, int32_t cap) {
    return text(out, cap, [&] { return state::facing_state(of(content), block, facing); });
}
int32_t sbg_block_turns_of_key(sbg_content* content, int32_t block, const char* key) {
    return guard(SBG_ERROR, [&] { return state::turns_of_key(of(content), block, maybe(key)); });
}
int32_t sbg_block_placed_facing(sbg_content* content, int32_t block, float look_x, float look_z) {
    return guard(SBG_ERROR, [&] { return state::placed_facing(of(content), block, look_x, look_z); });
}
int32_t sbg_block_shown_state(sbg_content* content, int32_t block, const char* raw, char* out, int32_t cap) {
    return text(out, cap, [&] { return state::shown(of(content), block, maybe(raw)); });
}

// ---- doors, torches, the spiked wall -----------------------------------------------------------------------------------------------

void sbg_door_parse(const char* payload, sbg_door* out) {
    write(out, {0, facing::NORTH}, [&] { return door::parse(maybe(payload)); });
}
int32_t sbg_door_state(const sbg_door* door, char* out, int32_t cap) { return text(out, cap, [&] { return door::to_state(abi::need(door, "door")); }); }
void sbg_door_placed(double placer_x, double placer_z, int32_t x, int32_t z, sbg_door* out) {
    if (out != nullptr) *out = door::placed(placer_x, placer_z, x, z);
}
void sbg_door_anchor(const sbg_door* door, float out[2]) {
    if (door == nullptr || out == nullptr) return;
    const facing::Point at = door::anchor(*door);
    out[0] = at.x;
    out[1] = at.z;
}
void sbg_door_box(const sbg_door* door, const float model[6], int32_t x, int32_t y, int32_t z, float out[6]) {
    if (door != nullptr && model != nullptr && out != nullptr) door::box(*door, model, x, y, z, out);
}

void sbg_torch_parse(const char* payload, sbg_torch* out) {
    write(out, torch::make(false, facing::NORTH), [&] { return torch::parse(maybe(payload)); });
}
int32_t sbg_torch_state(const sbg_torch* torch, char* out, int32_t cap) { return text(out, cap, [&] { return torch::to_state(abi::need(torch, "torch")); }); }
void sbg_torch_make(int32_t side, int32_t facing, sbg_torch* out) {
    if (out != nullptr) *out = torch::make(side != 0, facing);
}
int32_t sbg_torch_on(int32_t nx, int32_t ny, int32_t nz, sbg_torch* out) {
    return write_maybe(out, [&] { return torch::on(nx, ny, nz); });
}
void sbg_torch_box(const sbg_torch* torch, int32_t x, int32_t y, int32_t z, float out[6]) {
    if (torch != nullptr && out != nullptr) torch::box(*torch, x, y, z, out);
}
void sbg_torch_ember(const sbg_torch* torch, int64_t x, int64_t y, int64_t z, double out[3]) {
    if (torch != nullptr && out != nullptr) torch::ember(*torch, x, y, z, out);
}

int32_t sbg_palisade_facing(const char* payload) {
    return guard(facing::NORTH, [&] { return palisade::facing_of(maybe(payload)); });
}
int32_t sbg_palisade_state(int32_t facing, char* out, int32_t cap) { return text(out, cap, [&] { return palisade::to_state(facing); }); }
int32_t sbg_palisade_beside(float look_x, float look_z, const int32_t around[9]) {
    return guard(SBG_ERROR, [&] { return palisade::beside(look_x, look_z, &abi::need(around, "neighbours")); });
}
void sbg_palisade_lean(int32_t facing, int32_t ax, int32_t az, int32_t out[2]) {
    if (out != nullptr) palisade::lean(facing, ax, az, out);
}

// ---- plants and soil ----------------------------------------------------------------------------------------------------------------

int32_t sbg_wheat_stage(const char* payload) { return plants::wheat_stage(maybe(payload)); }
int32_t sbg_wheat_state(int32_t stage, char* out, int32_t cap) { return text(out, cap, [&] { return plants::wheat_state(stage); }); }
int32_t sbg_soil_moisture(const char* payload) { return plants::moisture(maybe(payload)); }
int32_t sbg_soil_state(int32_t moisture, char* out, int32_t cap) { return text(out, cap, [&] { return plants::soil_state(moisture); }); }
int32_t sbg_bush_parse(const char* payload, sbg_bush* out) {
    return write_maybe(out, [&] { return plants::bush(maybe(payload)); });
}
int32_t sbg_bush_stage_named(const char* name) { return plants::bush_stage_named(abi::view(name)); }
int32_t sbg_bush_state(const sbg_bush* bush, int32_t with_time, char* out, int32_t cap) {
    return text(out, cap, [&] { return plants::bush_state(abi::need(bush, "bush"), with_time != 0); });
}

// ---- halves -------------------------------------------------------------------------------------------------------------------------

int32_t sbg_half_of(sbg_content* content, int32_t block, const char* raw, sbg_half* out) {
    return write_maybe(out, [&] { return halves::of(of(content), block, maybe(raw)); });
}
int32_t sbg_half_state(sbg_content* content, const sbg_half* half, char* out, int32_t cap) {
    return text(out, cap, [&] { return halves::to_state(of(content), abi::need(half, "half")); });
}
int32_t sbg_half_filled(sbg_content* content, const sbg_half* half, int32_t block, sbg_half* out) {
    return write_maybe(out, [&] { return halves::filled(of(content), abi::need(half, "half"), block); });
}
void sbg_half_broken(const sbg_half* half, int32_t high, sbg_half* out) {
    if (half != nullptr && out != nullptr) *out = halves::broken(*half, high != 0);
}
void sbg_half_box(const sbg_half* half, float out[6]) {
    if (half != nullptr && out != nullptr) std::ranges::copy(halves::box(*half), out);
}
void sbg_half_break_box(const sbg_half* half, int32_t high, float out[6]) {
    if (half != nullptr && out != nullptr) std::ranges::copy(halves::break_box(*half, high != 0), out);
}
int32_t sbg_half_edit_parse(sbg_content* content, const char* edit, sbg_half* before, sbg_half* after) {
    return guard(SBG_ERROR, [&] {
        const auto made = halves::parse_edit(of(content), abi::view(edit));
        if (!made) return 0;
        abi::need(before, "half") = made->before;
        abi::need(after, "half") = made->after;
        return 1;
    });
}
int32_t sbg_half_edit_text(const sbg_half* before, const sbg_half* after, char* out, int32_t cap) {
    return text(out, cap, [&] { return halves::to_text({abi::need(before, "half"), abi::need(after, "half")}); });
}

// ---- rules over the world ------------------------------------------------------------------------------------------------------------

int32_t sbg_torch_supported(sbg_content* content, const sbg_cells* cells, int64_t x, int64_t y, int64_t z, const sbg_torch* torch) {
    return guard(SBG_ERROR, [&] { return torch::supported(of(content), Cells(cells), x, y, z, abi::need(torch, "torch")) ? 1 : 0; });
}
int32_t sbg_torch_holder(sbg_content* content, const sbg_cells* cells, int64_t x, int64_t y, int64_t z) {
    return guard(SBG_ERROR, [&] { return torch::holder(of(content), Cells(cells), x, y, z) ? 1 : 0; });
}
int32_t sbg_torch_loose(sbg_content* content, const sbg_cells* cells, int64_t x, int64_t y, int64_t z, int32_t gone, int64_t out[15]) {
    return guard(SBG_ERROR, [&] {
        const std::vector<Cell> found = torch::loose(of(content), Cells(cells), x, y, z, gone != 0);
        for (size_t i = 0; i < found.size(); i++) std::ranges::copy(found[i], out + i * 3);
        return static_cast<int32_t>(found.size());
    });
}

void sbg_stalagmite_parse(const char* payload, sbg_stalagmite* out) {
    write(out, {1, 0, facing::NORTH}, [&] { return stalagmite::parse(maybe(payload)); });
}
int32_t sbg_stalagmite_state(const sbg_stalagmite* s, char* out, int32_t cap) {
    return text(out, cap, [&] { return stalagmite::to_state(abi::need(s, "stalagmite")); });
}
int32_t sbg_stalagmite_anchor(sbg_content* content, const sbg_stalagmite_world* world, int32_t x, int32_t y, int32_t z) {
    return guard(Stalagmites::NO_ANCHOR, [&] {
        const sbg_stalagmite_world& w = abi::need(world, "world");
        const Cells cells(w.cells);
        return Stalagmites(of(content), cells, w.min_y, w.max_y).anchor(x, y, z);
    });
}
int32_t sbg_stalagmite_place(sbg_content* content, const sbg_stalagmite_world* world, int32_t x, int32_t y, int32_t z, const sbg_stalagmite* stalagmite) {
    return in_world(content, world, [&](const Stalagmites& s) {
        s.place(x, y, z, abi::need(stalagmite, "stalagmite"));
        return SBG_OK;
    });
}
int32_t sbg_stalagmite_can_grow(sbg_content* content, const sbg_stalagmite_world* world, int32_t x, int32_t y, int32_t z) {
    return in_world(content, world, [&](const Stalagmites& s) { return s.can_grow(x, y, z) ? 1 : 0; });
}
int32_t sbg_stalagmite_grow(sbg_content* content, const sbg_stalagmite_world* world, int32_t x, int32_t y, int32_t z, int32_t out[2]) {
    return in_world(content, world, [&](const Stalagmites& s) {
        const auto grown = s.grow(x, y, z);
        if (grown) std::ranges::copy(*grown, out);
        return grown ? 1 : 0;
    });
}
int32_t sbg_stalagmite_break(sbg_content* content, const sbg_stalagmite_world* world, int32_t x, int32_t y, int32_t z, int32_t was_one, int32_t* removed,
                             int32_t* fallen, int32_t cap, int32_t* fallen_count) {
    return in_world(content, world, [&](const Stalagmites& s) {
        const Stalagmites::Fallen f = s.after_break(x, y, z, was_one != 0);
        const auto most = static_cast<size_t>(std::max(0, cap));
        std::copy_n(f.removed.begin(), std::min(most, f.removed.size()), removed);
        std::copy_n(f.anchors.begin(), std::min(most, f.anchors.size()), fallen);
        abi::need(fallen_count, "count") = static_cast<int32_t>(f.anchors.size());
        return static_cast<int32_t>(f.removed.size());
    });
}
int32_t sbg_stalagmite_boxes(sbg_content* content, const sbg_stalagmite* s, const float** out) {
    return guard(SBG_ERROR, [&] {
        const std::vector<Box>& boxes = shapes(content).stalagmite(abi::need(s, "stalagmite"));
        abi::need(out, "result") = plain(boxes);
        return static_cast<int32_t>(boxes.size());
    });
}

// ---- shapes -------------------------------------------------------------------------------------------------------------------------

int32_t sbg_block_steps(sbg_content* content, int32_t block, const float** out) {
    return guard(SBG_ERROR, [&] {
        const std::vector<mbs_step>& steps = shapes(content).steps(block);
        static_assert(sizeof(mbs_step) == 5 * sizeof(float));
        abi::need(out, "result") = &steps.front().min_x;
        return static_cast<int32_t>(steps.size());
    });
}
float sbg_block_step_height(sbg_content* content, int32_t block, int32_t facing, float min_x, float min_z, float max_x, float max_z) {
    return guard(0.0f, [&] { return shapes(content).step_height(block, facing, min_x, min_z, max_x, max_z); });
}
int32_t sbg_block_step_boxes(sbg_content* content, int32_t block, int32_t facing, float* out, int32_t cap) {
    return guard(SBG_ERROR, [&] {
        const std::vector<Box> boxes = shapes(content).step_boxes(block, facing);
        for (size_t i = 0; i < std::min(boxes.size(), static_cast<size_t>(std::max(0, cap))); i++) std::ranges::copy(boxes[i], out + i * 6);
        return static_cast<int32_t>(boxes.size());
    });
}
int32_t sbg_block_settled_box(sbg_content* content, int32_t block, const char* state, float out[6]) {
    return guard(SBG_ERROR, [&] {
        std::ranges::copy(shapes(content).settled(block, abi::view(state)), &abi::need(out, "result"));
        return SBG_OK;
    });
}

namespace {

// A sbg_shape is the plain side of a NeighbourShape, which its content has.
const NeighbourShape& whole(sbg_content* content, const sbg_shape* shape) {
    const NeighbourShape* s = shapes(content).neighbour_shape(abi::need(shape, "shape").block);
    if (s == nullptr) throw Error("a shape of another content");
    return *s;
}

}  // namespace

const sbg_shape* sbg_block_shape(sbg_content* content, int32_t block) {
    return guard(nullptr, [&]() -> const sbg_shape* {
        const NeighbourShape* s = shapes(content).neighbour_shape(block);
        return s == nullptr ? nullptr : &s->plain();
    });
}
int32_t sbg_shape_mask(sbg_content* content, const sbg_shape* shape, const int32_t* neighbours) {
    return guard(SBG_ERROR, [&] { return shapes(content).mask(whole(content, shape), neighbours); });
}
int32_t sbg_shape_neighbours(sbg_content* content, const sbg_shape* shape, int32_t turns, int32_t* out) {
    return guard(SBG_ERROR, [&] {
        const NeighbourShape& s = whole(content, shape);
        for (int32_t a = 0; a < s.plain().atom_count; a++) std::ranges::copy(s.place(a, turns), out + a * 3);
        return s.plain().atom_count;
    });
}
int32_t sbg_shape_boxes(sbg_content* content, const sbg_shape* shape, int32_t mask, int32_t turns, const float** out) {
    return guard(SBG_ERROR, [&] {
        const std::vector<Box>& boxes = whole(content, shape).boxes(mask, turns);
        abi::need(out, "result") = plain(boxes);
        return static_cast<int32_t>(boxes.size());
    });
}
float sbg_cell_height(sbg_content* content, const sbg_cells* cells, int64_t x, int64_t y, int64_t z, double min_x, double min_z, double max_x, double max_z) {
    return guard(0.0f, [&] { return shapes(content).height(Cells(cells), x, y, z, min_x, min_z, max_x, max_z); });
}
float sbg_snow_height(int32_t layers) { return snow_height(layers); }

// ---- drops --------------------------------------------------------------------------------------------------------------------------

int32_t sbg_block_roll(sbg_content* content, int32_t block, int32_t tool, const sbg_random* random, sbg_rolled* out, int32_t cap) {
    return guard(SBG_ERROR, [&] {
        const auto got = drops::of_block(of(content), block, tool, abi::need(random, "dice"));
        return got ? rolled(*got, out, cap) : SBG_NONE;
    });
}
int32_t sbg_drops_roll(sbg_content* content, const sbg_drops* drops, const char* tool, const sbg_random* random, sbg_rolled* out, int32_t cap) {
    return guard(SBG_ERROR, [&] { return rolled(drops::roll(of(content), abi::need(drops, "drops"), maybe(tool), abi::need(random, "dice")), out, cap); });
}
int32_t sbg_block_drops(sbg_content* content, int32_t block, const char* raw, int32_t tool, int32_t layers, const sbg_random* random, sbg_rolled* out,
                        int32_t cap) {
    return guard(SBG_ERROR, [&] { return rolled(drops::of_broken(of(content), block, maybe(raw), tool, layers, abi::need(random, "dice")), out, cap); });
}
