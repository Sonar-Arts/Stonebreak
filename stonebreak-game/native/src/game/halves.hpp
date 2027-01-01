// Two slabs or two walls in one cell. The cell's block is the low one and its state names the other by object id, whose number may differ between
// versions: "top=<id>" of slabs, "other=<id>" of walls. A slab alone in the upper half is "half=top", a wall alone has its facing.
#pragma once

#include "game/block_state.hpp"

#include <array>

namespace stonebreak::halves {

inline constexpr int32_t EMPTY = 0;

inline bool full(const sbg_half& h) { return h.low != EMPTY && h.high != EMPTY; }
inline bool empty(const sbg_half& h) { return h.low == EMPTY && h.high == EMPTY; }
inline int32_t nearest(const sbg_half& h, bool high) { return (high && h.high != EMPTY) || h.low == EMPTY ? h.high : h.low; }
inline bool same(const sbg_half& a, const sbg_half& b) { return a.axis == b.axis && a.low == b.low && a.high == b.high; }

bool fills_half(const Content& content, int32_t block);  // slabs and straight walls; a corner wall leaves no half
std::optional<sbg_half> of(const Content& content, int32_t block, TextView raw);
Text to_state(const Content& content, const sbg_half& h);
std::optional<sbg_half> filled(const Content& content, const sbg_half& h, int32_t block);
bool breaks_whole(const sbg_half& h);
sbg_half broken(const sbg_half& h, bool high);
std::array<float, 6> box(const sbg_half& h);
std::array<float, 6> break_box(const sbg_half& h, bool high);

struct Edit {
    sbg_half before;
    sbg_half after;
};
std::optional<Edit> parse_edit(const Content& content, std::string_view text);
std::string to_text(const Edit& e);

}  // namespace stonebreak::halves
