// The shapes of the trees that grow from saplings. The land's own trees are made by the generator (features.cpp of libstonebreak_worldgen),
// with the same rolls, so a grown sapling looks like one of them; tests on both sides hold the two to the same numbers.
#pragma once

#include "game/content.hpp"

#include <array>
#include <cstddef>
#include <cstdint>
#include <unordered_map>
#include <utility>
#include <vector>

namespace stonebreak::trees {

enum class Species : int32_t { OAK, ELM, PINE, CYPRESS, DRY_OAK };
inline constexpr int32_t SPECIES = 5;

// How much room a species takes at most.
struct Extent {
    int32_t height;  // one that could reach out of the top of the world is not made at all
    int32_t reach;   // from the trunk, to the sides
    int32_t wood;    // the tallest wood (the cypress': the shortest trunk): what has to be free above a sapling, itself included
};
constexpr Extent extent(Species s) {
    switch (s) {
        case Species::OAK: return {13, 3, 7};
        case Species::ELM: return {18, 4, 15};
        case Species::PINE: return {13, 2, 11};
        case Species::CYPRESS: return {28, 7, 11};
        case Species::DRY_OAK: return {13, 7, 8};
    }
    return {0, 0, 0};
}

// So many steps from a log, through leaves and logs side by side, a leaf holds on (world/leaves has the same number).
inline constexpr int32_t ANCHOR_REACH = 6;

struct Cell {
    int32_t x = 0;
    int32_t y = 0;
    int32_t z = 0;
    bool operator==(const Cell&) const = default;
};

// Side by side, in the order every search here goes.
inline constexpr std::array<Cell, 6> BESIDE{{{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}}};

// A tree in the making: cells in the order they were first written, a later block in the place of an earlier one.
class Shape {
public:
    struct Entry {
        Cell at;
        int32_t block;
    };

    void put(Cell at, int32_t block);
    void put_if_absent(Cell at, int32_t block);
    const int32_t* find(Cell at) const;
    bool has(int32_t block) const;
    const std::vector<Entry>& cells() const { return cells_; }

    // Everything but the leaves that no log would hold, which would fall on the next load: out(cell, block), in order. Returns how many leaves
    // were left out.
    template <class Out>
    int32_t flush_anchored(const Content& content, Out&& out) const {
        const std::vector<char> held = anchored(content);
        int32_t pruned = 0;
        for (size_t i = 0; i < cells_.size(); i++) {
            if (held[i] == 0 && (content.rules(cells_[i].block) & SBG_LEAVES) != 0) {
                pruned++;
                continue;
            }
            out(cells_[i].at, cells_[i].block);
        }
        return pruned;
    }

private:
    struct Hash {
        size_t operator()(const Cell& c) const;
    };

    std::vector<char> anchored(const Content& content) const;

    std::vector<Entry> cells_;
    std::unordered_map<Cell, size_t, Hash> index_;
};

// The tree that grows here: a place always has the same one. Its cells are from the trunk's base, in the order they are to be written; empty
// where it would reach out of the world.
Shape grow(const Content& content, Species species, int32_t x, int32_t y, int32_t z);

}  // namespace stonebreak::trees
