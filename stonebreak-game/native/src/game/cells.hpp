// The world as the rules here ask about it, while it is still Java's (#480).
#pragma once

#include "game/abi.hpp"
#include "stonebreak/blocks.h"

#include <optional>
#include <string>

namespace stonebreak {

class Cells {
public:
    explicit Cells(const sbg_cells* cells) : c_(abi::need(cells, "cells")) {
        if (c_.block == nullptr) throw Error("cells without blocks");
    }

    int32_t block(int64_t x, int64_t y, int64_t z) const { return c_.block(c_.user, x, y, z); }  // negative: nothing, not even air
    std::optional<std::string> state(int64_t x, int64_t y, int64_t z) const {
        sbg_bytes raw;
        if (c_.state == nullptr || c_.state(c_.user, x, y, z, &raw) <= 0) return std::nullopt;
        return std::move(raw.bytes);
    }
    float snow(int64_t x, int64_t y, int64_t z) const { return c_.snow == nullptr ? 0 : c_.snow(c_.user, x, y, z); }
    void set(int64_t x, int64_t y, int64_t z, int32_t block, const char* payload) const {
        if (c_.set == nullptr) throw Error("these cells cannot be written");
        c_.set(c_.user, x, y, z, block, payload);
    }

private:
    const sbg_cells& c_;
};

}  // namespace stonebreak
