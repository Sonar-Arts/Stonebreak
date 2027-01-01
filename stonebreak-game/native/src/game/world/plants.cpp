#include "game/world/plants.hpp"

#include "game/world/world.hpp"

#include <algorithm>

namespace stonebreak {

namespace {

bool any_of(int32_t block, std::initializer_list<int32_t> all) { return std::ranges::find(all, block) != all.end(); }

bool floor_of_water(const Content& c, int32_t block) {
    const BlockNumbers& b = c.blocks;
    return any_of(block, {b.SAND, b.RED_SAND, b.GRAVEL, b.CLAY, b.STONE}) || is_soil(c, block);
}

double middle(int64_t v) { return static_cast<double>(v) + 0.5; }

}  // namespace

bool is_soil(const Content& c, int32_t block) {
    const BlockNumbers& b = c.blocks;
    return any_of(block, {b.DIRT, b.GRASS, b.SWAMPY_GRASS, b.SNOWY_DIRT, b.DRY_GRASS});
}

bool washes_away(const Content& c, int32_t block) { return (c.rules(block) & SBG_FLOWER) != 0 || block == c.blocks.WHEAT_CROP || block == c.blocks.TORCH_PLACED; }

namespace plants {

bool roots_on(const Content& content, int32_t plant, int32_t below) { return below == plant || floor_of_water(content, below); }

bool can_root(const World& w, int32_t plant, const Pos& p) {
    return w.still_water(p) && roots_on(w.content(), plant, w.block(p.moved(0, -1, 0))) && (w.rules(w.block(p.moved(0, 1, 0))) & SBG_HOLDS_WATER) != 0;
}

void let_go(World& w, const Pos& p) {
    const auto pop = [&](int32_t plant, const Pos& at) {
        w.broken(middle(at.x), middle(at.y), middle(at.z), plant, std::nullopt);
        w.set(at, w.blocks().WATER);
        w.happened(SBG_HAPPENED_BLOCK, at, w.blocks().WATER);
    };
    const int32_t now = w.block(p);
    if (!floor_of_water(w.content(), now)) {
        const Pos above = p.moved(0, 1, 0);
        const int32_t plant = w.block(above);
        if ((w.rules(plant) & SBG_GROWS_IN_WATER) != 0 && plant != now) pop(plant, above);
    }
    if ((w.rules(now) & SBG_HOLDS_WATER) == 0) {
        const Pos below = p.moved(0, -1, 0);
        const int32_t plant = w.block(below);
        if ((w.rules(plant) & SBG_GROWS_IN_WATER) != 0) pop(plant, below);
    }
}

}  // namespace plants

namespace farmland {

namespace {

void replace(World& w, const Pos& p, int32_t block) {
    w.set(p, block);
    w.happened(SBG_HAPPENED_BLOCK, p, block);
}

}  // namespace

bool can_till(const World& w, const Pos& p) { return is_soil(w.content(), w.block(p)) && w.block(p.moved(0, 1, 0)) == w.blocks().AIR; }

bool till(World& w, const Pos& p) {
    if (!can_till(w, p)) return false;
    replace(w, p, w.blocks().TILLED_DIRT);
    return true;
}

bool can_sow(const World& w, const Pos& p) { return w.block(p) == w.blocks().AIR && w.block(p.moved(0, -1, 0)) == w.blocks().TILLED_DIRT; }

void settle(World& w, const Pos& p) {
    const BlockNumbers& b = w.blocks();
    const int32_t now = w.block(p);
    const Pos above = p.moved(0, 1, 0), below = p.moved(0, -1, 0);
    if (now != b.TILLED_DIRT && w.block(above) == b.WHEAT_CROP) {
        w.broken(middle(p.x), static_cast<double>(p.y) + 1.5, middle(p.z), b.WHEAT_CROP, w.own_state(above));
        replace(w, above, b.AIR);
    }
    if (w.solid(now) && w.block(below) == b.TILLED_DIRT) replace(w, below, b.DIRT);
}

}  // namespace farmland

}  // namespace stonebreak
