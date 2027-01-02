// What players do to blocks on a server: what is taken, paid for, given back and refused, how long a break takes, and what everybody is told and in which
// order. Over a made-up world, with clients in this process (server_fakes.hpp).
//   game_server_blocks_test <the engine's library> <the game's resources>
#include "server_fakes.hpp"

#include "game/items.hpp"
#include "game/server/blocks.hpp"
#include "game/server/cube_view.hpp"
#include "game/server/cubes.hpp"
#include "game/server/player_inventory.hpp"
#include "game/server/players.hpp"
#include "game/server/sounds.hpp"

#include <algorithm>
#include <array>

using namespace fakes;
using server::BlockHandler;

namespace {

const Game* game = nullptr;
const BlockNumbers& B() { return game->content().blocks; }
const ItemNumbers& I() { return game->content().items; }
int32_t object(const char* id) { return game->content().block_table().object(id)->number; }

const std::string WATER = "sb_wooden_bucket_water", EMPTY = "sb_wooden_bucket_empty";
constexpr Pos P{0, 64, 2};

// A world with one player in it who can reach P, and the cubes round him in his client.
struct Scene : Listener {
    Server s;
    server::CubeHandler cubes{s.ctx};
    server::PlayerHandler players{s.ctx};
    BlockHandler blocks{s.ctx};
    Client& ann;

    explicit Scene(int32_t mode = SBG_WORLD_DETACHED) : s(*game, mode), ann(s.join(7, {0.5, 64, 0.5})) {
        s.ctx.parts.cubes = &cubes;
        s.ctx.parts.players = &players;
        s.ctx.parts.blocks = &blocks;
        s.level.listen(this);
        hold(ann, {0, 1, 0});
        hold(ann, {0, 2, 0});
    }

    void happened(int32_t what, const Pos& at, int32_t value) override { blocks.happened(what, at, value); }
    void state_changed(const Pos& at) override { blocks.state_changed(at); }

    static void hold(Client& c, const CubePos& cube) { c.player->cube_view().mark_sent(cube, 0, 0, 0); }

    World& world() { return s.level.world(); }
    int32_t at(const Pos& p) { return world().block(p); }
    server::PlayerInventory& has() { return ann.player->inventory(); }

    void edit(const Pos& p, int32_t to, int32_t from, const std::string& state = "", const Client* who = nullptr) {
        const net::BlockChangeC2S c{static_cast<int32_t>(p.x), static_cast<int32_t>(p.y), static_cast<int32_t>(p.z), static_cast<int16_t>(to), static_cast<int16_t>(from), state, 0};
        blocks.handle_block_change((who == nullptr ? ann : *who).player, c, s.level.now);
    }
    void start(const Pos& p) {
        blocks.handle_break_start(ann.player, {static_cast<int32_t>(p.x), static_cast<int32_t>(p.y), static_cast<int32_t>(p.z)}, s.level.now);
    }
    // A break that took long enough for anything.
    void mine(const Pos& p, int32_t from) {
        start(p);
        s.level.now += 60 * SECOND;
        edit(p, B().AIR, from);
    }
    void toggle(const Pos& p) {
        blocks.handle_block_toggle(ann.player, {static_cast<int32_t>(p.x), static_cast<int32_t>(p.y), static_cast<int32_t>(p.z), 0});
    }
    void snow(const Pos& p, int32_t layers) {
        blocks.handle_snow_layer(ann.player, {static_cast<int32_t>(p.x), static_cast<int32_t>(p.y), static_cast<int32_t>(p.z), static_cast<int8_t>(layers), 0});
    }
    // A tick, and all that came of it but the names of states.
    std::vector<Packet> tick() {
        ann.forget();
        blocks.tick();
        std::vector<Packet> all = ann.take();
        std::erase_if(all, [](const Packet& p) { return p.as<net::BlockStateNamesS2C>() != nullptr; });
        return all;
    }

