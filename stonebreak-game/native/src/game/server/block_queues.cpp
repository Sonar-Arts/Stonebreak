// What waits for its cube, what changed in this tick, and who is told.
#include "game/server/blocks.hpp"

#include "game/server/cube_view.hpp"
#include "game/server/cubes.hpp"
#include "game/server/player.hpp"

#include <map>

namespace stonebreak::server {

void SectionBatch::add(const Pos& cell, int16_t value) {
    const int32_t where = place(cell), entry = (where << 16) | static_cast<uint16_t>(value);
    if (at_ != nullptr) {
        if (const uint16_t known = (*at_)[static_cast<size_t>(where)]; known != 0) {
            packed_[known - size_t{1}] = entry;
            return;
        }
    } else {
        for (int32_t& e : packed_) {
            if (e >> 16 == where) {
                e = entry;
                return;
            }
        }
    }
    packed_.push_back(entry);
    if (at_ != nullptr) {
        (*at_)[static_cast<size_t>(where)] = static_cast<uint16_t>(packed_.size());
    } else if (packed_.size() >= kIndexed) {
        at_ = std::make_unique<std::array<uint16_t, 4096>>();
        for (size_t i = 0; i < packed_.size(); i++) (*at_)[static_cast<size_t>(packed_[i] >> 16)] = static_cast<uint16_t>(i + 1);
    }
}

// ---- from the world -----------------------------------------------------------------------------------------------------------------------

void BlockHandler::happened(int32_t what, const Pos& at, int32_t value) {
    switch (what) {
        case SBG_HAPPENED_BLOCK: on_server_block_change(at, value); break;
        case SBG_HAPPENED_WATER: on_server_water_change(at, value); break;
        case SBG_HAPPENED_SNOW: on_server_snow_change(at, value); break;
        default: queue_state_echo(at);  // a bush, wheat, soil, a facing or an animation
    }
}

void BlockHandler::on_server_block_change(const Pos& p, int32_t block) {
    if (!world().inside(p.y)) return;
    if (sim_edits_ >= MAX_SIM_EDITS_PER_TICK) {
        ctx_.parts.cubes->mark_cube_modified(p);
        return;
    }
    sim_edits_++;
    queue_outgoing(p, content().block(block) == nullptr ? blocks().AIR : block);
}

void BlockHandler::on_server_snow_change(const Pos& p, int32_t layers) {
    if (!world().inside(p.y)) return;
    ctx_.parts.cubes->on_replicated_edit(p);
    batch(pending_snow_, p).add(p, static_cast<int16_t>(layers));
}

void BlockHandler::on_server_water_change(const Pos& p, int32_t value) {
    if (!world().inside(p.y)) return;
    ctx_.parts.cubes->on_replicated_edit(p);
    batch(pending_water_, p).add(p, static_cast<int16_t>(value));
}

void BlockHandler::queue_state_echo(const Pos& p) {
    ctx_.parts.cubes->on_replicated_edit(p);
    pending_states_.put(p, {});
}

void BlockHandler::queue_outgoing(const Pos& p, int32_t block) {
    ctx_.parts.cubes->on_replicated_edit(p);
    batch(pending_, p).add(p, static_cast<int16_t>(block));
}

SectionBatch& BlockHandler::batch(Sections& sections, const Pos& p) {
    const Pos section{p.x >> 4, p.y >> 4, p.z >> 4};
    if (!sections.has(section)) sections.put(section, {});
    return *sections.find(section);
}

// ---- edits that wait for their cube -------------------------------------------------------------------------------------------------------

void BlockHandler::drain_retries() {
    if (!ctx_.has_level()) {
        retries_.clear();
        return;
    }
    for (size_t left = retries_.size(); left > 0 && !retries_.empty(); left--) {
        PendingEdit e = std::move(retries_.front());
        retries_.pop_front();
        Player& sp = *e.sp;
        const net::BlockChangeC2S& c = e.change;
        const Pos p{c.x, c.y, c.z};
        const int32_t incoming = static_cast<uint16_t>(c.block), before = world().block_there(p);
        const bool loaded = world().loaded(p);
        if (loaded && conflicts_with_cell(c, incoming, before)) {
            send_revert(sp, p);
            refund(sp, e.debit);
            if (e.debit.what == Debit::NOTHING) sync_inventory(sp);
            continue;
        }
        if (loaded && !e.timed) {
            // From when it came, as if the cube had been there.
            const BreakTiming timing = time_break(e.sp, c, incoming, before, e.received_ns);
            if (timing == BreakTiming::REFUSE) {
                send_revert(sp, p);
                refund(sp, e.debit);
            }
            if (timing != BreakTiming::GO) continue;
        }
        const bool scoop = is_scoop(p, incoming, before);
        const Text before_state = world().own_state(p);
        if (apply(p, incoming)) {
            complete_edit(sp, c, incoming, before, before_state, scoop, e.debit);
            // What he was sent since then says that his bucket is empty.
            if (scoop) sync_inventory(sp);
        } else if (--e.ticks_left <= 0) {
            send_revert(sp, p);
            refund(sp, e.debit);
        } else {
            retries_.push_back(std::move(e));
        }
    }
}

// ---- the tick -----------------------------------------------------------------------------------------------------------------------------

void BlockHandler::tick(int64_t now_ns) {
    sim_edits_ = 0;
    // The names of states before any state: clients have to give them the same numbers.
    for (const auto& [number, sp] : ctx_.players()) ctx_.parts.cubes->sync_state_names(*sp);
    drain_deferred_breaks(now_ns);
    emit_mining_hits(now_ns);
    drain_retries();
    flush_blocks();
    flush_meta(pending_snow_, net::BlockMetaS2C::SNOW_LAYERS);
    flush_meta(pending_water_, net::BlockMetaS2C::WATER_LEVEL);
    flush_states();
    ctx_.parts.cubes->after_deltas_flushed();
}

void BlockHandler::flush_blocks() {
    for (const auto& [s, changes] : pending_) {
        const std::vector<int32_t>& packed = changes.packed();
        if (packed.size() == 1) {
            const int32_t e = packed[0];
            const int64_t x = s.x * 16 + ((e >> 24) & 15), y = s.y * 16 + ((e >> 20) & 15), z = s.z * 16 + ((e >> 16) & 15);
            send_to_holders(s, Packet::of(net::BlockChangeS2C{x, y, z, static_cast<int16_t>(e & 0xFFFF)}));
        } else {
            send_to_holders(s, Packet::of(net::MultiBlockChangeS2C{s.x, s.y, s.z, packed}));
        }
    }
    pending_.clear();
}

void BlockHandler::flush_meta(Sections& sections, int8_t kind) const {
    for (const auto& [s, changes] : sections) send_to_holders(s, Packet::of(net::BlockMetaS2C{s.x, s.y, s.z, kind, changes.packed()}));
    sections.clear();
}

// Each state as it is now: a later change in the same tick counts, and a block that is gone again has none to tell of.
void BlockHandler::flush_states() {
    if (ctx_.has_level()) {
        for (const auto& [p, nothing] : pending_states_) {
            const Text raw = world().state(p);
            // Of two halves one can go while the block stays, and then there is no state left: that has to be told as well.
            if (!raw && !halves_at(p)) continue;
            // All of it, with its mark even when there is no facing and no animation: the client then forgets those it had.
            send_state_echo(p, state::whole(raw ? TextView(*raw) : std::nullopt));
        }
    }
    pending_states_.clear();
}

// Only to those who have the cube. The others get it as it is by then.
void BlockHandler::send_to_holders(const Pos& section, const Packet& packet) const {
    const CubePos cube{section.x >> 1, section.y >> 1, section.z >> 1};
    for (const auto& [number, sp] : ctx_.players()) {
        if (sp->cube_view().holds(cube)) sp->send(packet);
    }
}

// To everybody, and to those who changed something in that block with the number of the last thing they did there: a client knows by it whether an echo
// is older than what it shows already.
void BlockHandler::send_state_echo(const Pos& p, const std::string& state) const {
    const Packet plain = Packet::of(net::BlockStateS2C{p.x, p.y, p.z, state, 0});
    std::map<const mason::host::ServerConnection*, int32_t> acks;
    for (const auto& [number, sp] : ctx_.players()) {
        if (const int32_t ack = sp->slot_intent_ack(p); ack != 0) acks[sp->connection().get()] = ack;
    }
    if (acks.empty()) {
        ctx_.broadcast(plain);
        return;
    }
    for (const auto& c : ctx_.net.connections().all()) {
        const PlayerRef viewer = c->attachment<Player>();
        if (viewer && !viewer->handshake_done()) continue;
        const auto own = acks.find(c.get());
        c->send(own == acks.end() ? plain : Packet::of(net::BlockStateS2C{p.x, p.y, p.z, state, own->second}));
    }
}

}  // namespace stonebreak::server
