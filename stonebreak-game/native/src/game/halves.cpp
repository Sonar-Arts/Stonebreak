#include "game/halves.hpp"

#include "game/error.hpp"
#include "game/facing.hpp"
#include "game/java.hpp"

#include <utility>

namespace stonebreak::halves {

namespace {

constexpr int32_t X = 0, Y = 1, Z = 2;
constexpr std::string_view kUpperOnly = "half=top";
constexpr std::string_view kTop = "top=";
constexpr std::string_view kOther = "other=";
constexpr float kMiddle = 0.5f;

bool slab(const Content& c, int32_t block) { return (c.rules(block) & SBG_SLAB) != 0; }
bool goes_with(const Content& c, int32_t a, int32_t b) { return fills_half(c, a) && fills_half(c, b) && slab(c, a) == slab(c, b); }

// The block a state names; empty for a name that is no slab or wall any more.
int32_t named(const Content& c, TextView payload, std::string_view key, int32_t beside) {
    if (!payload || !payload->starts_with(key)) return EMPTY;
    const sbg_block* b = c.block_table().object(payload->substr(key.size()));
    return b != nullptr && goes_with(c, beside, b->number) ? b->number : EMPTY;
}

std::string object(const Content& c, int32_t block) {
    const Sbo* file = c.block_file(block);
    if (file == nullptr) throw Error("block " + std::to_string(block) + " has no file");
    return file->id;
}

}  // namespace

bool fills_half(const Content& c, int32_t block) {
    const uint32_t r = c.rules(block);
    return (r & SBG_SLAB) != 0 || (r & (SBG_WALL | SBG_CORNER_WALL)) == SBG_WALL;
}

std::optional<sbg_half> of(const Content& c, int32_t block, TextView raw) {
    if (!fills_half(c, block)) return std::nullopt;
    const TextView payload = state::payload(raw);
    if (slab(c, block)) return payload == kUpperOnly ? sbg_half{Y, EMPTY, block} : sbg_half{Y, block, named(c, payload, kTop, block)};
    const int32_t f = std::max(facing::NORTH, state::facing(raw));
    const int32_t axis = facing::DX[f] != 0 ? X : Z;
    const int32_t other = named(c, payload, kOther, block);
    // A wall stands in the half its front faces away from; of two the cell's block is the low one.
    return other != EMPTY || facing::DX[f] + facing::DZ[f] > 0 ? sbg_half{axis, block, other} : sbg_half{axis, EMPTY, block};
}

Text to_state(const Content& c, const sbg_half& h) {
    if (empty(h)) return std::nullopt;
    if (h.axis == Y) return h.low == EMPTY ? Text(kUpperOnly) : h.high == EMPTY ? std::nullopt : Text(std::string(kTop) + object(c, h.high));
    const int32_t f = h.axis == X ? (h.low == EMPTY ? facing::WEST : facing::EAST) : (h.low == EMPTY ? facing::NORTH : facing::SOUTH);
    if (!full(h)) return state::with_facing(std::nullopt, f);
    return state::with_facing(std::string(kOther) + object(c, h.high), f);
}

std::optional<sbg_half> filled(const Content& c, const sbg_half& h, int32_t block) {
    if (full(h) || empty(h) || !goes_with(c, nearest(h, false), block)) return std::nullopt;
    return h.low == EMPTY ? sbg_half{h.axis, block, h.high} : sbg_half{h.axis, h.low, block};
}

bool breaks_whole(const sbg_half& h) { return !full(h) || h.low == h.high; }

sbg_half broken(const sbg_half& h, bool high) {
    if (breaks_whole(h)) return {h.axis, EMPTY, EMPTY};
    return {h.axis, high ? h.low : EMPTY, high ? EMPTY : h.high};
}

std::array<float, 6> box(const sbg_half& h) {
    std::array<float, 6> out = {0, 0, 0, 1, 1, 1};
    const auto axis = static_cast<size_t>(h.axis);
    if (h.low == EMPTY) out[axis] = kMiddle;
    if (h.high == EMPTY) out[axis + 3] = kMiddle;
    return out;
}

std::array<float, 6> break_box(const sbg_half& h, bool high) {
    return breaks_whole(h) ? box(h) : box({h.axis, high ? EMPTY : h.low, high ? h.high : EMPTY});
}

std::optional<Edit> parse_edit(const Content& c, std::string_view text) {
    if (!text.starts_with("half:") || text.size() < 7 || text[5] < 'X' || text[5] > 'Z' || text[6] != ':') return std::nullopt;
    const int32_t axis = text[5] - 'X';
    text.remove_prefix(7);
    int32_t blocks[4];
    for (int i = 0; i < 4; i++) {
        const size_t end = i == 3 ? text.size() : text.find(i == 1 ? '>' : ',');
        if (end == std::string_view::npos || end == 0 || end > 5) return std::nullopt;
        const std::string_view digits = text.substr(0, end);
        if (digits.find_first_not_of("0123456789") != std::string_view::npos) return std::nullopt;
        blocks[i] = java::parse_int(digits).value_or(0);
        if (blocks[i] != 0 && (!fills_half(c, blocks[i]) || slab(c, blocks[i]) != (axis == Y))) return std::nullopt;
        text.remove_prefix(i == 3 ? end : end + 1);
    }
    const Edit e{{axis, blocks[0], blocks[1]}, {axis, blocks[2], blocks[3]}};
    // Only what filled and broken do. Emptying the cell is an ordinary break.
    if (empty(e.after)) return std::nullopt;
    if (!full(e.before)) {
        const std::optional<sbg_half> would = filled(c, e.before, e.before.low == EMPTY ? e.after.low : e.after.high);
        return full(e.after) && would && same(*would, e.after) ? std::optional(e) : std::nullopt;
    }
    return same(e.after, broken(e.before, false)) || same(e.after, broken(e.before, true)) ? std::optional(e) : std::nullopt;
}

std::string to_text(const Edit& e) {
    const auto two = [](const sbg_half& h) { return std::to_string(h.low) + "," + std::to_string(h.high); };
    return std::string("half:") + "XYZ"[e.before.axis] + ":" + two(e.before) + ">" + two(e.after);
}

}  // namespace stonebreak::halves
