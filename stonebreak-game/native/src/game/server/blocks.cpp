// An edit a client sent: whether it may be, and what follows when it was done.
#include "game/server/blocks.hpp"

#include "game/living/place.hpp"
#include "game/minds/noise.hpp"
#include "game/server/cubes.hpp"
#include "game/server/player.hpp"
#include "game/server/player_inventory.hpp"
#include "game/server/sounds.hpp"
#include "game/world/plants.hpp"

namespace stonebreak::server {

namespace {

int32_t id_of(int16_t block) { return static_cast<uint16_t>(block); }
Pos at(const net::BlockChangeC2S& c) { return {c.x, c.y, c.z}; }

// The half an edit fills or empties.
bool places(const halves::Edit& e) { return !halves::full(e.before); }
int32_t block_of(const halves::Edit& e) {
    const sbg_half& more = places(e) ? e.after : e.before;
    const sbg_half& less = places(e) ? e.before : e.after;
    return less.low == halves::EMPTY ? more.low : more.high;
}
// The block a cell with these halves has.
int32_t stored(const sbg_half& h) { return h.low != halves::EMPTY ? h.low : h.high; }

}  // namespace

void BlockHandler::on_session_end() {
    pending_.clear();
    pending_snow_.clear();
    pending_water_.clear();
    pending_states_.clear();
    retries_.clear();
    deferred_.clear();
}

// ---- what may be --------------------------------------------------------------------------------------------------------------------------

bool BlockHandler::in_reach(const Player& sp, const Pos& p) {
    if (sp.last_state_ns() == 0) return false;
    const double dx = (static_cast<double>(p.x) + 0.5) - sp.x();
    const double dy = (static_cast<double>(p.y) + 0.5) - sp.y();
    const double dz = (static_cast<double>(p.z) + 0.5) - sp.z();
    return dx * dx + dy * dy + dz * dz <= static_cast<double>(MAX_REACH * MAX_REACH);
}

bool BlockHandler::valid(const Player& sp, const net::BlockChangeC2S& c) const {
    return world().inside(c.y) && content().block(id_of(c.block)) != nullptr && in_reach(sp, at(c));
}

// A block goes into air or water only: anything else is what another player put there first. A break has to be of what the client saw; where there is
// air by now nothing is left to break, and that is no conflict.
bool BlockHandler::conflicts(const Content& content, const net::BlockChangeC2S& c, int32_t incoming, int32_t there) {
    const BlockNumbers& b = content.blocks;
    if (incoming != b.AIR) return there != b.AIR && there != b.WATER;
    const int32_t seen = id_of(c.was);
    if (content.block(seen) == nullptr || seen == b.AIR || there == b.AIR) return false;
    return seen != there;
}

bool BlockHandler::conflicts_with_cell(const net::BlockChangeC2S& c, int32_t incoming, int32_t there) const {
    if (conflicts(content(), c, incoming, there)) return true;
    if ((content().rules(incoming) & SBG_GROWS_IN_WATER) != 0 && !plants::can_root(world(), incoming, at(c))) return true;
    if (incoming == blocks().WHEAT_CROP && !farmland::can_sow(world(), at(c))) return true;
    if (incoming != blocks().AIR) return false;
    // The client saw one of two alone, and may not take the other one with it.
    const auto halves = halves_at(at(c));
    return halves && !halves::breaks_whole(*halves);
}

std::optional<sbg_half> BlockHandler::halves_at(const Pos& p) const {
    const int32_t block = world().block_there(p);
    if (!halves::fills_half(content(), block)) return std::nullopt;
    const Text raw = world().state(p);
    return halves::of(content(), block, raw ? TextView(*raw) : std::nullopt);
}

bool BlockHandler::holds(const Pos& p, const sbg_half& halves) const {
    if (!world().loaded(p)) return false;
    const auto there = halves_at(p);
    return there && halves::same(halves, *there);
}

// False when its cube is not there yet. Above the land, where it would never come, it is made.
bool BlockHandler::apply(const Pos& p, int32_t block) {
    if (block != blocks().AIR && world().inside(p.y) && !world().loaded(p)) world().need_cube(p.cube());
    return world().set(p, block);
}

// ---- an edit ------------------------------------------------------------------------------------------------------------------------------

void BlockHandler::handle_block_change(const PlayerRef& sp, const net::BlockChangeC2S& c, int64_t received_ns) {
    if (!ctx_.has_level()) return;
    const Pos p = at(c);
    if (!valid(*sp, c)) {
        send_revert(*sp, p);
        return;
    }
    if (const auto edit = halves::parse_edit(content(), c.state)) {
        handle_half_edit(sp, c, *edit, received_ns);
        return;
    }
    const int32_t incoming = id_of(c.block);
    // A cube that is not there reads as air, which is never in the way: such an edit waits, and is looked at again when the cube has come.
    const int32_t before = world().block_there(p);
    const bool loaded = world().loaded(p);
    if (loaded && conflicts_with_cell(c, incoming, before)) {
        send_revert(*sp, p);
        sync_inventory(*sp);
        return;
    }
    if (loaded) {
        const BreakTiming timing = time_break(sp, c, incoming, before, received_ns);
        if (timing == BreakTiming::REFUSE) send_revert(*sp, p);
        if (timing != BreakTiming::GO) return;
    }
    // Every block costs one, whatever the player may do else: his client has no other way either.
    Debit debit;
    if (incoming != blocks().AIR) {
        auto taken = debit_for_placement(*sp, incoming);
        if (!taken) {
            sync_inventory(*sp);
            send_revert(*sp, p);
            return;
        }
        debit = std::move(*taken);
    }
    const bool scoop = is_scoop(p, incoming, before);
    const Text before_state = world().own_state(p);  // the edit clears it
    if (!apply(p, incoming)) {
        retries_.push_back({sp, c, std::move(debit), received_ns, loaded});
        return;
    }
    complete_edit(*sp, c, incoming, before, before_state, scoop, debit);
}

// A slab or wall put beside another one, or one of two different ones broken. What it is about need not be the cell's block, and the cell has to hold
// exactly what the client saw. One that is not loaded is refused at once: the client can only have aimed at what it was sent.
void BlockHandler::handle_half_edit(const PlayerRef& sp, const net::BlockChangeC2S& c, const halves::Edit& edit, int64_t received_ns) {
    const Pos p = at(c);
    if (!holds(p, edit.before)) {
        send_revert(*sp, p);
        sync_inventory(*sp);
        return;
    }
    Debit debit;
    if (places(edit)) {
        auto taken = take_one(*sp, block_of(edit));
        if (!taken) {
            sync_inventory(*sp);
            send_revert(*sp, p);
            return;
        }
        debit = std::move(*taken);
    } else {
        const BreakTiming timing = time_break(sp, c, blocks().AIR, block_of(edit), received_ns);
        if (timing == BreakTiming::REFUSE) send_revert(*sp, p);
        if (timing != BreakTiming::GO) return;
    }
    apply_half_edit(*sp, c, edit, debit);
}

void BlockHandler::apply_half_edit(Player& sp, const net::BlockChangeC2S& c, const halves::Edit& edit, const Debit& debit) {
    const Pos p = at(c);
    if (!world().set(p, stored(edit.after))) {
        send_revert(sp, p);
        refund(sp, debit);
        return;
    }
    if (!halves::empty(edit.after)) {
        const Text state = halves::to_state(content(), edit.after);
        world().set_raw_state(p, state ? TextView(*state) : std::nullopt);
    }
    const int32_t placed = places(edit) ? block_of(edit) : blocks().AIR;
    const int32_t broken = places(edit) ? blocks().AIR : block_of(edit);
    if (!places(edit)) {
        leave_drops(sp, p, broken, std::nullopt);
        world().drop_torches(p, true);  // half a block does not hold those the whole one did
    }
    queue_outgoing(p, stored(edit.after));
    queue_state_echo(p);
    emit_edit_noise(sp, p, placed, broken);
    if (const auto sound = edit_sound(content(), p, placed, broken)) sounds::send_near(ctx_, *sound, &sp);
}

void BlockHandler::complete_edit(Player& sp, const net::BlockChangeC2S& c, int32_t incoming, int32_t before, const Text& before_state, bool scoop,
                                 const Debit& debit) {
    const Pos p = at(c);
    if (!apply_accepted(sp, c, incoming, before, before_state, debit)) return;  // refused after all, and nobody heard anything
    emit_edit_noise(sp, p, incoming, before);
    if (const auto sound = edit_sound(content(), p, incoming, before)) sounds::send_near(ctx_, *sound, &sp);
    PlayerInventory& has = sp.inventory();
    const int32_t selected = has.selected_hotbar_slot();
    if (scoop) {
        if (is_bucket(has.slot(selected), false) && !fill_bucket(sp, selected)) sync_inventory(sp);
    } else if (incoming == blocks().AIR && id_of(c.was) == blocks().WATER && is_bucket(has.slot(selected), false)) {
        sync_inventory(sp);  // the water had flowed on when he scooped it: his client has filled a bucket
    }
}

// Breaking a block is loud, placing one less so, and water makes no noise.
void BlockHandler::emit_edit_noise(const Player& sp, const Pos& p, int32_t incoming, int32_t before) const {
    const BlockNumbers& b = blocks();
    float loudness;
    if (incoming == b.AIR) {
        loudness = before == b.AIR || before == b.WATER ? 0.0f : SBG_LOUD_BREAK;
    } else {
        loudness = incoming == b.WATER ? 0.0f : SBG_LOUD_PLACE;
    }
    if (minds::Noises* const noises = ctx_.level().place().noises()) noises->make(middle(p), sp.quieted(loudness), 0);
}

// As the client of whoever did it played it. Water makes none.
std::optional<net::SoundEventS2C> BlockHandler::edit_sound(const Content& content, const Pos& p, int32_t incoming, int32_t before) {
    const BlockNumbers& b = content.blocks;
    const bool breaks = incoming == b.AIR;
    const int32_t subject = breaks ? before : incoming;
    if (subject == b.AIR || subject == b.WATER) return std::nullopt;
    return sounds::of_block(subject, breaks ? sounds::BREAK : sounds::PLACE, p);
}

// ---- a layer of snow ----------------------------------------------------------------------------------------------------------------------

// How high snow is to lie where snow is already. A first layer is a block like any other.
void BlockHandler::handle_snow_layer(const PlayerRef& player, const net::SnowLayerC2S& s) {
    if (!ctx_.has_level()) return;
    Player& sp = *player;
    const Pos p{s.x, s.y, s.z};
    const int32_t layers = s.layers;
    if (layers < 0 || layers > 8 || !world().inside(p.y)) return;
    const auto refuse = [&] {
        send_snow_revert(sp, p);
        sync_inventory(sp);
    };
    if (!in_reach(sp, p)) {
        refuse();
    } else if (layers == 0) {
        world().set_snow(p, 0);
    } else if (world().block_there(p) != blocks().SNOW) {
        refuse();
    } else {
        const int32_t added = layers - world().snow(p);
        if (added <= 0) {  // somebody else was first, and nothing was taken from this one
            refuse();
            return;
        }
        // One is placed like a block, and the hand is filled again like then.
        PlayerInventory& has = sp.inventory();
        if (!(added == 1 ? has.debit_one_with_auto_switch(blocks().SNOW).has_value() : has.debit(blocks().SNOW, added))) {
            sync_inventory(sp);
            send_snow_revert(sp, p);
            return;
        }
        world().set_snow(p, layers);
        sounds::send_near(ctx_, sounds::of_block(blocks().SNOW, sounds::PLACE, p), &sp);
    }
}

// ---- undoing it at the client's side ------------------------------------------------------------------------------------------------------

void BlockHandler::refuse_change(Player& sp, const net::BlockChangeC2S& c) {
    send_revert(sp, at(c));
    sync_inventory(sp);
}

void BlockHandler::refuse_snow_layer(Player& sp, const net::SnowLayerC2S& s) {
    const Pos p{s.x, s.y, s.z};
    if (ctx_.has_level() && world().inside(p.y)) send_snow_revert(sp, p);
    sync_inventory(sp);
}

void BlockHandler::send_revert(Player& sp, const Pos& p) const {
    if (!ctx_.has_level() || !world().inside(p.y)) return;
    sp.send(net::BlockChangeS2C{p.x, p.y, p.z, static_cast<int16_t>(world().block_there(p))});
    // The block alone says nothing of what lies in its halves.
    if (halves_at(p)) {
        const Text raw = world().state(p);
        sp.send(net::BlockStateS2C{p.x, p.y, p.z, state::whole(raw ? TextView(*raw) : std::nullopt), 0});
    }
}

void BlockHandler::send_snow_revert(Player& sp, const Pos& p) const {
    const int32_t layers = world().block_there(p) == blocks().SNOW ? world().snow(p) : 0;
    sp.send(net::BlockMetaS2C{p.x >> 4, p.y >> 4, p.z >> 4, net::BlockMetaS2C::SNOW_LAYERS, {(SectionBatch::place(p) << 16) | layers}});
}

void BlockHandler::sync_inventory(Player& sp) const { sp.send(sp.inventory_sync()); }

}  // namespace stonebreak::server
