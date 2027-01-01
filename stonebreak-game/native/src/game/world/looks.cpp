#include "game/world/looks.hpp"

#include "game/error.hpp"
#include "game/world/world.hpp"

#include "cenda/voxel_world.h"

#include <algorithm>

namespace stonebreak {

// A stalagmite or a cactus would darken its own stack and the ground it stands on, and each block of a wall the face of the one below it.
bool stops_sky(const Content& content, int32_t block) {
    const BlockNumbers& n = content.blocks;
    const sbg_block* b = content.block(block);
    return b != nullptr && block != n.AIR && block != n.WATER && b->transparent == 0 && block != n.LIMESTONE_STALAGMITE && block != n.CACTUS &&
           (b->rules & SBG_WALL) == 0;
}

namespace {

int8_t at(const int8_t* all, const sbg_looks& looks, int32_t block, int8_t otherwise) { return all != nullptr && block < looks.count ? all[block] : otherwise; }

bool translucent(const sbg_block& b, bool clear_leaves) { return b.render_layer == SBG_LAYER_TRANSLUCENT && ((b.rules & SBG_LEAVES) == 0 || clear_leaves); }

uint32_t flags_of(const Content& content, const sbg_block& b, const sbg_looks& looks) {
    if (b.number == content.blocks.AIR || b.number == content.blocks.WATER) return 0;  // water is drawn from its layer
    const bool clear_leaves = looks.clear_leaves != 0;
    const bool see_through = (b.rules & SBG_LEAVES) != 0 ? clear_leaves : b.transparent != 0;
    const bool sky = stops_sky(content, b.number);
    const int8_t drawn = at(looks.cube, looks, b.number, -1);
    const bool cube = drawn < 0 ? (b.rules & SBG_UNIT_CUBE) != 0 : drawn != 0;
    uint32_t flags = sky ? CV_BLOCK_SKY_OPAQUE : 0;
    // A see-through shape (plants, torches, doors) hides no neighbour's face, whatever its model covers: without the flag a cell without a model
    // would count as full, and a grown bush would hide the ground under it.
    if (see_through) flags |= CV_BLOCK_TRANSPARENT | (translucent(b, clear_leaves) ? CV_BLOCK_TRANSLUCENT : 0);
    if (!cube) return flags | CV_BLOCK_HOST_GEOMETRY | (sky ? CV_BLOCK_OPAQUE : 0);
    flags |= CV_BLOCK_CUBE;
    if (!see_through) flags |= CV_BLOCK_OPAQUE | CV_BLOCK_VIS_OPAQUE | (at(looks.relief, looks, b.number, 0) > 0 ? CV_BLOCK_DETAIL : 0);
    return flags;
}

void check(int32_t result, const char* what) {
    if (result < 0) throw Error(std::string(what) + ": " + cv_last_error());
}

}  // namespace

std::vector<uint16_t> block_flags(const Content& content, const sbg_looks& looks) {
    int32_t most = 0;
    for (const sbg_block& b : content.block_table().rows) most = std::max(most, b.number);
    std::vector<uint16_t> out(static_cast<size_t>(most) + 1);
    for (const sbg_block& b : content.block_table().rows) out[static_cast<size_t>(b.number)] = static_cast<uint16_t>(flags_of(content, b, looks));
    return out;
}

void define_voxels(const Content& content, cv_world* voxels, const sbg_looks& looks) {
    for (const int32_t layer : {SBG_LAYER_WATER, SBG_LAYER_STATE, SBG_LAYER_SNOW}) {
        check(cv_layer_define(voxels, layer, CV_LAYER_SAVED | CV_LAYER_NETWORK | CV_LAYER_MESHED), "cv_layer_define");
    }
    const std::vector<uint16_t> flags = block_flags(content, looks);
    check(cv_block_table_set(voxels, flags.data(), static_cast<int32_t>(flags.size())), "cv_block_table_set");
    const BlockNumbers& n = content.blocks;
    cv_fluid_desc water{SBG_LAYER_WATER, static_cast<uint16_t>(n.WATER), 0, {}};
    for (int32_t level = 0; level < 8; level++) water.surface_by_level[level] = water_height(level);
    check(cv_fluid_set(voxels, &water), "cv_fluid_set");

    constexpr uint8_t kTop = 1, kAll = 0x3F;
    const auto unseen = [&](int32_t block, uint8_t faces, const std::vector<uint16_t>& beside) {
        check(cv_face_rule_add(voxels, static_cast<uint16_t>(block), -1, 0, faces, CV_FACE_RULE_CULL_WHEN_NEIGHBOUR_IN, beside.data(),
                               static_cast<int32_t>(beside.size())),
              "cv_face_rule_add");
    };
    const auto one = [](int32_t block) { return std::vector{static_cast<uint16_t>(block)}; };
    check(cv_face_rules_clear(voxels, -1), "cv_face_rules_clear");
    std::vector<uint16_t> leaves;
    for (const sbg_block& b : content.block_table().rows) {
        if ((b.rules & SBG_LEAVES) != 0) leaves.push_back(static_cast<uint16_t>(b.number));
        if (b.number != n.WATER && b.number != n.AIR && translucent(b, looks.clear_leaves != 0)) unseen(b.number, kTop, one(n.SNOW));
    }
    unseen(n.CACTUS, kTop, one(n.CACTUS));
    unseen(n.WATER, kAll, {static_cast<uint16_t>(n.SEAWEED), static_cast<uint16_t>(n.KELP)});  // they stand in it
    // Foliage is one mass. The mesher only drops a face towards a block's own kind, so two kinds side by side would both draw the plane between them.
    for (const uint16_t block : leaves) {
        std::vector<uint16_t> others;
        std::ranges::copy_if(leaves, std::back_inserter(others), [&](uint16_t o) { return o != block; });
        if (!others.empty()) unseen(block, kAll, others);
    }
}

}  // namespace stonebreak
