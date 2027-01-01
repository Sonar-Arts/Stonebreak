// Rules that read the cells round a block: what holds a torch, and how stalagmites stand, grow and fall.
#pragma once

#include "game/block_state.hpp"
#include "game/cells.hpp"

#include <array>
#include <limits>
#include <vector>

namespace stonebreak {

using Cell = std::array<int64_t, 3>;

namespace torch {

bool holder(const Content& content, const Cells& cells, int64_t x, int64_t y, int64_t z);
bool supported(const Content& content, const Cells& cells, int64_t x, int64_t y, int64_t z, const sbg_torch& t);
std::vector<Cell> loose(const Content& content, const Cells& cells, int64_t x, int64_t y, int64_t z, bool gone);

}  // namespace torch

// A run of cells of one block. The anchor at the floor or the ceiling has the state; every other cell is a part that draws nothing but is there, so
// that nothing can be put inside. A part belongs to the nearest anchor in its direction, if that one's size reaches it: so a break is worked out
// from the world as it is afterwards.
class Stalagmites {
public:
    Stalagmites(const Content& content, const Cells& cells, int32_t min_y, int32_t max_y) : content_(content), cells_(cells), min_(min_y), max_(max_y) {}

    static constexpr int32_t NO_ANCHOR = std::numeric_limits<int32_t>::min();
    int32_t anchor(int32_t x, int32_t y, int32_t z) const;
    void place(int32_t x, int32_t y, int32_t z, const sbg_stalagmite& s) const;
    bool can_grow(int32_t x, int32_t y, int32_t z) const;
    // The new cell's y and the anchor's; nothing when it cannot.
    std::optional<std::array<int32_t, 2>> grow(int32_t x, int32_t y, int32_t z) const;
    struct Fallen {
        std::vector<int32_t> removed;
        std::vector<int32_t> anchors;  // of the whole ones that fell
    };
    Fallen after_break(int32_t x, int32_t y, int32_t z, bool was_one) const;

private:
    bool is_one(int32_t x, int32_t y, int32_t z) const;
    bool part(int32_t x, int32_t y, int32_t z, int32_t direction) const;
    bool anchor_at(int32_t x, int32_t y, int32_t z) const;
    sbg_stalagmite state_at(int32_t x, int32_t y, int32_t z) const;

    const Content& content_;
    const Cells& cells_;
    int32_t min_;
    int32_t max_;
};

}  // namespace stonebreak
