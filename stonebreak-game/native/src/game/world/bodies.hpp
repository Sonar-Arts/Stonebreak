// What the blocks are to the physics: each cell's shape and fluid, for the engine's cache (cp_world), which asks when it needs a brick.
#pragma once

#include "game/handle.hpp"
#include "game/world/world.hpp"

#include <array>
#include <cstdint>
#include <map>
#include <tuple>
#include <unordered_map>
#include <vector>

namespace stonebreak {

class Bodies {
public:
    Bodies(sbg_content& content, const World* world) : content_(content.content), shapes_(content.shapes), world_(world) {}

    void bind(cp_world* physics) { physics_ = physics; }
    // From the world: false when a cell of the box is not known.
    bool fill(const Pos& from, int32_t sx, int32_t sy, int32_t sz, uint16_t* shapes, uint16_t* fluids);
    // From somebody's cells, all of which are known.
    void fill(const Cells& cells, const Pos& from, int32_t sx, int32_t sy, int32_t sz, uint16_t* shapes, uint16_t* fluids);

private:
    void cell(const Cells& cells, const Pos& p, int32_t block, uint16_t& shape, uint16_t& fluid);
    int32_t shape_of(const Cells& cells, const Pos& p, int32_t block);
    int32_t plain(int32_t block);
    int32_t stalagmite(const Cells& cells, const Pos& p);
    int32_t shape(const std::vector<Box>& boxes, uint32_t category, uint32_t flags);
    int32_t water(const Cells& cells, const Pos& p, int32_t level);

    const Content& content_;
    Shapes& shapes_;
    const World* world_;
    cp_world* physics_ = nullptr;
    std::vector<uint16_t> ids_;

    // What was defined in the cp_world. Ids are never given back: a cell of the cache may still have one.
    std::map<std::tuple<std::vector<Box>, uint32_t, uint32_t>, int32_t> shape_ids_;
    std::map<std::array<float, 4>, int32_t> fluid_ids_;
    std::unordered_map<int32_t, int32_t> plain_;  // by block, for those that are the same everywhere
    int32_t plain_of_ = -1;                       // the content's generation they are from
};

}  // namespace stonebreak

struct sbg_bodies : stonebreak::Bodies {
    using Bodies::Bodies;
};
