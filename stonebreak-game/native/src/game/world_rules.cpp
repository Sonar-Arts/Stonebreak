#include "game/world_rules.hpp"

#include "game/halves.hpp"

#include <cstdlib>
#include <deque>

namespace stonebreak {

namespace {

TextView view(const Text& t) { return t ? TextView(*t) : std::nullopt; }

}  // namespace

namespace torch {

// Two slabs or walls in one cell hold one, as the whole block they are.
bool holder(const Content& content, const Cells& cells, int64_t x, int64_t y, int64_t z) {
    const int32_t block = cells.block(x, y, z);
    if (block < 0) return false;
    if (!halves::fills_half(content, block)) return (content.rules(block) & SBG_HOLDS_TORCH) != 0;
    const Text raw = cells.state(x, y, z);
    return halves::full(*halves::of(content, block, view(raw)));
}

bool supported(const Content& content, const Cells& cells, int64_t x, int64_t y, int64_t z, const sbg_torch& t) {
    return holder(content, cells, x + t.support[0], y + t.support[1], z + t.support[2]);
}

std::vector<Cell> loose(const Content& content, const Cells& cells, int64_t x, int64_t y, int64_t z, bool gone) {
    if (!gone) {
        // Anything solid still holds up what is there, also leaves and doors, which take no new one.
        const sbg_block* now = content.block(cells.block(x, y, z));
        if (now != nullptr && now->solid != 0) return {};
    }
    std::vector<Cell> out;
    constexpr int64_t around[5][3] = {{0, 1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}};
    for (const auto& o : around) {
        const Cell at = {x + o[0], y + o[1], z + o[2]};
        if (cells.block(at[0], at[1], at[2]) != content.blocks.TORCH_PLACED) continue;
        const Text raw = cells.state(at[0], at[1], at[2]);
        const sbg_torch t = parse(state::payload(view(raw)));
        if (at[0] + t.support[0] == x && at[1] + t.support[1] == y && at[2] + t.support[2] == z) out.push_back(at);
    }
    return out;
}

}  // namespace torch

namespace {

constexpr std::string_view kUpper = "StalagmiteUpper";  // of a standing one, whose anchor is below
constexpr std::string_view kLower = "StalagmiteLower";

const char* part_state(int32_t direction) { return direction > 0 ? kUpper.data() : kLower.data(); }

}  // namespace

bool Stalagmites::is_one(int32_t x, int32_t y, int32_t z) const {
    return y >= min_ && y < max_ && cells_.block(x, y, z) == content_.blocks.LIMESTONE_STALAGMITE;
}

bool Stalagmites::part(int32_t x, int32_t y, int32_t z, int32_t direction) const {
    if (!is_one(x, y, z)) return false;
    const Text raw = cells_.state(x, y, z);
    return state::payload(view(raw)) == part_state(direction);
}

bool Stalagmites::anchor_at(int32_t x, int32_t y, int32_t z) const {
    if (!is_one(x, y, z)) return false;
    const Text raw = cells_.state(x, y, z);
    const TextView payload = state::payload(view(raw));
    return payload != kUpper && payload != kLower;
}

sbg_stalagmite Stalagmites::state_at(int32_t x, int32_t y, int32_t z) const {
    const Text raw = cells_.state(x, y, z);
    return stalagmite::parse(state::payload(view(raw)));
}

int32_t Stalagmites::anchor(int32_t x, int32_t y, int32_t z) const {
    if (!is_one(x, y, z)) return NO_ANCHOR;
    if (anchor_at(x, y, z)) return y;
    const int32_t direction = part(x, y, z, 1) ? 1 : -1;
    int32_t at = y;
    while (part(x, at, z, direction)) at -= direction;
    if (!anchor_at(x, at, z)) return NO_ANCHOR;
    const sbg_stalagmite s = state_at(x, at, z);
    return stalagmite::direction(s) == direction && std::abs(y - at) < s.size ? at : NO_ANCHOR;
}

void Stalagmites::place(int32_t x, int32_t y, int32_t z, const sbg_stalagmite& s) const {
    const int32_t block = content_.blocks.LIMESTONE_STALAGMITE;
    const int32_t direction = stalagmite::direction(s);
    cells_.set(x, y, z, block, stalagmite::to_state(s).c_str());
    for (int32_t i = 1; i < s.size; i++) cells_.set(x, y + i * direction, z, block, part_state(direction));
}

bool Stalagmites::can_grow(int32_t x, int32_t y, int32_t z) const {
    const int32_t at = anchor(x, y, z);
    if (at == NO_ANCHOR) return false;
    const sbg_stalagmite s = state_at(x, at, z);
    const int32_t next = at + s.size * stalagmite::direction(s);
    return s.size < SBG_STALAGMITE_CELLS && next >= min_ && next < max_ && cells_.block(x, next, z) == content_.blocks.AIR;
}

std::optional<std::array<int32_t, 2>> Stalagmites::grow(int32_t x, int32_t y, int32_t z) const {
    if (!can_grow(x, y, z)) return std::nullopt;
    const int32_t at = anchor(x, y, z);
    sbg_stalagmite s = state_at(x, at, z);
    const int32_t direction = stalagmite::direction(s);
    const int32_t next = at + s.size * direction;
    const int32_t block = content_.blocks.LIMESTONE_STALAGMITE;
    cells_.set(x, next, z, block, part_state(direction));
    s.size++;
    cells_.set(x, at, z, block, stalagmite::to_state(s).c_str());
    return std::array{next, at};
}

Stalagmites::Fallen Stalagmites::after_break(int32_t x, int32_t y, int32_t z, bool was_one) const {
    Fallen out;
    std::deque<int32_t> cleared = {y};
    const auto clear = [&](int32_t at) {
        cells_.set(x, at, z, content_.blocks.AIR, nullptr);
        out.removed.push_back(at);
        cleared.push_back(at);
    };
    if (was_one) {
        // What broke may have been a part: its anchor goes, and what is between.
        for (const int32_t direction : {1, -1}) {
            int32_t at = y - direction;
            while (part(x, at, z, direction)) at -= direction;
            if (!anchor_at(x, at, z)) continue;
            const sbg_stalagmite owner = state_at(x, at, z);
            if (stalagmite::direction(owner) != direction || std::abs(y - at) >= owner.size) continue;
            for (int32_t c = at; c != y; c += direction) clear(c);
        }
    }
    while (!cleared.empty()) {
        const int32_t from = cleared.front();
        cleared.pop_front();
        for (const int32_t direction : {1, -1}) {
            const int32_t next = from + direction;
            if (part(x, next, z, direction)) {
                clear(next);  // its run went through the cleared cell
            } else if (anchor_at(x, next, z) && stalagmite::direction(state_at(x, next, z)) == direction) {
                out.anchors.push_back(next);  // it stood on it, or hung from it
                clear(next);
            }
        }
    }
    return out;
}

}  // namespace stonebreak
