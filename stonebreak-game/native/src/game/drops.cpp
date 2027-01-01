#include "game/drops.hpp"

#include "game/error.hpp"

#include <algorithm>
#include <span>

namespace stonebreak::drops {

std::vector<sbg_rolled> roll(const Content& content, const sbg_drops& table, TextView tool, const sbg_random& random) {
    std::span<const sbg_drop> lines(table.drops, static_cast<size_t>(table.count));
    if (tool) {
        for (const sbg_tool_drops& o : std::span(table.by_tool, static_cast<size_t>(table.by_tool_count))) {
            if (*tool != o.tool) continue;
            lines = std::span(o.drops, static_cast<size_t>(o.count));
            break;
        }
    }
    std::vector<sbg_rolled> out;
    for (const sbg_drop& line : lines) {
        if (line.chance < 1.0f && random.next_float(random.user) >= line.chance) continue;
        const int32_t span = line.max - line.min + 1;
        const int32_t count = line.min + (span > 1 ? random.next_int(random.user, span) : 0);
        if (count <= 0) continue;
        // A block before an item of the same name.
        if (const sbg_block* b = content.block_table().object(line.object)) {
            out.push_back({b->number, count});
        } else if (const sbg_item* i = content.item_table().object(line.object)) {
            out.push_back({i->number, count});
        } else {
            log::warn(std::string("Drop line references unknown objectId '") + line.object + "' — skipped");
        }
    }
    return out;
}

std::optional<std::vector<sbg_rolled>> of_block(const Content& content, int32_t block, int32_t tool, const sbg_random& random) {
    const Sbo* file = content.block_file(block);
    if (file == nullptr || file->gameplay == nullptr || file->gameplay->drops == nullptr) return std::nullopt;
    const sbg_item* held = content.item(tool);
    return roll(content, *file->gameplay->drops, held == nullptr || held->object == nullptr ? std::nullopt : TextView(held->object), random);
}

std::vector<sbg_rolled> of_broken(const Content& content, int32_t block, TextView raw, int32_t tool, int32_t layers, const sbg_random& random) {
    const BlockNumbers& b = content.blocks;
    if (block == b.AIR) return {};
    // Before its berries are ripe a bush gives nothing, or it could be farmed by breaking it.
    if (block == b.BLUEBERRY_BUSH) {
        const auto bush = plants::bush(raw);
        if (!bush || bush->ticks_left >= 0) return {};
    }
    if (block == b.WHEAT_CROP && plants::wheat_stage(raw) != plants::kRipeWheat) return {{content.items.WHEAT_SEEDS, 1}};
    if (auto table = of_block(content, block, tool, random)) return *std::move(table);

    if (block == b.SNOW) {
        if (layers <= 0) return {};
        const bool shovel = tool == content.items.STONE_SHOVEL || tool == content.items.WOODEN_SHOVEL;
        return {{shovel ? content.items.SNOWBALL : b.SNOW, layers}};
    }
    if (block == b.WATER) return {};  // scooped up with a bucket
    if (block == b.STONE) return {{b.COBBLESTONE, 1}};
    if (block == b.RED_SANDSTONE) return {{b.COBBLED_RED_SANDSTONE, 1}};
    if (block == b.SANDSTONE) return {{b.COBBLED_SANDSTONE, 1}};
    if (block == b.GRASS) return {{b.DIRT, 1}};
    return {{block, 1}};
}

}  // namespace stonebreak::drops