    void hold_in_hand(int32_t slot, const ItemStack& stack) {
        has().set_slot(slot, stack);
        has().select_hotbar_slot(slot);
    }
    void buckets_at(int32_t slot, int32_t count, const std::string& state) { hold_in_hand(slot, {I().WOODEN_BUCKET, count, state}); }
    int32_t buckets(const std::string& state) {
        int32_t n = 0;
        for (int32_t i = 0; i < server::PlayerInventory::TOTAL_SLOTS; i++) {
            const ItemStack& stack = has().slot(i);
            if (!stack.empty() && stack.item == I().WOODEN_BUCKET && stack.state == state) n += stack.count;
        }
        return n;
    }
    void fill_slots(int32_t from, int32_t to) {
        for (int32_t i = from; i < to; i++) has().set_slot(i, {B().STONE, 64, {}});
    }
    size_t syncs() { return ann.take<net::InventorySyncS2C>().size(); }
};

template <class T>
const T* one(const std::vector<Packet>& all, size_t i) {
    return i < all.size() ? all[i].as<T>() : nullptr;
}

// ---- buckets, refunds and what else it costs ------------------------------------------------------------------------------------------------

void pouring_empties_one_bucket() {
    {
        Scene t;
        t.buckets_at(0, 1, WATER);
        t.edit(P, B().WATER, B().AIR);
        CHECK(t.buckets(EMPTY) == 1 && t.buckets(WATER) == 0 && t.at(P) == B().WATER);
    }
    {
        Scene t;
        t.fill_slots(0, 4);
        t.buckets_at(4, 1, WATER);
        t.edit(P, B().WATER, B().AIR);
        CHECK(t.has().slot(4).state == EMPTY && t.buckets(EMPTY) == 1);  // where it was
        t.has().clear();
        t.buckets_at(4, 1, WATER);
        t.edit({1, 64, 2}, B().WATER, B().AIR);
        CHECK(t.has().slot(4).state == EMPTY && t.has().slot(0).empty());  // also with room before it
    }
    {
        Scene t;
        t.buckets_at(0, 2, WATER);
        t.edit(P, B().WATER, B().AIR);
        CHECK(t.buckets(WATER) == 1 && t.buckets(EMPTY) == 1);
    }
    {
        Scene t;  // no room for the empty one
        t.fill_slots(0, server::PlayerInventory::TOTAL_SLOTS);
        t.buckets_at(0, 2, WATER);
        t.edit(P, B().WATER, B().AIR);
        CHECK(t.buckets(WATER) == 1 && t.buckets(EMPTY) == 0);
        CHECK(t.s.level.drops.size() == 1 && t.s.level.drops[0].item == I().WOODEN_BUCKET && t.s.level.drops[0].state == EMPTY);
    }
}

void scooping_fills_one_bucket() {
    for (const int32_t slot : {0, 6}) {
        Scene t;
        t.fill_slots(0, slot);
        t.buckets_at(slot, 1, EMPTY);
        t.world().set(P, B().WATER);
        t.edit(P, B().AIR, B().WATER);
        CHECK(t.buckets(WATER) == 1 && t.buckets(EMPTY) == 0 && t.has().slot(slot).state == WATER && t.at(P) == B().AIR);
    }
    {
        Scene t;
        t.buckets_at(3, 2, EMPTY);
        t.world().set(P, B().WATER);
        t.edit(P, B().AIR, B().WATER);
        CHECK(t.buckets(WATER) == 1 && t.buckets(EMPTY) == 1);
    }
    {
        Scene t;  // a full one takes nothing
        t.buckets_at(0, 1, WATER);
        t.world().set(P, B().WATER);
        t.edit(P, B().AIR, B().WATER);
        CHECK(t.buckets(WATER) == 1 && t.buckets(EMPTY) == 0);
    }
}

void flowing_water_is_not_scooped() {
    {
        Scene t;
        t.buckets_at(0, 1, EMPTY);
        t.world().set(P, B().WATER);
        t.world().set_water(P, 3);
        t.edit(P, B().AIR, B().WATER);
        CHECK(t.buckets(WATER) == 0 && t.buckets(EMPTY) == 1);
        CHECK(t.syncs() == 1);  // his client has filled it
    }
    {
        Scene t;  // a pour into it comes as air and then water
        t.buckets_at(0, 1, WATER);
        t.world().set(P, B().WATER);
        t.world().set_water(P, 5);
        t.edit(P, B().AIR, B().WATER);
        t.edit(P, B().WATER, B().AIR);
        CHECK(t.at(P) == B().WATER && t.buckets(WATER) == 0 && t.buckets(EMPTY) == 1 && t.syncs() == 0);
    }
}

// A server's world whose land at P has not come yet.
void edits_wait_for_their_cube() {
    {
        Scene t(SBG_WORLD_SERVER);
        t.buckets_at(0, 1, EMPTY);
        t.edit(P, B().AIR, B().WATER);
        CHECK(t.buckets(WATER) == 0);
        t.s.level.load(P.cube());
        t.world().set(P, B().WATER);
        t.tick();
        CHECK(t.buckets(WATER) == 1 && t.buckets(EMPTY) == 0 && t.at(P) == B().AIR);
    }
    {
        Scene t(SBG_WORLD_SERVER);
        t.buckets_at(0, 1, EMPTY);
        t.edit(P, B().AIR, B().WATER);
        t.s.level.load(P.cube());
        t.world().set(P, B().WATER);
        const auto sent = t.tick();
        CHECK(sent.size() == 2 && one<net::InventorySyncS2C>(sent, 0) != nullptr);  // what he was sent meanwhile said that it is empty
    }
    {
        Scene t(SBG_WORLD_SERVER);  // never: after 100 ticks he has his water back, and no block of water
        t.buckets_at(0, 1, WATER);
        t.edit(P, B().WATER, B().AIR);
        CHECK(t.buckets(EMPTY) == 1);
        for (int32_t i = 1; i < BlockHandler::RETRY_TTL_TICKS; i++) t.blocks.tick();
        CHECK(t.buckets(EMPTY) == 1 && t.syncs() == 0);
        const std::vector<Packet> last = t.tick();
        CHECK(t.buckets(WATER) == 1 && t.buckets(EMPTY) == 0 && t.has().count_of(B().WATER) == 0);
        CHECK(last.size() == 2 && one<net::BlockChangeS2C>(last, 0) != nullptr && one<net::InventorySyncS2C>(last, 1) != nullptr);
        CHECK(t.tick().empty());
    }
    {
        Scene t(SBG_WORLD_SERVER);  // his pack filled up meanwhile
        t.hold_in_hand(0, {B().STONE, 1, {}});
        t.edit(P, B().STONE, B().AIR);
        t.fill_slots(0, server::PlayerInventory::TOTAL_SLOTS);
        for (int32_t i = 0; i < BlockHandler::RETRY_TTL_TICKS + 5; i++) t.blocks.tick();
        CHECK(t.s.level.drops.size() == 1 && t.s.level.drops[0].item == B().STONE);
    }
    {
        Scene t(SBG_WORLD_SERVER);  // somebody else's block was there
        t.hold_in_hand(0, {B().DIRT, 5, {}});
        t.edit(P, B().DIRT, B().AIR);
        CHECK(t.has().slot(0).count == 4);
        t.s.level.load(P.cube());
        t.world().set(P, B().STONE);
        const auto sent = t.tick();
        CHECK(t.at(P) == B().STONE && t.has().slot(0).count == 5);
        const auto* const back = one<net::BlockChangeS2C>(sent, 0);
        CHECK(back != nullptr && back->block == B().STONE);
    }
    {
        Scene t(SBG_WORLD_SERVER);  // a break is timed from when it came
        t.mine(P, B().STONE);
        t.s.level.load(P.cube());
        t.world().set(P, B().STONE);
        t.blocks.tick();
        CHECK(t.at(P) == B().AIR && t.s.level.broken.size() == 1 && t.s.level.broken[0].block == B().STONE);
    }
    {
        Scene t(SBG_WORLD_SERVER);  // and one that was never begun is no better for having waited
        t.edit(P, B().AIR, B().STONE);
        t.s.level.load(P.cube());
        t.world().set(P, B().STONE);
        CHECK(t.tick().size() == 1 && t.at(P) == B().STONE);
    }
    {
        Scene t(SBG_WORLD_SERVER);  // of another block than he saw: he hears which one, and what he has
        t.mine(P, B().STONE);
        t.s.level.load(P.cube());
        t.world().set(P, B().DIRT);
        const auto sent = t.tick();
        CHECK(t.at(P) == B().DIRT && sent.size() == 2 && one<net::BlockChangeS2C>(sent, 0) != nullptr && one<net::InventorySyncS2C>(sent, 1) != nullptr);
    }
}

void refused_placements_are_given_back() {
    const int32_t torch = game->content().item_table().object("stonebreak:torch")->number;
    {
        Scene t;  // it does not say on which face
        t.has().add(torch, 2);
        t.edit(P, B().TORCH_PLACED, B().AIR);
        CHECK(t.at(P) == B().AIR && t.has().count_of(torch) == 2 && t.has().count_of(B().TORCH_PLACED) == 0 && t.syncs() >= 1);
        CHECK(t.s.level.broken.empty());
        const auto sent = t.tick();
        CHECK(sent.size() == 1 && one<net::BlockChangeS2C>(sent, 0) != nullptr && one<net::BlockChangeS2C>(sent, 0)->block == B().AIR);  // for everybody
    }
    {
        Scene t;
        t.has().add(I().BLUEBERRY, 3);
        t.world().set({0, 63, 2}, B().DIRT);
        t.edit(P, B().BLUEBERRY_BUSH, B().AIR);
        CHECK(t.at(P) == B().AIR && t.has().count_of(I().BLUEBERRY) == 3 && t.syncs() >= 1);
        t.world().set({0, 63, 2}, B().GRASS);
        t.edit(P, B().BLUEBERRY_BUSH, B().AIR);
        CHECK(t.at(P) == B().BLUEBERRY_BUSH && t.has().count_of(I().BLUEBERRY) == 2);
    }
}

void every_block_is_paid_for() {
    Scene t;
    t.s.level.edit_record().cheats = true;
    t.ann.player->game_mode = 1;
    t.hold_in_hand(0, {B().STONE, 1, {}});
    t.has().set_slot(12, {B().STONE, 20, {}});
    t.edit(P, B().STONE, B().AIR);
    CHECK(t.has().slot(0).count == 20 && t.has().slot(12).empty());  // the next stack comes into the hand
    CHECK(!t.world().state(P));
    t.edit({1, 64, 2}, B().DIRT, B().AIR);  // he has none
    CHECK(t.at({1, 64, 2}) == B().AIR && t.syncs() == 1);
    t.hold_in_hand(1, {B().PINE_LEAVES, 4, {}});
    t.edit({2, 64, 2}, B().PINE_LEAVES, B().AIR);
    CHECK(t.world().own_state({2, 64, 2}).has_value() && t.tick().size() == 1);  // marked so that it never decays, which nobody is told
}

void a_block_faces_who_places_it() {
    Scene t;
    t.has().set_slot(0, {B().CHEST, 2, {}});
    t.edit(P, B().CHEST, B().AIR, "^facing=WEST");
    CHECK(state::facing(std::string_view(t.world().state(P).value_or(""))) == facing::WEST);
    t.ann.player->update_state(0.5, 64, 0.5, 90, 0);  // toward +z: its front is authored that way and is not written down
    t.edit({1, 64, 2}, B().CHEST, B().AIR);
    CHECK(state::facing(std::string_view(t.world().state({1, 64, 2}).value_or(""))) == SBG_NONE);
    t.has().set_slot(0, {B().STONE, 1, {}});
    t.edit({2, 64, 2}, B().STONE, B().AIR, "^facing=WEST");
    CHECK(!t.world().state({2, 64, 2}));
}

// ---- snow ------------------------------------------------------------------------------------------------------------------------------------

void a_layer_of_snow_costs_one() {
    Scene t;
    t.world().set(P, B().SNOW);
    t.has().add(B().SNOW, 10);
    t.snow(P, 8);
    CHECK(t.world().snow(P) == 8 && t.has().count_of(B().SNOW) == 3);
    t.snow(P, 4);  // somebody was first
    CHECK(t.world().snow(P) == 8 && t.has().count_of(B().SNOW) == 3);
    const auto sent = t.ann.take();
    const auto* const undone = one<net::BlockMetaS2C>(sent, 0);
    CHECK(undone != nullptr && undone->kind == net::BlockMetaS2C::SNOW_LAYERS && undone->packed == std::vector<int32_t>{(2 << 16) | 8});
    CHECK(sent.size() == 2 && one<net::InventorySyncS2C>(sent, 1) != nullptr);

    t.world().set_snow(P, 1);
    t.snow(P, 8);  // seven more for three
    CHECK(t.world().snow(P) == 1 && t.has().count_of(B().SNOW) == 3 && t.syncs() == 1);
    t.has().clear();
    t.has().set_slot(0, {B().SNOW, 1, {}});
    t.has().set_slot(5, {B().SNOW, 9, {}});
    t.snow(P, 2);
    CHECK(t.world().snow(P) == 2 && t.has().slot(0).count == 9 && t.has().slot(5).empty());

    t.snow(P, 9);
    t.snow(P, -1);
    CHECK(t.world().snow(P) == 2 && t.ann.take().empty());  // not even an answer
    t.tick();
    t.snow(P, 0);  // for nothing, and from whatever block it is
    const auto told = t.tick();
    CHECK(told.size() == 1 && one<net::BlockMetaS2C>(told, 0) != nullptr && one<net::BlockMetaS2C>(told, 0)->packed == std::vector<int32_t>{2 << 16});
    t.snow({0, 64, 3}, 2);  // no snow there
    CHECK(t.syncs() == 1 && t.has().count_of(B().SNOW) == 9);
    t.world().set_snow(P, 5);
    t.ann.player->set_dead(true);  // nobody asks whether he lives
    t.mine(P, B().SNOW);
    CHECK(t.at(P) == B().AIR && t.s.level.drops.size() == 1 && t.s.level.drops[0].count == 1);  // the layers are gone before anybody counts them
}

// ---- two who edit one block -----------------------------------------------------------------------------------------------------------------

void a_placement_never_overwrites() {
    Scene t;
    t.hold_in_hand(0, {B().DIRT, 5, {}});
    for (const int32_t there : {B().STONE, B().FURNACE}) {
        t.world().set(P, there);
        t.ann.forget();
        t.edit(P, B().DIRT, B().AIR);
        CHECK(t.at(P) == there && t.has().slot(0).count == 5);
        const auto sent = t.ann.take();
        CHECK(sent.size() == 2 && one<net::BlockChangeS2C>(sent, 0) != nullptr && one<net::BlockChangeS2C>(sent, 0)->block == there &&
              one<net::InventorySyncS2C>(sent, 1) != nullptr);
    }
    t.world().set(P, B().WATER);
    t.edit(P, B().DIRT, B().WATER);
    CHECK(t.at(P) == B().DIRT && t.has().slot(0).count == 4);
}

void a_block_drops_once() {
    Scene t;
    t.world().set(P, B().STONE);
    t.mine(P, B().STONE);
    CHECK(t.at(P) == B().AIR && t.s.level.broken.size() == 1);
    t.edit(P, B().AIR, B().STONE);  // another one had not seen it go
    t.edit(P, B().AIR, B().LEAVES);
    CHECK(t.s.level.broken.size() == 1);
    t.world().set(P, B().DIRT);
    t.ann.forget();
    t.mine(P, B().STONE);  // it is another block by now, or a better one was claimed
    CHECK(t.at(P) == B().DIRT && t.s.level.broken.size() == 1 && t.ann.take<net::BlockChangeS2C>().size() == 1);
    t.mine(P, B().AIR);  // he does not say what he saw
    CHECK(t.at(P) == B().AIR && t.s.level.broken.size() == 2 && t.s.level.broken[1].block == B().DIRT);
}

void what_is_inside_drops_once() {
    Scene t;
    t.has().add(B().FURNACE, 1);
    t.edit(P, B().FURNACE, B().AIR);
    const auto furnace = t.s.level.containers().find(SBG_FURNACE, P);
    CHECK(furnace != nullptr);
    if (!furnace) return;
    furnace->set(0, {B().SAND, 3, {}});
    t.mine(P, B().FURNACE);
    const auto sand = [&] { return std::ranges::count_if(t.s.level.drops, [](const ItemStack& s) { return s.item == B().SAND && s.count == 3; }); };
    CHECK(t.at(P) == B().AIR && sand() == 1 && !t.s.level.containers().find(SBG_FURNACE, P));
    t.edit(P, B().AIR, B().FURNACE);
    CHECK(sand() == 1);
}

// ---- how long a break takes -----------------------------------------------------------------------------------------------------------------

int64_t stone_takes(int32_t tool = 0) { return static_cast<int64_t>(static_cast<double>(mining::seconds(game->content(), tool, B().STONE)) * 1e9); }
constexpr Pos stone_at(int64_t x) { return {x, 64, 0}; }

void a_break_needs_its_start_and_its_time() {
    const int64_t takes = stone_takes(), begun = 10 * SECOND;
    CHECK(takes > 2 * BlockHandler::BREAK_TOLERANCE_NS);
    Scene t;
    int64_t& now = t.s.level.now;
    const auto lay = [&](int64_t x) { t.world().set(stone_at(x), B().STONE); };
    const auto finish = [&](int64_t x) { t.edit(stone_at(x), B().AIR, B().STONE); };
    lay(1);
    lay(2);
    finish(1);
    CHECK(t.at(stone_at(1)) == B().STONE);  // never begun
    t.start(stone_at(2));
    now += 60 * SECOND;
    finish(1);
    CHECK(t.at(stone_at(1)) == B().STONE);  // another one was
    now = begun + 100 * SECOND;
    t.start(stone_at(1));
    now += takes - BlockHandler::BREAK_TOLERANCE_NS;
    finish(1);
    CHECK(t.at(stone_at(1)) == B().AIR);
    t.tick();

    t.hold_in_hand(0, {I().STONE_PICKAXE, 1, {}});
    CHECK(stone_takes(I().STONE_PICKAXE) < takes);
    t.start(stone_at(2));
    now += stone_takes(I().STONE_PICKAXE);
    finish(2);
    CHECK(t.at(stone_at(2)) == B().AIR && t.s.level.broken.back().tool == I().STONE_PICKAXE);

    t.world().set({40, 64, 0}, B().STONE);
    t.start({40, 64, 0});  // out of reach, and then he walks there
    t.ann.player->update_state(40.5, 64, 0.5, 0, 0);
    now += 60 * SECOND;
    t.edit({40, 64, 0}, B().AIR, B().STONE);
    CHECK(t.at({40, 64, 0}) == B().STONE);
}

void an_early_break_waits() {
    const int64_t takes = stone_takes(), begun = 10 * SECOND;
    Scene t;
    int64_t& now = t.s.level.now;
    for (int64_t x = 1; x <= 2; x++) t.world().set(stone_at(x), B().STONE);
    const auto tick_at = [&](int64_t when) {
        now = when;
        t.blocks.tick();
    };
    t.start(stone_at(1));
    now = begun + 1;
    t.edit(stone_at(1), B().AIR, B().STONE);
    now = begun + 2;
    t.start(stone_at(2));  // its time begins when the first one is done
    tick_at(begun + takes - BlockHandler::BREAK_TOLERANCE_NS - 1);
    CHECK(t.at(stone_at(1)) == B().STONE);
    tick_at(begun + takes - BlockHandler::BREAK_TOLERANCE_NS);
    CHECK(t.at(stone_at(1)) == B().AIR);
    now = begun + takes + 3;
    t.edit(stone_at(2), B().AIR, B().STONE);
    tick_at(begun + takes + 4);
    CHECK(t.at(stone_at(2)) == B().STONE);
    tick_at(begun + 2 * takes);
    CHECK(t.at(stone_at(2)) == B().AIR);
}

void few_breaks_may_wait() {
    Scene t;
    for (int64_t x = 1; x <= BlockHandler::MAX_DEFERRED_BREAKS + 1; x++) {
        t.world().set(stone_at(x), B().STONE);
        t.s.level.now += x;
        t.start(stone_at(x));
        t.edit(stone_at(x), B().AIR, B().STONE);
    }
    CHECK(t.ann.take<net::BlockChangeS2C>().size() == 1);  // the last one was refused
    t.world().set(stone_at(1), B().DIRT);  // and another block came where the first one was
    t.s.level.now += 100 * stone_takes();
    t.blocks.tick();
    CHECK(t.at(stone_at(1)) == B().DIRT);
    for (int64_t x = 2; x <= BlockHandler::MAX_DEFERRED_BREAKS; x++) CHECK(t.at(stone_at(x)) == B().AIR);
    CHECK(t.at(stone_at(BlockHandler::MAX_DEFERRED_BREAKS + 1)) == B().STONE);

    t.start(stone_at(5));
    t.edit(stone_at(5), B().AIR, B().STONE);
    t.s.ctx.remove(*t.ann.player);  // who has left breaks nothing
    t.s.level.now += 100 * stone_takes();
    t.blocks.tick();
    CHECK(t.at(stone_at(5)) == B().STONE);
}

void who_may_break_at_once_and_who_not_at_all() {
    Scene t;
    t.world().set(stone_at(1), B().BEDROCK);
    t.mine(stone_at(1), B().BEDROCK);
    CHECK(t.at(stone_at(1)) == B().BEDROCK);
    t.start({0, 64, 1});  // of the block he had begun nothing came
    t.world().set(stone_at(1), B().STONE);
    t.ann.player->game_mode = 1;
    t.edit(stone_at(1), B().AIR, B().STONE);
    CHECK(t.at(stone_at(1)) == B().STONE);  // not where there are no cheats
    t.s.level.edit_record().cheats = true;
    t.edit(stone_at(1), B().AIR, B().STONE);
    CHECK(t.at(stone_at(1)) == B().AIR);

    Client& ben = t.s.connect(8);  // he has not said where he is
    ben.player->inventory().set_slot(0, {B().DIRT, 5, {}});
    const Pos near{1, 1, 0};
    t.edit(near, B().DIRT, B().AIR, "", &ben);
    CHECK(t.at(near) == B().AIR && ben.player->inventory().slot(0).count == 5);
}

// ---- two halves in a cell -----------------------------------------------------------------------------------------------------------------------

struct Halves : Scene {
    static constexpr Pos C{2, 64, 1};
    void lay(const sbg_half& h) {
        world().set(C, h.low != 0 ? h.low : h.high);
        const Text state = halves::to_state(game->content(), h);
        world().set_raw_state(C, state ? TextView(*state) : std::nullopt);
    }
    bool is(const sbg_half& h) {
        const Text raw = world().state(C);
        const auto there = halves::of(game->content(), at(C), raw ? TextView(*raw) : std::nullopt);
        return there && halves::same(*there, h);
    }
    void send(const sbg_half& before, const sbg_half& after) {
        const auto block = [](const sbg_half& h) { return h.low != 0 ? h.low : h.high; };
        edit(C, block(after), block(before), halves::to_text({before, after}));
    }
    void begin() {
        start(C);
        s.level.now += 60 * SECOND;
    }
    std::vector<int32_t> fell() {
        std::vector<int32_t> out;
        for (const ItemStack& s1 : s.level.drops) {
            for (int32_t i = 0; i < s1.count; i++) out.push_back(s1.item);
        }
        return out;
    }
};

void slabs_share_a_cell() {
    const int32_t oak = object("stonebreak:oak_slab"), brick = object("stonebreak:brick_slab");
    const sbg_half low{1, oak, 0}, mixed{1, oak, brick}, high{1, 0, brick}, pair{1, oak, oak};
    {
        Halves t;
        t.lay(low);
        t.hold_in_hand(0, {brick, 5, {}});
        t.send(low, mixed);
        CHECK(t.is(mixed) && t.has().slot(0).count == 4 && t.fell().empty());
        const auto sent = t.tick();
        CHECK(sent.size() == 2 && one<net::BlockChangeS2C>(sent, 0) != nullptr && one<net::BlockStateS2C>(sent, 1) != nullptr);
    }
    {
        Halves t;
        t.lay(low);
        t.hold_in_hand(0, {oak, 5, {}});
        t.send(low, mixed);  // he has no brick
        const auto first = t.ann.take<net::BlockStateS2C>();
        CHECK(t.is(low) && first.size() == 1 && first[0].state == "^");
        t.lay(mixed);  // somebody was first
        t.send(low, pair);
        const auto second = t.ann.take<net::BlockStateS2C>();
        CHECK(t.is(mixed) && t.has().slot(0).count == 5 && second.size() == 1 && second[0].state == *halves::to_state(game->content(), mixed) + "^");
    }
    {
        Halves t;
        t.lay(mixed);
        t.send(mixed, low);
        CHECK(t.is(mixed));  // never begun
        t.begin();
        t.edit(Halves::C, B().AIR, oak);  // he saw one alone
        CHECK(t.is(mixed));
        t.send(mixed, low);
        CHECK(t.is(low) && t.fell() == std::vector<int32_t>{brick});
        t.lay(mixed);
        t.begin();
        t.send(mixed, high);
        CHECK(t.is(high) && t.fell() == (std::vector<int32_t>{brick, oak}));
        t.begin();
        t.edit(Halves::C, B().AIR, brick);
        CHECK(t.at(Halves::C) == B().AIR && t.fell() == (std::vector<int32_t>{brick, oak, brick}));
    }
    {
        Halves t;
        t.lay(pair);
        t.begin();
        t.edit(Halves::C, B().AIR, oak);
        CHECK(t.at(Halves::C) == B().AIR && t.fell() == (std::vector<int32_t>{oak, oak}));
        t.lay(mixed);  // too early: it waits
        t.start(Halves::C);
        t.send(mixed, low);
        CHECK(t.is(mixed) && t.fell().size() == 2);
        t.s.level.now += 60 * SECOND;
        t.blocks.tick();
        CHECK(t.is(low) && t.fell().size() == 3);
    }
    {
        Halves t;  // he says in which half; anything else he says counts for nothing
        t.hold_in_hand(0, {oak, 5, {}});
        t.edit(Halves::C, oak, B().AIR, "half=top");
        CHECK(t.is({1, 0, oak}));
        for (const std::string& says : {std::string(), *halves::to_state(game->content(), mixed)}) {
            t.world().set(Halves::C, B().AIR);
            t.edit(Halves::C, oak, B().AIR, says);
            CHECK(t.is(low));
        }
        CHECK(t.has().slot(0).count == 2);
    }
    {
        Halves t;  // a torch on a whole one falls when it is halved
        t.lay(mixed);
        const Pos above{Halves::C.x, Halves::C.y + 1, Halves::C.z};
        t.world().set(above, B().TORCH_PLACED, false, torch::to_state(*torch::on(0, 1, 0)).c_str(), nullptr);
        CHECK(t.at(above) == B().TORCH_PLACED);
        t.begin();
        t.send(mixed, low);
        CHECK(t.at(above) == B().AIR);
    }
}

void walls_share_a_cell() {
    const int32_t oak = object("stonebreak:oak_wall"), brick = object("stonebreak:brick_wall");
    for (const int32_t axis : {0, 2}) {
        Halves t;
        const sbg_half high{axis, 0, oak}, mixed{axis, brick, oak};
        t.lay(high);
        t.hold_in_hand(0, {brick, 5, {}});
        t.send(high, mixed);
        CHECK(t.is(mixed) && t.has().slot(0).count == 4);
        t.begin();
        t.send(mixed, high);
        CHECK(t.is(high) && t.fell() == std::vector<int32_t>{brick});
        t.lay({axis, oak, oak});
        t.begin();
        t.edit(Halves::C, B().AIR, oak);
        CHECK(t.at(Halves::C) == B().AIR && t.fell() == (std::vector<int32_t>{brick, oak, oak}));
    }
}

// ---- a click on a block -------------------------------------------------------------------------------------------------------------------------

void a_stalagmite_grows_with_water() {
    Scene t;
    t.world().set(P, B().LIMESTONE_STALAGMITE, false, stalagmite::to_state(stalagmite::make(1, false, 0)).c_str(), nullptr);
    t.toggle(P);
    CHECK(t.at({0, 65, 2}) == B().AIR && t.syncs() == 1);  // no bucket
    t.buckets_at(0, 1, WATER);
    t.toggle(P);
    CHECK(t.at({0, 65, 2}) == B().LIMESTONE_STALAGMITE && t.buckets(WATER) == 0 && t.buckets(EMPTY) == 1);
    const auto sent = t.tick();
    CHECK(sent.size() == 3 && one<net::BlockChangeS2C>(sent, 0) != nullptr && one<net::BlockStateS2C>(sent, 1) != nullptr &&
          one<net::BlockStateS2C>(sent, 1)->y == 65 && one<net::BlockStateS2C>(sent, 2) != nullptr && one<net::BlockStateS2C>(sent, 2)->y == 64);
    t.toggle(P);
    CHECK(t.at({0, 66, 2}) == B().AIR && t.syncs() == 1);
    t.mine({0, 65, 2}, B().LIMESTONE_STALAGMITE);  // any cell of it takes all of it, for one
    CHECK(t.at(P) == B().AIR && t.at({0, 65, 2}) == B().AIR && t.s.level.broken.size() == 1);
}

void a_door_goes_out_at_once() {
    Scene t;
    t.has().add(B().OAK_DOOR, 1);
    t.edit(P, B().OAK_DOOR, B().AIR);
    const auto placed = t.tick();
    const auto* const echo = one<net::BlockStateS2C>(placed, 1);
    CHECK(one<net::BlockChangeS2C>(placed, 0) != nullptr && echo != nullptr && echo->state == t.world().own_state(P).value_or("") + "^");
    const Pos beside{0, 64, 3};
    Client& ben = t.s.join(8, {300, 64, 0});  // also who is far away
    t.toggle(P);
    const auto opened = ben.take<net::BlockStateS2C>();
    CHECK(opened.size() == 1 && opened[0].state == t.world().own_state(P) && door::parse(std::string_view(opened[0].state)).open != 0 && opened[0].ack == 0);
    CHECK(t.tick().empty() && t.at(beside) == B().AIR);
}

void a_fire_and_a_rack_take_food() {
    Scene t;
    const int32_t raw = [] {
        for (const sbg_item& i : game->content().item_table().rows) {
            if (accepts(game->content(), SBG_MEAT_RACK, i.number)) return i.number;
        }
        return 0;
    }();
    CHECK(raw != 0);
    t.has().add(B().MEAT_RACK, 1);
    t.edit(P, B().MEAT_RACK, B().AIR);
    t.tick();
    t.hold_in_hand(3, {raw, 3, {}});
    t.toggle(P);
    const auto rack = t.s.level.containers().find(SBG_MEAT_RACK, P);
    CHECK(rack != nullptr && !rack->empty() && t.has().held().count < 3);
    const auto told = t.tick();
    CHECK(told.size() == 1 && one<net::BlockStateS2C>(told, 0) != nullptr && one<net::BlockStateS2C>(told, 0)->state.starts_with("meat_rack:grid="));
    t.has().set_slot(3, {});
    while (rack != nullptr && !rack->empty()) t.toggle(P);
    CHECK(t.has().count_of(raw) == 3);

    int32_t cooks = 0;
    for (const sbg_item& i : game->content().item_table().rows) {
        if (t.s.level.smelter().of({i.number, 1, {}}) != nullptr) cooks = i.number;
    }
    CHECK(cooks != 0);
    const Pos fire{1, 64, 2};
    t.has().clear();
    t.has().add(B().CAMPFIRE, 1);
    t.edit(fire, B().CAMPFIRE, B().AIR);
    t.ann.forget();
    t.hold_in_hand(0, {cooks, SBG_FIRE_SPOTS + 1, {}});
    for (int32_t i = 0; i < SBG_FIRE_SPOTS; i++) t.toggle(fire);
    CHECK(t.has().held().count == 1 && t.syncs() == 0);
    t.toggle(fire);  // full
    CHECK(t.has().held().count == 1 && t.syncs() == 1);
}

void a_hoe_tills_and_a_bush_is_picked() {
    Scene t;
    t.world().set(P, B().GRASS);
    t.hold_in_hand(0, {I().WOODEN_HOE, 1, {}});
    Client& ben = t.s.join(8, {4.5, 64, 0.5});
    t.toggle(P);
    const auto heard = ben.take<net::SoundEventS2C>();
    CHECK(t.at(P) == B().TILLED_DIRT && heard.size() == 1 && heard[0].event == "break" && heard[0].subject_id == B().TILLED_DIRT);
    CHECK(t.ann.take<net::SoundEventS2C>().empty());

    const Pos bush{0, 65, 3};
    t.world().set({0, 64, 3}, B().GRASS);
    t.world().set(bush, B().BLUEBERRY_BUSH, false, plants::bush_state({6, -1}, false).c_str(), nullptr);
    t.tick();
    t.toggle(bush);
    CHECK(t.at(bush) == B().BLUEBERRY_BUSH && t.s.level.broken.size() == 1 && !t.s.level.drops.empty() && t.s.level.drops[0].item == I().BLUEBERRY);
    const auto told = t.tick();
    CHECK(told.size() == 1 && one<net::BlockStateS2C>(told, 0) != nullptr);
    t.toggle(bush);  // nothing on it now
    CHECK(t.s.level.broken.size() == 1);
}

// ---- what everybody is told ----------------------------------------------------------------------------------------------------------------------

void blocks_go_before_water_and_states() {
    Scene t;
    const Pos water{1, 63, 1};
    t.world().set(water, B().WATER);
    t.world().set_water(water, 5);
    t.has().add(B().WATER, 1);
    t.edit(water, B().AIR, B().WATER);
    t.edit(water, B().WATER, B().AIR);
    const auto sent = t.tick();
    const auto* const change = one<net::BlockChangeS2C>(sent, 0);
    const auto* const level = one<net::BlockMetaS2C>(sent, 1);
    CHECK(sent.size() == 2 && change != nullptr && change->block == B().WATER && change->y == 63 && level != nullptr);
    CHECK(level != nullptr && level->kind == net::BlockMetaS2C::WATER_LEVEL && level->section_y == 3 && level->packed == std::vector<int32_t>{((1 << 8) | (15 << 4) | 1) << 16});

    const Pos bench{5, 64, 5};
    t.world().set(bench, B().WORKBENCH);
    t.world().set_state(bench, "workbench:grid=");
    t.blocks.queue_state_echo(bench);
    t.blocks.queue_state_echo({7, 64, 5});  // nothing there by now
    t.blocks.queue_state_echo(bench);
    t.has().add(B().STONE, 1);
    t.edit({6, 64, 5}, B().STONE, B().AIR);
    const auto second = t.tick();
    const auto* const echo = one<net::BlockStateS2C>(second, 1);
    CHECK(second.size() == 2 && one<net::BlockChangeS2C>(second, 0) != nullptr && echo != nullptr && echo->state == "workbench:grid=^" && echo->x == 5);
}

void changes_go_to_those_who_have_the_cube() {
    Scene t;
    t.has().add(B().STONE, 4);
    t.ann.player->update_state(31.5, 64, 2.5, 0, 0);
    t.edit({33, 64, 2}, B().STONE, B().AIR);
    t.edit({30, 64, 2}, B().STONE, B().AIR);
    CHECK(t.at({33, 64, 2}) == B().STONE);
    const auto sent = t.tick();
    CHECK(sent.size() == 1 && one<net::BlockChangeS2C>(sent, 0) != nullptr && one<net::BlockChangeS2C>(sent, 0)->x == 30);
}

void sections_keep_their_order() {
    Scene t;
    // Two sections, the later one touched first; in one of them so many that they are looked up, and some twice.
    t.blocks.on_server_block_change({20, 70, 3}, B().DIRT);
    for (int64_t x = 0; x < 16; x++) {
        for (int64_t z = 0; z < 2; z++) t.blocks.on_server_block_change({x, 66, z}, B().STONE);
    }
    t.blocks.on_server_block_change({0, 66, 0}, B().AIR);
    t.blocks.on_server_block_change({15, 66, 1}, B().DIRT);
    const auto sent = t.tick();
    const auto* const many = one<net::MultiBlockChangeS2C>(sent, 1);
    CHECK(sent.size() == 2 && one<net::BlockChangeS2C>(sent, 0) != nullptr && one<net::BlockChangeS2C>(sent, 0)->x == 20 && many != nullptr);
    if (many == nullptr) return;
    CHECK(many->section_x == 0 && many->section_y == 4 && many->packed.size() == 32);
    CHECK(many->packed[0] == ((2 << 4) << 16 | B().AIR) && many->packed[1] == (((2 << 4) | 1) << 16 | B().STONE));
    CHECK(many->packed[31] == (((15 << 8) | (2 << 4) | 1) << 16 | B().DIRT));
}

void a_flood_is_sent_as_cubes() {
    Scene t;
    const auto blocks_told = [&] {
        size_t n = 0;
        for (const Packet& p : t.tick()) {
            if (const auto* many = p.as<net::MultiBlockChangeS2C>()) n += many->packed.size();
            if (p.as<net::BlockChangeS2C>() != nullptr) n++;
        }
        return n;
    };
    for (int64_t i = 0; i < BlockHandler::MAX_SIM_EDITS_PER_TICK + 10; i++) t.blocks.on_server_block_change({i & 31, 64 + (i >> 10), (i >> 5) & 31}, B().STONE);
    CHECK(blocks_told() == BlockHandler::MAX_SIM_EDITS_PER_TICK);
    t.blocks.on_server_block_change(P, B().STONE);
    CHECK(blocks_told() == 1);  // each tick begins anew
}

void echoes_say_what_they_answer() {
    Scene t;
    Client& ben = t.s.join(8, {0.5, 64, 0.5});
    const Pos other{1, 64, 1};
    for (const Pos& p : {P, other}) t.world().set(p, B().CHEST, false, "chest:grid=", nullptr);
    t.tick();
    ben.forget();
    t.ann.player->record_slot_intent(P, 41);
    t.ann.player->record_slot_intent(P, 42);
    t.blocks.queue_state_echo(P);
    t.blocks.queue_state_echo(other);
    t.blocks.tick();
    const auto hers = t.ann.take<net::BlockStateS2C>(), his = ben.take<net::BlockStateS2C>();
    CHECK(hers.size() == 2 && his.size() == 2);
    if (hers.size() != 2 || his.size() != 2) return;
    CHECK(hers[0].ack == 42 && his[0].ack == 0 && hers[0].state == his[0].state && hers[1].ack == 0 && his[1].ack == 0 && hers[1].x == 1);
}

void facings_and_lids_are_told() {
    Scene t;
    Client& ben = t.s.join(8, {300, 64, 0});
    Containers& containers = t.s.level.containers();
    const auto echo = [&] {
        t.blocks.tick();
        const auto all = ben.take<net::BlockStateS2C>();
        return all.size() == 1 ? all[0].state : std::string("not one");
    };
    t.world().set(P, B().CHEST);
    containers.placed(SBG_CHEST, P);
    t.world().set_facing(P, facing::WEST);
    const std::string placed = echo();
    CHECK(placed.starts_with("chest:grid=") && state::get(std::string_view(placed), "facing") == "WEST");
    containers.view_chest(P, 7, true);
    const std::string open = echo();
    CHECK(state::get(std::string_view(open), "anim") == "Open" && state::get(std::string_view(open), "facing") == "WEST" && containers.viewers(P) == 1);
    containers.view_chest(P, 7, false);
    CHECK(state::get(std::string_view(echo()), "anim") == "Closed");
    containers.view_chest(P, 7, true);
    echo();
    containers.leave_chests(7);  // he was gone with it open
    CHECK(state::get(std::string_view(echo()), "anim") == "Closed" && containers.viewers(P) == 0);
}

// ---- sounds ----------------------------------------------------------------------------------------------------------------------------------------

void edits_are_heard_by_the_others() {
    const Content& c = game->content();
    const auto sound = [&](int32_t to, int32_t from) { return BlockHandler::edit_sound(c, {1, 2, 3}, to, from); };
    const auto broken = sound(B().AIR, B().STONE), placed = sound(B().DIRT, B().AIR);
    CHECK(broken && broken->subject_id == B().STONE && broken->event == "break" && broken->x == 1.5 && broken->y == 2.5 && broken->z == 3.5);
    CHECK(placed && placed->subject_id == B().DIRT && placed->event == "place");
    CHECK(!sound(B().AIR, B().WATER) && !sound(B().WATER, B().AIR) && !sound(B().AIR, B().AIR));

    Scene t;
    Client& ben = t.s.join(8, {4.5, 64, 0.5});
    Client& far = t.s.join(9, {400, 64, 0.5});
    const auto heard = [&](Client& who) {
        std::vector<std::string> out;
        for (const auto& s : who.take<net::SoundEventS2C>()) out.push_back(s.event + std::to_string(s.subject_id));
        return out;
    };
    t.world().set(P, B().STONE);
    t.mine(P, B().STONE);
    CHECK(heard(ben) == std::vector<std::string>{"break" + std::to_string(B().STONE)} && heard(t.ann).empty() && heard(far).empty());
    t.world().set(P, B().SNOW);
    t.hold_in_hand(0, {B().SNOW, 4, {}});
    t.snow(P, 2);
    CHECK(heard(ben) == std::vector<std::string>{"place" + std::to_string(B().SNOW)} && heard(t.ann).empty());
    CHECK(server::sounds::in_range({0, 0, 0}, {48, 0, 0}) && !server::sounds::in_range({0, 0, 0}, {48, 1, 0}));
}

void mining_is_heard() {
    Scene t;
    Client& ben = t.s.join(8, {4.5, 64, 0.5});
    int64_t& now = t.s.level.now;
    const auto hits = [&](Client& who) {
        t.blocks.tick();
        return std::ranges::count_if(who.take<net::SoundEventS2C>(), [](const net::SoundEventS2C& s) { return s.event == "hit"; });
    };
    const auto mining = [&](bool on) { t.ann.player->set_movement_flags(static_cast<int16_t>(on ? net::player_flags::MINING : 0)); };
    t.world().set(P, B().STONE);
    mining(true);
    CHECK(hits(ben) == 0);  // he has begun nothing
    t.start(P);
    CHECK(hits(ben) == 1);
    now += 100 * MILLI;
    CHECK(hits(ben) == 0);
    now += BlockHandler::MINING_HIT_INTERVAL_NS - 100 * MILLI;
    CHECK(hits(ben) == 1 && t.ann.take<net::SoundEventS2C>().empty());
    mining(false);
    now += SECOND;
    CHECK(hits(ben) == 0);
    mining(true);
    t.edit(P, B().AIR, B().STONE);
    now += stone_takes();
    t.blocks.tick();
    CHECK(t.at(P) == B().AIR && hits(ben) == 0);
    CHECK(!BlockHandler::makes_mining_hits(game->content(), B().BEDROCK) && !BlockHandler::makes_mining_hits(game->content(), B().AIR));
}

}  // namespace

int main(int, char** argv) {
    const Game all(argv[1], argv[2]);
    game = &all;
    pouring_empties_one_bucket();
    scooping_fills_one_bucket();
    flowing_water_is_not_scooped();
    edits_wait_for_their_cube();
    refused_placements_are_given_back();
    every_block_is_paid_for();
    a_block_faces_who_places_it();
    a_layer_of_snow_costs_one();
    a_placement_never_overwrites();
    a_block_drops_once();
    what_is_inside_drops_once();
    a_break_needs_its_start_and_its_time();
    an_early_break_waits();
    few_breaks_may_wait();
    who_may_break_at_once_and_who_not_at_all();
    slabs_share_a_cell();
    walls_share_a_cell();
    a_stalagmite_grows_with_water();
    a_door_goes_out_at_once();
    a_fire_and_a_rack_take_food();
    a_hoe_tills_and_a_bush_is_picked();
    blocks_go_before_water_and_states();
    changes_go_to_those_who_have_the_cube();
    sections_keep_their_order();
    a_flood_is_sent_as_cubes();
    echoes_say_what_they_answer();
    facings_and_lids_are_told();
    edits_are_heard_by_the_others();
    mining_is_heard();
    return report();
}
