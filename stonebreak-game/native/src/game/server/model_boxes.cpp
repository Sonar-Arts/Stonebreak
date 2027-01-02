#include "game/server/model_boxes.hpp"

#include "game/block_state.hpp"
#include "game/java.hpp"
#include "game/player/player.hpp"

#include <algorithm>
#include <utility>

namespace stonebreak::server {

namespace {

constexpr int32_t kAllEvery = 32;
constexpr float kMiddle = 0.5f;  // where in its cell the origin of a plain block's model is

TextView view(const Text& t) { return t ? TextView(*t) : std::nullopt; }

// A box turned by quarters about +y.
Box turned(const Box& m, int32_t quarters) {
    const int32_t t = java::floor_mod(quarters, 4);
    if (t == 0) return m;
    const auto turn = [t](float x, float z) -> std::pair<float, float> {
        switch (t) {
            case 1: return {z, -x};
            case 2: return {-x, -z};
            default: return {-z, x};
        }
    };
    const auto [ax, az] = turn(m[0], m[2]);
    const auto [bx, bz] = turn(m[3], m[5]);
    return {std::min(ax, bx), m[1], std::min(az, bz), std::max(ax, bx), m[4], std::max(az, bz)};
}

}  // namespace

void ModelBoxes::block(const Pos& p, int32_t before, int32_t now) {
    if (moves(now)) {
        positions_.insert(p);
    } else if (moves(before)) {
        positions_.erase(p);
    } else {
        return;
    }
    changed_ = true;
}

void ModelBoxes::state(const Pos& p) {
    if (positions_.contains(p)) changed_ = true;
}

// Every one of them wrote a state when it was placed.
void ModelBoxes::installed(const CubePos& c) {
    if (const World::CubeRef cube = world_.cube(c)) {
        world_.each_state(*cube, [&](const Pos& p, const std::string&) {
            if (moves(world_.block(p))) positions_.insert(p);
        });
    }
    changed_ = true;
}

void ModelBoxes::gone(const CubePos& c) {
    std::erase_if(positions_, [&](const Pos& p) { return p.cube() == c; });
    changed_ = true;
}

Box ModelBoxes::box(const Pos& p, int32_t block, const Text& raw) const {
    const Content& content = world_.content();
    const auto x = static_cast<int32_t>(p.x), y = static_cast<int32_t>(p.y), z = static_cast<int32_t>(p.z);
    const TextView own = state::payload(view(raw));
    Box out{};
    if (block == content.blocks.OAK_DOOR || (own && own->starts_with("door:"))) {
        const sbg_door d = door::parse(own);
        const Box model = shapes_.settled(block, d.open != 0 ? "Open" : "Closed");
        door::box(d, model.data(), x, y, z, out.data());
        return out;
    }
    if (block == content.blocks.TORCH_PLACED) {
        torch::box(torch::parse(own), x, y, z, out.data());  // the model is too thin to aim at
        return out;
    }
    const Text shown = state::shown(content, block, view(raw));
    const Box m = turned(shapes_.settled(block, shown ? std::string_view(*shown) : std::string_view()), raw ? state::quarter_turns(content, block, view(raw)) : 0);
    const float at[3] = {static_cast<float>(x) + kMiddle, static_cast<float>(y) + kMiddle, static_cast<float>(z) + kMiddle};
    for (size_t i = 0; i < 6; ++i) out[i] = at[i % 3] + m[i];
    return out;
}

void ModelBoxes::sync(cp_world* physics) {
    if (physics == nullptr) return;
    const bool all = ++since_all_ >= kAllEvery;
    if (!changed_ && !all) return;
    changed_ = false;
    since_all_ = 0;
    for (const Pos& p : positions_) {
        const int32_t block = world_.block(p);
        if (!moves(block)) continue;
        Text raw = world_.state(p);  // with its facing and its animation, which move the box too
        const auto known = boxes_.find(p);
        if (known != boxes_.end() && known->second.block == block && known->second.state == raw) continue;
        const Box b = box(p, block, raw);
        const cp_aabb where = {b[0], b[1], b[2], b[3], b[4], b[5]};
        // Who can walk through it only aims at it.
        const uint32_t what = block == world_.blocks().TORCH_PLACED || !world_.solid(block) ? SBG_BODY_MODEL : SBG_BODY_PANEL;
        if (known == boxes_.end()) {
            const uint64_t owner = player::owner_of(static_cast<int32_t>(p.x), static_cast<int32_t>(p.y), static_cast<int32_t>(p.z));
            boxes_.emplace(p, Known{cp_box_add(physics, &where, what, 0, owner), block, std::move(raw)});
        } else {
            cp_box_set(physics, known->second.id, &where, what, 0);
            known->second.block = block;
            known->second.state = std::move(raw);
        }
    }
    std::erase_if(boxes_, [&](const auto& known) {
        if (positions_.contains(known.first) && moves(world_.block(known.first))) return false;
        cp_box_remove(physics, known.second.id);
        return true;
    });
}

}  // namespace stonebreak::server
