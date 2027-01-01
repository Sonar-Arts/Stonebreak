// The space blocks take, worked out from their models and files when somebody asks for the first time. After a hot reload it is worked out anew;
// what was handed out before stays as it was.
#pragma once

#include "game/block_state.hpp"
#include "game/cells.hpp"

#include <array>
#include <functional>
#include <map>
#include <memory>
#include <mutex>
#include <span>
#include <string>
#include <string_view>
#include <vector>

namespace stonebreak {

using Box = std::array<float, 6>;

// A shape that depends on the neighbours. The table is written in the model's own frame; in a turned cell its sides and boxes turn too.
class NeighbourShape {
public:
    static constexpr int32_t MOST_ATOMS = 12;  // 4096 masks

    // has_tag: whether a block has the tag. Throws Error for a table that asks more than MOST_ATOMS things.
    NeighbourShape(int32_t block, std::span<const sbg_part> parts, const std::vector<int32_t>& all_blocks,
                   const std::function<bool(int32_t block, std::string_view tag)>& has_tag);
    NeighbourShape(const NeighbourShape&) = delete;
    NeighbourShape& operator=(const NeighbourShape&) = delete;

    const sbg_shape& plain() const { return plain_; }
    // neighbours: the block at each atom's place, negative for none.
    int32_t mask(const int32_t* neighbours, const std::function<bool(int32_t block)>& full_cube) const;
    std::array<int32_t, 3> place(int32_t atom, int32_t turns) const;
    const std::vector<Box>& boxes(int32_t mask, int32_t turns) const;

private:
    struct Atom {
        int32_t side;
        int32_t test;
        std::string tag;
        std::vector<int32_t> blocks;
    };
    std::vector<Atom> atoms_;
    std::vector<sbg_atom> plain_atoms_;
    std::vector<int32_t> care_;
    std::vector<int32_t> want_;
    std::vector<std::vector<Box>> boxes_[4];  // by turns, by mask
    sbg_shape plain_{};
};

// Triangle bounds cut into flat slices, one box each, equal neighbours joined: the tiers of a stepped model.
std::vector<Box> slices(const std::vector<Box>& triangles);

class Shapes {
public:
    explicit Shapes(const Content& content) : content_(content) {}

    // Upward faces of a stair's, slab's or wall's model; one plate over the whole cell when there is no model.
    const std::vector<mbs_step>& steps(int32_t block);
    float step_height(int32_t block, int32_t facing, float min_x, float min_z, float max_x, float max_z);
    std::vector<Box> step_boxes(int32_t block, int32_t facing);

    const NeighbourShape* neighbour_shape(int32_t block);  // null: it has none
    int32_t mask(const NeighbourShape& shape, const int32_t* neighbours) const;

    const std::vector<Box>& stalagmite(const sbg_stalagmite& s);
    Box settled(int32_t block, std::string_view state);

    float height(const Cells& cells, int64_t x, int64_t y, int64_t z, double min_x, double min_z, double max_x, double max_z);

private:
    struct Made {
        int32_t generation = 0;
        std::map<int32_t, std::vector<mbs_step>> steps;
        std::map<int32_t, std::unique_ptr<const NeighbourShape>> shapes;
        std::map<int32_t, std::vector<Box>> stalagmite_models;  // by size
        std::map<std::string, std::vector<Box>> stalagmites;    // by state
        std::map<std::pair<int32_t, std::string>, Box> settled;
    };
    // The caller holds the lock.
    Made& made();
    const std::vector<Box>& stalagmite_model(Made& in, int32_t size);

    const Content& content_;
    std::recursive_mutex mutex_;
    std::vector<std::unique_ptr<Made>> made_;  // the last one counts
};

// The highest box over a rectangle of the cell, 0 when there is none; touching is not enough.
float top_of(std::span<const Box> boxes, float min_x, float min_z, float max_x, float max_z);
float snow_height(int32_t layers);

}  // namespace stonebreak
