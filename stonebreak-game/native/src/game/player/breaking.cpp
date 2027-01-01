// A block that is being broken: as long as somebody holds the button and aims at it.
#include "game/player/player.hpp"

#include "game/halves.hpp"
#include "game/items.hpp"
#include "game/java_math.hpp"

#include <algorithm>
#include <limits>

namespace stonebreak::player {

namespace {

struct Target {
    int32_t block;
    bool high;  // of two different halves
};

Target target(const Content& content, const Cells& cells, const sbg_ray_hit& hit) {
    const int32_t block = cells.block(hit.block[0], hit.block[1], hit.block[2]);
    if (!halves::fills_half(content, block)) return {block, false};
    const Text raw = cells.state(hit.block[0], hit.block[1], hit.block[2]);
    const sbg_half half = *halves::of(content, block, raw ? TextView(*raw) : std::nullopt);
    const bool high = !halves::breaks_whole(half) && hits_high(hit, half.axis);
    return {halves::nearest(half, high), high};
}

const sbg_block* breakable(const Content& content, int32_t block) {
    const sbg_block* b = block == content.blocks.AIR ? nullptr : content.block(block);
    return b != nullptr && b->breakable != 0 ? b : nullptr;
}

}  // namespace

int32_t hold(sbg_break& b, const Content& content, const Cells& cells, const sbg_ray_hit* hit) {
    b.held = 1;
    if (hit == nullptr || hit->aimed == 0) return 0;
    const Target t = target(content, cells, *hit);
    const sbg_block* block = breakable(content, t.block);
    if (block == nullptr) return 0;
    const bool at_once = block->hardness <= 0;
    int32_t out = SBG_BREAK_STRIKE;
    if (b.active == 0 || !std::equal(b.at, b.at + 3, hit->block) || (b.high != 0) != t.high) {
        b = {};
        b.active = b.held = 1;
        std::copy_n(hit->block, 3, b.at);
        b.high = t.high ? 1 : 0;
        if (block->hardness > 0) out |= SBG_BREAK_BEGAN | SBG_BREAK_SOUND;
    }
    b.block = t.block;
    return at_once ? out | SBG_BREAK_DONE : out;
}

int32_t step(sbg_break& b, const Content& content, const Cells& cells, const sbg_ray_hit* hit, int32_t tool, float dt) {
    const bool held = b.held != 0;
    b.held = 0;
    if (b.active == 0) return 0;
    if (!held || hit == nullptr || hit->aimed == 0 || !std::equal(b.at, b.at + 3, hit->block)) {
        b = {};
        return 0;
    }
    const Target t = target(content, cells, *hit);
    if (t.high != (b.high != 0) || breakable(content, t.block) == nullptr) {
        b = {};
        return 0;
    }
    b.block = t.block;
    const float seconds = mining::seconds(content, tool, t.block);
    if (seconds <= 0 || seconds == std::numeric_limits<float>::infinity()) return 0;
    b.time += dt;
    b.progress = java::min(b.time / seconds, 1.0f);
    int32_t out = 0;
    b.sound_time += dt;
    if (b.sound_time >= SBG_BREAK_SOUND_SECONDS && b.progress < 1.0f) {
        b.sound_time = 0;
        out |= SBG_BREAK_SOUND;
    }
    return b.progress >= 1.0f ? out | SBG_BREAK_DONE : out;
}

}  // namespace stonebreak::player
