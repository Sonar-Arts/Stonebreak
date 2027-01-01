#include "game/world/bodies.hpp"

#include "game/halves.hpp"
#include "game/world_rules.hpp"

#include <algorithm>
#include <cmath>
#include <cstdlib>

namespace stonebreak {

namespace {

constexpr uint16_t kUnknown = 0xFFFF;  // no block has it
constexpr Box kCell = {0, 0, 0, 1, 1, 1};

TextView view(const Text& t) { return t ? TextView(*t) : std::nullopt; }

// The current of one cell on a body in it: towards lower water, and towards where there is none, or straight down.
std::array<float, 3> current(const Cells& cells, const Pos& p, int32_t level) {
    constexpr float kAlong = 2.5f, kDown = 5.0f;
    if (level == SBG_WATER_FALLING) return {0, -kDown, 0};
    float x = 0, z = 0;
    constexpr int32_t kAround[4][2] = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
    for (const auto& d : kAround) {
        int32_t beside = cells.water(p.x + d[0], p.y, p.z + d[1]);
        if (beside == SBG_WATER_SOURCE) continue;
        beside = beside < 0 ? SBG_WATER_LAST + 1 : beside == SBG_WATER_FALLING ? 0 : beside;  // lower than any water; as high as a source
        if (const int32_t down = beside - level; down > 0) {
            x += static_cast<float>(d[0] * down);
            z += static_cast<float>(d[1] * down);
        }
    }
    const float length = x * x + z * z;
    if (length > 0) {
        const float scale = 1.0f / static_cast<float>(std::sqrt(static_cast<double>(length)));
        x *= scale;
        z *= scale;
    }
    const float strength = static_cast<float>(SBG_WATER_LAST - level + 1) / static_cast<float>(SBG_WATER_LAST + 1);
    return {x * kAlong * strength, 0, z * kAlong * strength};
}

}  // namespace

bool Bodies::fill(const Pos& from, int32_t sx, int32_t sy, int32_t sz, uint16_t* shapes, uint16_t* fluids) {
    if (world_ == nullptr || world_->closed()) return false;
    ids_.resize(static_cast<size_t>(sx) * static_cast<size_t>(sy) * static_cast<size_t>(sz));
    if (cv_read_box(world_->voxels(), from.x, from.y, from.z, sx, sy, sz, ids_.data(), kUnknown) != 0) return false;
    const Cells cells(world_->cells());
    size_t i = 0;
    for (int32_t dy = 0; dy < sy; dy++) {
        for (int32_t dz = 0; dz < sz; dz++) {
            for (int32_t dx = 0; dx < sx; dx++, i++) cell(cells, from.moved(dx, dy, dz), ids_[i], shapes[i], fluids[i]);
        }
    }
    return true;
}

void Bodies::fill(const Cells& cells, const Pos& from, int32_t sx, int32_t sy, int32_t sz, uint16_t* shapes, uint16_t* fluids) {
    size_t i = 0;
    for (int32_t dy = 0; dy < sy; dy++) {
        for (int32_t dz = 0; dz < sz; dz++) {
            for (int32_t dx = 0; dx < sx; dx++, i++) {
                const Pos p = from.moved(dx, dy, dz);
                cell(cells, p, std::max(content_.blocks.AIR, cells.block(p.x, p.y, p.z)), shapes[i], fluids[i]);
            }
        }
    }
}

void Bodies::cell(const Cells& cells, const Pos& p, int32_t block, uint16_t& shape, uint16_t& fluid) {
    shape = 0;
    fluid = 0;
    if (block == content_.blocks.AIR) return;
    if (block == content_.blocks.WATER) {
        fluid = static_cast<uint16_t>(water(cells, p, std::max(0, cells.water(p.x, p.y, p.z))));
        return;
    }
    if ((content_.rules(block) & SBG_GROWS_IN_WATER) != 0) fluid = static_cast<uint16_t>(water(cells, p, SBG_WATER_SOURCE));
    if (content_.block(block) != nullptr) shape = static_cast<uint16_t>(shape_of(cells, p, block));
}

int32_t Bodies::shape_of(const Cells& cells, const Pos& p, int32_t block) {
    const uint32_t rules = content_.rules(block);
    const BlockNumbers& n = content_.blocks;
    if ((rules & SBG_HAS_CLIPS) != 0) {
        const float h = content_.block(block)->height;
        return h > 0 ? shape({{0, 0, 0, 1, h, 1}}, SBG_BODY_DOOR_CELL, 0) : 0;
    }
    if (block == n.SNOW) {
        const float h = cells.snow(p.x, p.y, p.z);
        // A body steps onto a drift, but a full one is a wall like any block.
        return h > 0 ? shape({{0, 0, 0, 1, std::min(h, 1.0f), 1}}, SBG_BODY_SOLID | SBG_BODY_PICK, h < 1 ? CP_SHAPE_PARTIAL : 0)
                     : shape({kCell}, SBG_BODY_PICK | SBG_BODY_SHOT, 0);
    }
    if ((rules & (SBG_STAIRS | SBG_SLAB | SBG_WALL)) != 0) {
        const Text raw = cells.state(p.x, p.y, p.z);
        if (halves::fills_half(content_, block)) return shape({halves::box(*halves::of(content_, block, view(raw)))}, SBG_BODY_SOLID | SBG_BODY_PICK, 0);
        // Not partial: each tread is an ordinary half step above the one before, and the back of a stair is a wall. Partial would let a body walk from
        // one slab onto a slab a whole block higher.
        return shape(shapes_.step_boxes(block, std::max(0, state::facing(view(raw)))), SBG_BODY_SOLID | SBG_BODY_PICK, 0);
    }
    if (block == n.LIMESTONE_STALAGMITE) return stalagmite(cells, p);
    // A block that its neighbours shape (a vulture's nest) stops bodies as it stands. The spiked wall, which also turns, is a full cell.
    if (const NeighbourShape* s = state::turns(content_, block) ? nullptr : shapes_.neighbour_shape(block); s != nullptr && s->plain().has_boxes != 0) {
        std::array<int32_t, NeighbourShape::MOST_ATOMS> beside{};
        for (int32_t a = 0; a < s->plain().atom_count; a++) {
            const auto at = s->place(a, 0);
            beside[static_cast<size_t>(a)] = cells.block(p.x + at[0], p.y + at[1], p.z + at[2]);
        }
        const std::vector<Box>& boxes = s->boxes(shapes_.mask(*s, beside.data()), 0);
        return boxes.empty() ? shape({kCell}, SBG_BODY_PICK | SBG_BODY_SHOT, 0) : shape(boxes, SBG_BODY_SOLID | SBG_BODY_PICK, 0);
    }
    return plain(block);
}

int32_t Bodies::plain(int32_t block) {
    if (const int32_t now = content_.generation(); now != plain_of_) {
        plain_.clear();
        plain_of_ = now;
    }
    if (const auto known = plain_.find(block); known != plain_.end()) return known->second;
    const uint32_t rules = content_.rules(block);
    const float h = content_.block(block)->height;
    const uint32_t tree = (rules & SBG_LEAVES) != 0 ? uint32_t{SBG_BODY_LEAVES} : (rules & SBG_LOG) != 0 ? uint32_t{SBG_BODY_LOG} : 0U;
    const uint32_t shot = (rules & SBG_PASSES_SHOTS) != 0 ? 0U : uint32_t{SBG_BODY_SHOT};
    // Tilled dirt is a little low but a wall all the same: partial would let a body walk up it.
    const int32_t id = h > 0 ? shape({{0, 0, 0, 1, std::min(h, 1.0f), 1}}, SBG_BODY_SOLID | SBG_BODY_PICK | tree,
                                     h < 1 && block != content_.blocks.TILLED_DIRT ? CP_SHAPE_PARTIAL : 0)
                             : shape({kCell}, SBG_BODY_PICK | shot | tree, 0);
    plain_.emplace(block, id);
    return id;
}

// The tiers of its model in this cell, so that a body walks round the spire it sees.
int32_t Bodies::stalagmite(const Cells& cells, const Pos& p) {
    const auto x = static_cast<int32_t>(p.x), y = static_cast<int32_t>(p.y), z = static_cast<int32_t>(p.z);
    const int32_t at = Stalagmites(content_, cells, std::numeric_limits<int32_t>::min(), std::numeric_limits<int32_t>::max()).anchor(x, y, z);
    std::vector<Box> in;
    if (at != Stalagmites::NO_ANCHOR) {
        const Text raw = cells.state(x, at, z);
        const float middle[3] = {static_cast<float>(x) + 0.5f, static_cast<float>(at) + 0.5f, static_cast<float>(z) + 0.5f};
        const float low[3] = {static_cast<float>(x), static_cast<float>(y), static_cast<float>(z)};
        for (const Box& b : shapes_.stalagmite(stalagmite::parse(state::payload(view(raw))))) {
            Box cut{};
            bool any = true;
            for (size_t i = 0; i < 3; i++) {
                cut[i] = std::max(middle[i] + b[i] - low[i], 0.0f);
                cut[i + 3] = std::min(middle[i] + b[i + 3] - low[i], 1.0f);
                any = any && cut[i + 3] > cut[i];
            }
            if (any) in.push_back(cut);
        }
    }
    if (in.empty()) return shape({kCell}, SBG_BODY_PICK | SBG_BODY_SHOT, 0);  // a part without its anchor can still be aimed at
    if (in.size() > CP_SHAPE_MAX_BOXES) in.resize(CP_SHAPE_MAX_BOXES);
    return shape(in, SBG_BODY_SOLID | SBG_BODY_PICK, 0);
}

int32_t Bodies::shape(const std::vector<Box>& boxes, uint32_t category, uint32_t flags) {
    const auto [it, fresh] = shape_ids_.try_emplace({boxes, category, flags}, static_cast<int32_t>(shape_ids_.size()) + 1);
    if (!fresh) return it->second;
    if (it->second >= CP_MAX_SHAPES) {
        log::warn("Physics shape table full; treating a new shape as empty");
        shape_ids_.erase(it);
        return 0;
    }
    std::vector<cp_box> plain;
    for (const Box& b : boxes) plain.push_back({b[0], b[1], b[2], b[3], b[4], b[5]});
    if (physics_ != nullptr) cp_shape_define(physics_, it->second, plain.data(), static_cast<int32_t>(plain.size()), category, flags);
    return it->second;
}

int32_t Bodies::water(const Cells& cells, const Pos& p, int32_t level) {
    const std::array<float, 3> flow = current(cells, p, level);
    const float surface = water_height(level);
    const auto [it, fresh] = fluid_ids_.try_emplace({surface, flow[0], flow[1], flow[2]}, static_cast<int32_t>(fluid_ids_.size()) + 1);
    if (!fresh) return it->second;
    if (it->second >= CP_MAX_FLUIDS) {
        log::warn("Physics fluid table full; reusing fluid 1");
        fluid_ids_.erase(it);
        return 1;
    }
    const cp_fluid fluid{surface, flow[0], flow[1], flow[2], SBG_FLUID_WATER, 0};
    if (physics_ != nullptr) cp_fluid_define(physics_, it->second, &fluid);
    return it->second;
}

}  // namespace stonebreak
