// How long a break takes, by the server's clock: a client says when it begins and when it is done. What is done too early waits until it can be, so that
// a connection that stutters costs nobody a block, and nobody mines faster than the others. One block at a time: the next one begins when the one before
// was done.
#include "game/server/blocks.hpp"

#include "game/items.hpp"
#include "game/server/cubes.hpp"
#include "game/server/player.hpp"
#include "game/server/player_inventory.hpp"
#include "game/server/sounds.hpp"

#include <algorithm>
#include <cmath>

namespace stonebreak::server {

void BlockHandler::handle_break_start(const PlayerRef& sp, const net::BlockBreakStartC2S& s, int64_t received_ns) {
    const Pos p{s.x, s.y, s.z};
    if (!ctx_.has_level() || !world().inside(p.y) || !in_reach(*sp, p)) return;
    sp->start_break(p, received_ns);
}

// He may break anything at once.
bool BlockHandler::untimed(const Player& sp) const { return sp.game_mode == 1 && ctx_.cheats(); }

BlockHandler::BreakTiming BlockHandler::time_break(const PlayerRef& sp, const net::BlockChangeC2S& c, int32_t incoming, int32_t before,
                                                   int64_t received_ns) {
    const BlockNumbers& b = blocks();
    if (incoming != b.AIR || before == b.AIR || before == b.WATER || untimed(*sp)) return BreakTiming::GO;
    const sbg_block* const block = content().block(before);
    if (block == nullptr || block->breakable == 0) return BreakTiming::REFUSE;
    const ItemStack& held = sp->inventory().held();
    const float seconds = mining::seconds(content(), held.empty() ? 0 : held.item, before);
    if (!std::isfinite(seconds)) return BreakTiming::REFUSE;
    if (seconds <= 0.0f) return BreakTiming::GO;
    if (!sp->is_breaking({c.x, c.y, c.z})) return BreakTiming::REFUSE;
    const double nanos = static_cast<double>(seconds) * 1'000'000'000.0;
    const int64_t due = sp->break_start_ns() + static_cast<int64_t>(std::min(nanos, 4.0e18)) - BREAK_TOLERANCE_NS;
    if (received_ns >= due) {
        sp->finish_break(received_ns);
        return BreakTiming::GO;
    }
    const bool full = deferred_breaks_of(*sp) >= MAX_DEFERRED_BREAKS;
    if (!full) deferred_.push_back({sp, c, due});
    sp->finish_break(due);
    return full ? BreakTiming::REFUSE : BreakTiming::WAIT;
}

int32_t BlockHandler::deferred_breaks_of(const Player& sp) const {
    return static_cast<int32_t>(std::ranges::count_if(deferred_, [&](const DeferredBreak& d) { return d.sp.get() == &sp; }));
}

// As if it were done now: the cell is looked at again, and a cube that has gone meanwhile is waited for. Who has left breaks nothing.
void BlockHandler::drain_deferred_breaks(int64_t now_ns) {
    if (!ctx_.has_level()) {
        deferred_.clear();
        return;
    }
    for (size_t left = deferred_.size(); left > 0 && !deferred_.empty(); left--) {
        DeferredBreak d = std::move(deferred_.front());
        deferred_.pop_front();
        if (ctx_.player(d.sp->player_id()) != d.sp) continue;
        if (d.due_ns > now_ns) {
            deferred_.push_back(std::move(d));
            continue;
        }
        const net::BlockChangeC2S& c = d.change;
        const Pos p{c.x, c.y, c.z};
        if (const auto edit = halves::parse_edit(content(), c.state)) {
            if (holds(p, edit->before)) {
                apply_half_edit(*d.sp, c, *edit, {});
            } else {
                send_revert(*d.sp, p);
            }
            continue;
        }
        const int32_t air = blocks().AIR, before = world().block_there(p);
        if (!world().loaded(p)) {
            retries_.push_back({d.sp, c, {}, d.due_ns, true});
        } else if (conflicts_with_cell(c, air, before)) {
            send_revert(*d.sp, p);
        } else {
            const Text before_state = world().own_state(p);
            if (apply(p, static_cast<uint16_t>(c.block))) complete_edit(*d.sp, c, air, before, before_state, false, {});
        }
    }
}

// ---- the sound of it ----------------------------------------------------------------------------------------------------------------------

bool BlockHandler::makes_mining_hits(const Content& content, int32_t block) {
    const sbg_block* const b = content.block(block);
    return b != nullptr && block != content.blocks.AIR && b->breakable != 0 && b->hardness > 0.0f;
}

// What those near a miner hear, as often as his own client plays it: until he is done, aims at something else or lets go.
void BlockHandler::emit_mining_hits(int64_t now_ns) const {
    if (!ctx_.has_level()) return;
    for (const auto& [number, sp] : ctx_.players()) {
        const std::optional<Pos> target = sp->break_target();
        if (!target || !sp->is_mining() || now_ns < sp->mining_hit_due_ns() || !in_reach(*sp, *target)) continue;
        const int32_t block = world().block_there(*target);
        if (!makes_mining_hits(content(), block)) continue;
        sp->set_mining_hit_due_ns(now_ns + MINING_HIT_INTERVAL_NS);
        sounds::send_near(ctx_, sounds::of_block(block, sounds::HIT, *target), sp.get());
    }
}

}  // namespace stonebreak::server
