// What players have and do with it at the server: inventory-steps.txt, which ServerInventoryRecordingTest writes with the Java server, step by step; then
// tosses, food, pickups, deaths, chests and furnaces with two players, what somebody who is held may do, old workbenches, and crafting.
//   game_server_goods_test <the engine's library> <the game's resources> <the folder of inventory-steps.txt>
#include "server_fakes.hpp"

#include "game/java.hpp"
#include "game/net/entity.hpp"
#include "game/net/vehicle.hpp"
#include "game/server/blocks.hpp"
#include "game/server/container_actions.hpp"
#include "game/server/crafting.hpp"
#include "game/server/entities.hpp"
#include "game/server/held_intents.hpp"
#include "game/server/player_inventory.hpp"
#include "game/server/players.hpp"
#include "game/things/thing.hpp"
#include "game/vehicles/seats.hpp"

#include <cmath>
#include <fstream>
#include <functional>

namespace {

using namespace fakes;
using server::ContainerActions;
using server::CraftingHandler;
using server::Player;
using server::PlayerHandler;
using server::PlayerInventory;
using server::SlotClick;
using Click = net::ContainerActionC2S;
using State = std::optional<std::string>;

const std::string WATER = "sb_wooden_bucket_water", EMPTY = "sb_wooden_bucket_empty";

std::string token(const Content& c, const ItemStack& s) { return stacks::encode(c, s); }

// ---- The steps Java wrote down ---------------------------------------------------------------------------------------------------------------------

struct Steps {
    const Content& content;
    const Smelter& smelter;
    PlayerInventory inventory{content};
    std::shared_ptr<Holder> furnace = make_holder(content, SBG_FURNACE, {1, 64, 1});
    std::shared_ptr<Holder> chest = make_holder(content, SBG_CHEST, {3, 64, 1});
    std::vector<std::string> places = all();

    Steps(const Content& c, const Smelter& s) : content(c), smelter(s) {}

    std::vector<std::string> all() const {
        std::vector<std::string> out;
        const std::string text = inventory.encode();
        for (const std::string_view part : java::split_all(text, '|')) out.emplace_back(part);
        for (const auto& block : {furnace, chest}) {
            for (const ItemStack& s : block->stacks()) out.push_back(token(content, s));
        }
        return out;
    }

    // The answer and every place that is another one now.
    std::string run(const std::string& step) {
        std::vector<std::string_view> words = java::split(step, ' ');
        std::string out = answer(words);
        std::vector<std::string> now = all();
        for (size_t i = 0; i < now.size(); i++) {
            if (now[i] != places[i]) out += " " + std::to_string(i) + "=" + (now[i] == "B:0:0" ? "-" : now[i]);
        }
        places = std::move(now);
        return out;
    }

    static std::string yes(bool v) { return v ? "yes" : "no"; }
    std::string maybe(const std::optional<ItemStack>& s) const { return s ? token(content, *s) : "none"; }
    static State state(std::string_view word) { return word == "none" ? State() : State(word == "blank" ? std::string_view() : word); }

    std::string answer(const std::vector<std::string_view>& s) {
        const auto n = [&](size_t i) { return java::parse_int(s.at(i)).value_or(0); };
        const auto stack = [&](size_t i) { return stacks::decode(content, s.at(i)); };
        const std::string_view what = s[0];
        if (what == "slot") return inventory.set_slot(n(1), stack(2)), ".";
        if (what == "worn") return inventory.set_equipment(n(1), stack(2)), ".";
        if (what == "cursor") return inventory.set_carried(stack(1)), ".";
        if (what == "furnace") return furnace->set(n(1), stack(2)), ".";
        if (what == "chest") return chest->set(n(1), stack(2)), ".";
        if (what == "select") return yes(inventory.select_hotbar_slot(n(1)));
        if (what == "count") return std::to_string(inventory.count_of(n(1)));
        if (what == "debit") return yes(inventory.debit(n(1), n(2)));
        if (what == "toss") return maybe(inventory.debit_stack(n(1), n(2)));
        if (what == "toss-state") return maybe(inventory.debit_stack(n(1), n(2), state(s.at(3))));
        if (what == "eat") return yes(inventory.consume_held_food(n(1)));
        if (what == "place") return maybe(inventory.debit_one_with_auto_switch(n(1)));
        if (what == "add") return std::to_string(inventory.add(n(1), n(2), state(s.at(3))));
        if (what == "room") return std::to_string(inventory.room_for(n(1), n(2), state(s.at(3))));
        if (what == "refund") return std::to_string(inventory.add_to_selected_first(n(1), state(s.at(2))));
        if (what == "saved") {
            std::string out;
            for (const ItemStack& one : inventory.persisted_slots()) out += (out.empty() ? "" : "|") + token(content, one);
            return out;
        }
        if (what == "click") {
            Click a;
            a.container_kind = static_cast<int8_t>(n(2));
            a.region = static_cast<int8_t>(n(3));
            a.slot = static_cast<int8_t>(n(4));
            a.origin_region = static_cast<int8_t>(n(5));
            a.origin_slot = static_cast<int8_t>(n(6));
            a.action = static_cast<int8_t>(n(7));
            a.count = static_cast<int16_t>(n(8));
            const auto block = [&]() -> std::shared_ptr<Holder> {
                if (n(1) == 1) return nullptr;
                return a.container_kind == Click::FURNACE ? furnace : a.container_kind == Click::CHEST ? chest : nullptr;
            };
            SlotClick click(content, inventory, a, block, &smelter);
            try {
                return yes(click.allowed() && click.act());
            } catch (const Error&) {
                return "failed";
            }
        }
        return "?";
    }
};

void as_java_does_it(const Game& game, const Smelter& smelter, const std::string& folder) {
    std::ifstream file(folder + "/inventory-steps.txt");
    std::unique_ptr<Steps> steps;
    std::string line;
    int32_t number = 0, wrong = 0;
    while (std::getline(file, line)) {
        number++;
        const std::string step = line.substr(0, line.find(" >"));
        if (step == "new") {
            steps = std::make_unique<Steps>(game.content(), smelter);
            continue;
        }
        const std::string mine = step + " > " + steps->run(step);
        CHECK(mine == line);
        if (mine != line && ++wrong <= 5) std::fprintf(stderr, "  line %d\n  java  %s\n  here  %s\n", number, line.c_str(), mine.c_str());
        if (wrong > 20) return;  // the rest follows from it
    }
    CHECK(number > 5000);
}

// ---- A server with the parts that are about goods --------------------------------------------------------------------------------------------------

// Where drops are real ones, and how they were thrown is kept.
struct Ground : Level {
    using Level::Level;
    std::vector<living::Ref> lies;
    std::vector<Vec3f> ways;
    sbg_entity_host host{};
    sbg_thing_host things{};

    living::Ref drop(const Vec3d& at, const ItemStack& stack, const std::optional<Vec3f>& way) override {
        drops.push_back(stack);
        ways.push_back(way.value_or(Vec3f{}));
        sbg_entity_desc d{};
        d.host = &host;
        d.place = static_cast<sbg_place*>(&place());
        d.who = static_cast<int64_t>(lies.size()) + 1;
        d.x = at.x;
        d.y = at.y;
        d.z = at.z;
        d.type = content().block(stack.item) != nullptr ? SBG_BLOCK_DROP : SBG_ITEM_DROP;
        const sbg_stack s{stack.item, stack.count, stack.state ? stack.state->c_str() : nullptr};
        sbg_entity* const e = sbg_drop_create(&d, &things, &handle(), &s);
        if (e == nullptr) give_up("a drop");
        living::Ref ref(e);
        sbg_entity_drop(e);  // the reference has it now
        lies.push_back(ref);
        return ref;
    }
};

struct Shop {
    Server server;
    Ground ground;
    const Content& c;
    const BlockNumbers& b;
    const ItemNumbers& i;
    ContainerActions containers{server.ctx};
    PlayerHandler players{server.ctx};
    CraftingHandler crafting{server.ctx};
    server::BlockHandler blocks{server.ctx};
    server::EntityHandler entities{server.ctx};
    server::ConstrainedIntents held{server.ctx};
    Client& ann;
    Client& bob;
    PlayerInventory& bag;
    static constexpr Pos BLOCK{2, 64, 1};

    explicit Shop(const Game& game, const sbg_rules_host& rules = {})
        : server(game, SBG_WORLD_DETACHED, rules), ground(game), c(game.content()), b(c.blocks), i(c.items), ann(at_ground().join(1, {1.5, 64, 1.5})), bob(server.join(2, {2.5, 64, 2.5})),
          bag(ann.player->inventory()) {
        server.ctx.parts.containers = &containers;
        server.ctx.parts.players = &players;
        server.ctx.parts.crafting = &crafting;
        server.ctx.parts.blocks = &blocks;
        server.ctx.parts.entities = &entities;
    }
    Server& at_ground() {
        server.ctx.set_level(&ground);
        return server;
    }

    Player& her() { return *ann.player; }
    void fill(int32_t item, int32_t count) {
        for (int32_t at = 0; at < PlayerInventory::TOTAL_SLOTS; at++) bag.set_slot(at, {item, count, {}});
    }
    std::shared_ptr<Holder> put(int32_t block, int32_t kind, const Pos& at = BLOCK) {
        ground.world().set(at, block, false, nullptr, nullptr);
        return ground.containers().need(kind, at);
    }
    static Click click(int8_t kind, int8_t region, int8_t slot, int8_t action, int32_t seq = 0) {
        Click a;
        if (kind != Click::INVENTORY) {
            a.x = static_cast<int32_t>(BLOCK.x);
            a.y = static_cast<int32_t>(BLOCK.y);
            a.z = static_cast<int32_t>(BLOCK.z);
        }
        a.container_kind = kind;
        a.region = region;
        a.slot = slot;
        a.action = action;
        a.seq = seq;
        return a;
    }
};

bool is(const ItemStack& s, int32_t item, int32_t count, const State& state = {}) { return s.item == item && s.count == count && s.state == state; }

net::DropItemC2S toss(int32_t item, int32_t count, const State& state = {}) { return {net::NetItemStack(item, count, state), 0}; }

// ServerInventoryDebitTest, and the tosses of ServerInventoryRulesParityTest.
void tosses(const Game& game) {
    Shop s(game);
    s.bag.add(s.i.STICK, 2);
    s.players.handle_drop_item(s.her(), toss(s.i.WOODEN_PICKAXE, 1));
    s.players.handle_drop_item(s.her(), toss(s.i.STICK, -4));
    s.players.handle_drop_item(s.her(), toss(s.i.STICK, 3));
    s.players.handle_drop_item(s.her(), toss(9999, 1));
    CHECK(s.bag.count_of(s.i.STICK) == 2 && s.ground.drops.empty());
    CHECK(s.ann.take<net::InventorySyncS2C>().size() == 4);

    s.her().update_state(1.5, 64, 1.5, 90, 30);  // along +z, and it does not matter that she looks down
    const int64_t heard = s.ground.place().noises()->latest();
    s.players.handle_drop_item(s.her(), toss(s.i.STICK, 2));
    CHECK(s.bag.count_of(s.i.STICK) == 0 && s.ground.drops.size() == 1 && is(s.ground.drops[0], s.i.STICK, 2));
    const living::Entity& e = *s.ground.lies[0];
    CHECK(std::fabs(e.s.x - 1.5) < 1e-6 && e.s.y == 65 && std::fabs(e.s.z - 3.0) < 1e-6);
    CHECK(std::fabs(s.ground.ways[0].x) < 1e-6f && s.ground.ways[0].y == 1 && s.ground.ways[0].z == 2);
    CHECK(sbg_drop_values(static_cast<sbg_entity*>(s.ground.lies[0].get()))->wait == PlayerHandler::TOSS_PICKUP_DELAY_SECONDS);
    CHECK(s.ground.place().noises()->latest() == heard + 1);

    // A bucket stays what it was, and the one he names goes, not the one in hand.
    s.bag.clear();
    s.bag.set_slot(0, {s.i.WOODEN_BUCKET, 1, WATER});
    s.bag.set_slot(3, {s.i.WOODEN_BUCKET, 1, EMPTY});
    s.bag.select_hotbar_slot(3);
    s.players.handle_drop_item(s.her(), toss(s.i.WOODEN_BUCKET, 2));  // there is only one of each kind
    CHECK(s.ground.drops.size() == 1);
    s.players.handle_drop_item(s.her(), toss(s.i.WOODEN_BUCKET, 1, WATER));
    CHECK(s.ground.drops.size() == 2 && is(s.ground.drops[1], s.i.WOODEN_BUCKET, 1, WATER) && s.bag.slot(0).empty() && is(s.bag.slot(3), s.i.WOODEN_BUCKET, 1, EMPTY));
    s.players.handle_drop_item(s.her(), toss(s.i.WOODEN_BUCKET, 1));
    CHECK(s.ground.drops.size() == 3 && s.bag.slot(3).empty());
    s.bag.set_slot(0, {s.b.DIRT, 64, {}});
    s.bag.set_slot(1, {s.b.DIRT, 64, {}});
    s.players.handle_drop_item(s.her(), toss(s.b.DIRT, 100));  // 64 at most
    CHECK(s.bag.count_of(s.b.DIRT) == 64 && s.ground.lies.back()->s.type == SBG_BLOCK_DROP);

    // Twenty in ten seconds; each is answered.
    Shop often(game);
    often.bag.add(often.i.STICK, 1000);
    for (int32_t n = 0; n < 5; n++) often.players.handle_drop_item(often.her(), toss(often.i.STICK, 0));  // these do not count
    often.ann.forget();
    for (int32_t n = 0; n < 25; n++) often.players.handle_drop_item(often.her(), toss(often.i.STICK, 1));
    CHECK(often.bag.count_of(often.i.STICK) == 980 && often.ann.take<net::InventorySyncS2C>().size() == 25);
    often.ground.now += 11 * SECOND;
    often.players.handle_drop_item(often.her(), toss(often.i.STICK, 1));
    CHECK(often.bag.count_of(often.i.STICK) == 979);

    // Before he is anywhere, and before there is a world.
    Client& new_one = often.server.connect(5);
    new_one.player->inventory().add(often.i.STICK, 5);
    often.players.handle_drop_item(*new_one.player, toss(often.i.STICK, 3));
    often.server.ctx.clock = [] { return SECOND; };
    often.server.ctx.set_level(nullptr);
    const int32_t before = often.bag.count_of(often.i.STICK);
    often.players.handle_drop_item(often.her(), toss(often.i.STICK, 3));
    often.players.scatter_inventory(often.her());
    CHECK(new_one.player->inventory().count_of(often.i.STICK) == 5 && often.bag.count_of(often.i.STICK) == before);
    CHECK(new_one.take<net::InventorySyncS2C>().size() == 1);
    often.bag.set_carried({often.i.STICK, 3, {}});
    often.fill(often.b.STONE, 64);
    CHECK(often.players.deposit_carried_to_inventory_or_world(often.her()) && is(often.bag.carried(), often.i.STICK, 3));  // nowhere to put them
}

// DeathScatterTest: what he had.
void scattered(const Game& game) {
    Shop s(game);
    while (s.her().allow_drop()) {
    }
    for (int32_t at = 0; at < 36; at++) s.bag.set_slot(at, {s.i.STICK, at + 1, {}});
    s.bag.set_slot(7, {s.i.WOODEN_BUCKET, 2, WATER});
    s.bag.set_carried({s.b.STONE, 5, {}});
    s.bag.set_equipment(8, {s.i.TINKERING_TOOLS, 1, {}});
    s.players.scatter_inventory(s.her());
    const auto& d = s.ground.drops;
    CHECK(d.size() == 38 && is(d[0], s.i.STICK, 1) && is(d[7], s.i.WOODEN_BUCKET, 2, WATER) && is(d[35], s.i.STICK, 36));
    CHECK(d.size() == 38 && is(d[36], s.b.STONE, 5) && is(d[37], s.i.TINKERING_TOOLS, 1));
    CHECK(s.bag.carried().empty() && s.bag.equipment(8).empty() && s.bag.count_of(s.i.STICK) == 0);
    CHECK(s.ann.take<net::InventorySyncS2C>().size() == 1);
}

// ConsumeHeldFoodTest and PlacementAutoSwitchTest: what the steps above do not say by name, and the handler.
void food(const Game& game) {
    Shop s(game);
    s.bag.set_slot(0, {s.i.BANANA, 2, {}});
    s.players.handle_consume_held(s.her(), {s.i.BANANA, 42});
    CHECK(s.bag.slot(0).count == 2);  // he lacks nothing
    auto syncs = s.ann.take<net::InventorySyncS2C>();
    CHECK(syncs.size() == 1 && syncs[0].ack == 42);

    s.her().vitals().damage(10, net::PlayerHealthS2C::MOB, 0);
    s.players.handle_consume_held(s.her(), {s.i.BANANA, 43});
    syncs = s.ann.take<net::InventorySyncS2C>();
    CHECK(s.her().health() == 14 && s.bag.slot(0).count == 1 && syncs.size() == 1 && syncs[0].ack == 43 && syncs[0].payload == s.bag.encode());
    s.players.handle_consume_held(s.her(), {s.i.STICK, 44});
    s.her().set_dead(true);
    s.players.handle_consume_held(s.her(), {s.i.BANANA, 45});
    CHECK(s.her().health() == 14 && s.bag.slot(0).count == 1);
}

// HeldItemDerivedTest.
void what_is_in_hand(const Game& game) {
    Shop s(game);
    s.bag.add(s.i.SHEARS, 1);
    const auto told = [&] {
        s.players.broadcast_held_item_changes();
        return s.bob.take<net::PlayerHeldItemS2C>();
    };
    auto first = told();
    CHECK(first.size() == 2 && first[0].player_id == 1 && first[0].item == s.i.SHEARS && first[1].player_id == 2 && first[1].item == 0);
    for (int32_t n = 0; n < 500; n++) s.players.handle_hotbar_select(s.her(), {n % 2});
    CHECK(s.bob.take().empty());
    auto then = told();
    CHECK(then.size() == 1 && then[0].item == 0 && told().empty());
    s.ann.forget();
    for (const int32_t slot : {42, -1, 9}) s.players.handle_hotbar_select(s.her(), {slot});
    CHECK(s.bag.selected_hotbar_slot() == 1 && s.ann.take<net::InventorySyncS2C>().size() == 3);

    // One who is not in yet is not told of; one who comes in, and one who asks, hear of the others.
    Client& cat = s.server.connect(3);
    s.server.ctx.add(cat.player);
    cat.player->inventory().add(s.i.STICK, 1);
    CHECK(told().empty());
    s.players.handle_hotbar_select(s.her(), {0});
    s.players.on_peer_joined(*cat.player);
    const auto others = cat.take<net::PlayerHeldItemS2C>();
    CHECK(others.size() == 2 && others[0].item == s.i.SHEARS);
    s.players.on_peer_resync(*s.bob.player);
    const auto all = s.bob.take();
    CHECK(all.size() == 2 && all[0].as<net::PlayerJoinS2C>() != nullptr && all[0].as<net::PlayerJoinS2C>()->x == 1.5 && all[1].as<net::PlayerHeldItemS2C>() != nullptr);
}

// ItemStatePickupTest and MultiplayerSessionPickupGateTest.
void pickups(const Game& game) {
    Shop s(game);
    Player &her = s.her(), &him = *s.bob.player;
    const auto near = [&](const State& state = {}) {
        return PlayerHandler::nearest_eligible_pickup_candidate(s.server.ctx.players(), {0, 0, 0}, 1.5f, s.i.STICK, state);
    };
    const auto stand = [](Player& p, double x) { p.update_state(x, 0, 0, 0, 0); };
    stand(her, 1);
    stand(him, 0.5);
    CHECK(near() == &him);
    stand(him, 1);
    CHECK(near() == &her);  // as near: the lower number
    him.set_dead(true);
    CHECK(near() == &her);
    her.set_dead(true);
    CHECK(near() == nullptr);
    her.set_dead(false);
    him.set_dead(false);
    stand(him, 50);
    CHECK(near() == &her);
    stand(her, 1.6);
    CHECK(near() == nullptr);
    stand(him, 1);
    stand(her, 0);
    s.fill(s.i.BANANA, 1);
    CHECK(near() == &him);  // she has no room
    s.bag.set_slot(5, {s.i.STICK, 60, {}});
    CHECK(near() == &her && s.bag.room_for(s.i.STICK, 10) == 4 && near(WATER) == &him);

    // So much of a drop as fits, and the rest stays.
    const living::Ref drop = s.ground.drop({0, 0, 0}, {s.i.STICK, 10, {}}, std::nullopt);
    CHECK(s.players.take(*drop, 10) == 4 && s.bag.slot(5).count == 64);
    auto given = s.ann.take<net::GiveItemS2C>();
    CHECK(given.size() == 1 && given[0].stack == net::NetItemStack(s.i.STICK, 4));
    her.flush_inventory_resync();
    her.flush_inventory_resync();
    CHECK(s.ann.take<net::InventorySyncS2C>().size() == 1);
    CHECK(s.players.take(*drop, 6) == 6 && him.inventory().count_of(s.i.STICK) == 6);

    // With its state, also when it goes back to the ground.
    const living::Ref bucket = s.ground.drop({0, 0, 0}, {s.i.WOODEN_BUCKET, 1, WATER}, std::nullopt);
    CHECK(s.players.take(*bucket, 1) == 1 && him.inventory().slot(1).state == WATER);
    given = s.bob.take<net::GiveItemS2C>();
    CHECK(given.size() == 2 && given[1].stack.state == WATER);
    s.ground.drops.clear();
    s.fill(s.i.STICK, 64);
    s.players.give_to_player(&her, net::NetItemStack(s.i.WOODEN_BUCKET, 1, WATER));
    CHECK(s.ann.take<net::GiveItemS2C>().empty() && s.ground.drops.size() == 1 && is(s.ground.drops[0], s.i.WOODEN_BUCKET, 1, WATER));
    s.players.give_to_player(nullptr, net::NetItemStack(s.i.STICK, 1));

    // Nobody who has not said where he is, though he would be at 0, 0, 0.
    Shop early(game);
    Client& cat = early.server.connect(3);
    cat.player->mark_handshake_done();
    early.server.ctx.add(cat.player);
    CHECK(PlayerHandler::nearest_eligible_pickup_candidate(early.server.ctx.players(), {0, 0, 0}, 1.5f, early.i.STICK, {}) == nullptr);
}

// ContainerActionServerTest, and what of ServerInventoryRulesParityTest is about the world.
void clicks(const Game& game) {
    Shop s(game);
    const auto furnace = s.put(s.b.FURNACE, SBG_FURNACE);
    Player &her = s.her(), &him = *s.bob.player;
    const auto at_furnace = [](int8_t region, int8_t slot, int8_t action) { return Shop::click(Click::FURNACE, region, slot, action); };

    // Nobody writes what came out, and a refusal says how it is.
    s.bag.add(s.b.STONE, 8);
    CHECK(s.containers.apply(her, at_furnace(Click::HOTBAR, 0, Click::TAKE_ALL)));
    CHECK(s.ann.take().empty());  // the sync is the caller's
    CHECK(!s.containers.apply(her, at_furnace(Click::FURNACE_OUTPUT, 2, Click::PUT_ALL)) && furnace->empty() && s.bag.carried().count == 8);
    auto got = s.ann.take();
    CHECK(got.size() == 2 && got[0].as<net::InventorySyncS2C>() != nullptr && got[1].as<net::BlockStateS2C>() != nullptr);
    if (got.size() == 2) CHECK(got[1].as<net::BlockStateS2C>()->state.starts_with("furnace:") && got[1].as<net::BlockStateS2C>()->ack == 0);

    // What is there goes to one of two, and the block's state has it at once.
    furnace->set(2, {s.i.STICK, 4, {}});
    CHECK(s.containers.apply(him, at_furnace(Click::FURNACE_OUTPUT, 2, Click::TAKE_OUTPUT)));
    s.bag.set_carried({});
    CHECK(!s.containers.apply(her, at_furnace(Click::FURNACE_OUTPUT, 2, Click::TAKE_ALL)));
    CHECK(him.inventory().carried().count == 4 && s.bag.carried().empty());
    him.inventory().set_carried({s.b.WOOD, 3, {}});
    CHECK(s.containers.apply(him, at_furnace(Click::FURNACE_FUEL, 1, Click::PUT_ALL)));
    CHECK(s.ground.world().state(Shop::BLOCK).value_or("").find("fuel=" + token(s.c, {s.b.WOOD, 3, {}})) != std::string::npos);

    // Out of reach, and no furnace any more.
    her.update_state(20, 64, 1, 0, 0);
    CHECK(!s.containers.apply(her, at_furnace(Click::FURNACE_FUEL, 1, Click::TAKE_ALL)) && furnace->get(1).count == 3);
    CHECK(throws<Error>([&] { s.containers.apply(her, at_furnace(Click::FURNACE_OUTPUT, 2, Click::TAKE_OUTPUT)); }));
    her.update_state(1.5, 64, 1.5, 0, 0);

    // Closing the screen: what does not fit lies before him.
    const Click close = Shop::click(Click::INVENTORY, Click::HOTBAR, 0, Click::DEPOSIT_CARRIED);
    CHECK(!s.containers.apply(her, close));  // nothing on the cursor
    s.fill(s.b.STONE, 64);
    s.bag.set_slot(35, {s.i.STICK, 63, {}});
    s.bag.set_carried({s.i.STICK, 2, {}});
    s.ground.drops.clear();
    CHECK(s.containers.apply(her, close) && s.bag.carried().empty() && s.bag.slot(35).count == 64);
    CHECK(s.ground.drops.size() == 1 && is(s.ground.drops[0], s.i.STICK, 1));
    Click out = Shop::click(Click::INVENTORY, Click::HOTBAR, 0, Click::DROP_CARRIED);
    s.bag.set_carried({s.i.WOODEN_BUCKET, 5, WATER});
    out.count = 2;
    CHECK(s.containers.apply(her, out) && s.bag.carried().count == 3 && is(s.ground.drops.back(), s.i.WOODEN_BUCKET, 2, WATER));
    out.count = 0;
    CHECK(s.containers.apply(her, out) && s.bag.carried().empty() && s.ground.drops.back().count == 3 && !s.containers.apply(her, out));

    // A screen of his own writes nothing anywhere, and one sync answers a whole drag.
    s.ann.forget();
    for (const int8_t slot : {int8_t{1}, int8_t{1}}) s.players.handle_container_action(her, Shop::click(Click::INVENTORY, Click::HOTBAR, slot, slot == 1 && s.bag.carried().empty() ? Click::TAKE_ALL : Click::PUT_ALL, 5));
    CHECK(s.ann.take().empty());
    her.flush_inventory_resync();
    const auto syncs = s.ann.take<net::InventorySyncS2C>();
    CHECK(syncs.size() == 1 && syncs[0].ack == 5);
}

// SlotIntentAckTest, but for the echoes of BlockHandler.
void answers(const Game& game) {
    Shop s(game);
    const auto chest = s.put(s.b.CHEST, SBG_CHEST);
    Player& her = s.her();
    s.bag.add(s.b.DIRT, 4);
    CHECK(s.containers.apply(her, Shop::click(Click::CHEST, Click::HOTBAR, 0, Click::TAKE_ALL, 41)));
    CHECK(s.containers.apply(her, Shop::click(Click::CHEST, Click::CHEST_SLOTS, 0, Click::PUT_ALL, 42)));
    auto echoes = s.ann.take<net::BlockStateS2C>();
    CHECK(echoes.size() == 2 && echoes[0].ack == 41 && echoes[1].ack == 42 && echoes[1].state.starts_with("chest:grid=" + token(s.c, {s.b.DIRT, 4, {}}) + "|"));
    CHECK(s.bob.take().empty() && her.slot_intent_ack(Shop::BLOCK) == 42 && s.bob.player->slot_intent_ack(Shop::BLOCK) == 0);

    // Refused, and too far away to see into it: the answer comes all the same, with what the world has.
    her.update_state(500, 64, 500, 0, 0);
    CHECK(!s.containers.apply(her, Shop::click(Click::CHEST, Click::CHEST_SLOTS, 0, Click::TAKE_ALL, 43)));
    echoes = s.ann.take<net::BlockStateS2C>();
    CHECK(echoes.size() == 1 && echoes[0].ack == 43 && echoes[0].state.starts_with("chest:grid=" + token(s.c, {s.b.DIRT, 4, {}}) + "|") && her.slot_intent_ack(Shop::BLOCK) == 43);
    CHECK(!s.containers.apply(her, Shop::click(Click::CHEST, Click::CHEST_SLOTS, 0, Click::TAKE_ALL)) && s.ann.take<net::BlockStateS2C>().empty());  // nobody waits for it

    // Only for blocks that are what he says.
    s.containers.apply(her, Shop::click(Click::INVENTORY, Click::HOTBAR, 0, Click::SORT, 7));
    Click elsewhere = Shop::click(Click::CHEST, Click::CHEST_SLOTS, 0, Click::TAKE_ALL, 8);
    elsewhere.x += 1;
    s.containers.apply(her, elsewhere);
    elsewhere.y = SBG_MAX_Y;
    s.containers.apply(her, elsewhere);
    CHECK(her.slot_intent_ack({0, 0, 0}) == 0 && her.slot_intent_ack({Shop::BLOCK.x + 1, Shop::BLOCK.y, Shop::BLOCK.z}) == 0);

    // Without a world each is refused, and answered.
    s.ann.forget();
    s.server.ctx.clock = [] { return SECOND; };
    s.server.ctx.set_level(nullptr);
    s.players.handle_container_action(her, Shop::click(Click::INVENTORY, Click::HOTBAR, 0, Click::SORT, 77));
    const auto syncs = s.ann.take<net::InventorySyncS2C>();
    CHECK(syncs.size() == 1 && syncs[0].ack == 77);
}

// Lids, and what old workbenches still hold (ServerCraftingHandlerTest).
void screens(const Game& game) {
    Shop s(game);
    s.put(s.b.CHEST, SBG_CHEST);
    Player &her = s.her(), &him = *s.bob.player;
    net::ContainerViewC2S view{static_cast<int32_t>(Shop::BLOCK.x), static_cast<int32_t>(Shop::BLOCK.y), static_cast<int32_t>(Shop::BLOCK.z), Click::CHEST, true};
    const auto looking = [&] { return s.ground.containers().viewers(Shop::BLOCK); };
    s.containers.handle_container_view(her, view);
    s.containers.handle_container_view(him, view);
    CHECK(looking() == 2);
    her.update_state(40, 64, 1, 0, 0);
    view.open = false;
    s.containers.handle_container_view(her, view);  // from anywhere
    CHECK(looking() == 1);
    view.open = true;
    s.containers.handle_container_view(her, view);
    CHECK(looking() == 1);
    s.containers.release_container_views(him);
    CHECK(looking() == 0);
    her.update_state(1.5, 64, 1.5, 0, 0);

    const std::string grid = "workbench:grid=" + token(s.c, {s.b.DIRT, 5, {}}) + "||||" + token(s.c, {s.i.WOODEN_BUCKET, 1, WATER}) + "||||";
    s.ground.world().set(Shop::BLOCK, s.b.WORKBENCH, false, nullptr, nullptr);
    view.kind = Click::WORKBENCH;
    s.containers.handle_container_view(her, view);
    CHECK(s.bag.count_of(s.b.DIRT) == 0);
    s.ground.world().set_state(Shop::BLOCK, std::string_view(grid));
    view.open = false;
    s.containers.handle_container_view(her, view);
    CHECK(s.bag.count_of(s.b.DIRT) == 0);
    view.open = true;
    s.containers.handle_container_view(her, view);
    s.containers.handle_container_view(her, view);
    CHECK(is(s.bag.slot(0), s.b.DIRT, 5) && is(s.bag.slot(1), s.i.WOODEN_BUCKET, 1, WATER) && s.bag.slot(2).empty() && s.ground.drops.empty());
    CHECK(!s.ground.world().state(Shop::BLOCK));
    s.fill(s.i.BANANA, 64);
    s.bag.set_slot(4, {s.i.STICK, 60, {}});
    CHECK(s.crafting.give(her, {s.i.STICK, 6, {}}) == 4 && s.ground.drops.size() == 1 && s.ground.drops[0].count == 2);
    CHECK(s.crafting.give(her, {s.i.STICK, 1, {}}) == net::CraftResultS2C::DROPPED);
}

void crafting(const Game& game) {
    const auto asked = [](Shop& s, const char* recipe, int32_t count) {
        s.ann.forget();
        s.crafting.handle_craft(s.her(), {recipe, count});
        return s.ann.take();
    };
    {
        Shop s(game);  // no rules
        const auto got = asked(s, "stone", 1);
        CHECK(got.size() == 2 && got[0].as<net::InventorySyncS2C>() != nullptr && got[1].as<net::CraftResultS2C>() != nullptr);
        if (got.size() == 2) CHECK(got[1].as<net::CraftResultS2C>()->recipe_id == "stone" && got[1].as<net::CraftResultS2C>()->landings.empty());
    }
    struct Asked {
        int32_t times = 0, count = 0;
    } rules;
    sbg_rules_host host{};
    host.user = &rules;
    host.craft = [](void* user, int32_t player, const char* recipe, int32_t count, sbg_craft_done* done) -> int32_t {
        auto& r = *static_cast<Asked*>(user);
        r.times++;
        r.count = count;
        if (player != 1 || std::string(recipe) != "stone") return SBG_NO;
        done->attempts = 3;
        done->of_each = 4;
        done->landings[0] = 2;
        done->landings[1] = SBG_CRAFT_FAILED;
        done->landings[2] = SBG_CRAFT_DROPPED;
        return SBG_YES;
    };
    Shop s(game, host);
    const auto got = asked(s, "stone", 1000);
    CHECK(rules.count == SBG_CRAFT_MOST && got.size() == 3 && got[0].as<net::StatCreditS2C>() != nullptr && got[2].as<net::CraftResultS2C>() != nullptr);
    if (got.size() == 3) CHECK(got[0].as<net::StatCreditS2C>()->amount == 8 && got[2].as<net::CraftResultS2C>()->landings == (std::vector<int32_t>{2, -1, -2}));
    CHECK(asked(s, "nope", 1).size() == 2 && rules.times == 2);
    CHECK(asked(s, "stone", -4).size() == 2 && asked(s, "stone", 0).size() == 2 && rules.times == 2);
    s.her().set_dead(true);
    CHECK(asked(s, "stone", 1).size() == 2 && rules.times == 2);
}

// Where players are: PlayerRosterAnnounceTest's packets and AbuseLimitsServerTest's moves. A player without a connection is not the host.
void reports(const Game& game) {
    Shop s(game);
    const auto at = [](double x, double y, double z, int32_t number = 0) {
        net::PlayerStateC2S r;
        r.x = x;
        r.y = y;
        r.z = z;
        r.yaw = 90;
        r.flags = net::player_flags::SPRINTING;
        r.gesture = 3;
        r.number = number;
        return r;
    };
    Client& cat = s.server.connect(3);
    cat.player->mark_handshake_done();
    s.server.ctx.add(cat.player);
    s.bob.forget();
    CHECK(s.players.handle_player_state(*cat.player, at(5, 70, 6), s.ground.now));
    auto got = s.bob.take();
    CHECK(got.size() == 2 && got[0].as<net::PlayerJoinS2C>() != nullptr && got[1].as<net::PlayerStateS2C>() != nullptr && cat.take().empty());
    if (got.size() == 2) CHECK(got[0].as<net::PlayerJoinS2C>()->x == 5 && got[1].as<net::PlayerStateS2C>()->gesture == 3 && got[1].as<net::PlayerStateS2C>()->yaw == 90);
    CHECK(s.players.handle_player_state(*cat.player, at(5000, 70, 6), s.ground.now) && cat.player->is_sprinting());  // the host goes anywhere
    CHECK(s.bob.take().size() == 1);

    Player far(s.server.ctx, nullptr, 9);
    far.seed_transform(0, 64, 0, 0, 0);
    int64_t now = s.ground.now;
    CHECK(!s.players.handle_player_state(far, at(65, 64, 0), now) && !far.has_reported_position());
    CHECK(s.players.handle_player_state(far, at(60, 64, 0), now));
    CHECK(s.players.handle_player_state(far, at(90, 64, 0), now));    // 30 of 32 at once
    CHECK(!s.players.handle_player_state(far, at(95, 64, 0), now) && far.x() == 90 && far.movement().refusals() == 1);
    CHECK(s.players.handle_player_state(far, at(95, -300, 0), now + SECOND));  // a fall is never too fast
    CHECK(!s.players.handle_player_state(far, at(95, -200, 0), now + SECOND));
    s.ground.edit_record().cheats = true;
    CHECK(s.players.handle_player_state(far, at(9000, 600, 0), now + SECOND));

    const double nan = std::numeric_limits<double>::quiet_NaN();
    CHECK(!s.players.handle_player_state(far, at(nan, 64, 0), now) && !s.players.handle_player_state(far, at(0, SBG_MIN_Y - 65, 0), now));
    CHECK(PlayerHandler::is_valid_position(0, SBG_MIN_Y - 64, 0) && PlayerHandler::is_valid_position(0, SBG_MAX_Y + 8192, 0) && !PlayerHandler::is_valid_position(0, SBG_MAX_Y + 8193, 0));
    // So far out that packets about blocks could not say where: with cheats too. There a boat's hull would reach from the last cell to the last cell.
    CHECK(PlayerHandler::is_valid_position(2e9, 64, -2e9) && !s.players.handle_player_state(far, at(2147483648.0, 64, 0), now) && !s.players.handle_player_state(far, at(0, 64, -9.3e18), now));
    net::PlayerStateC2S dizzy = at(0, 64, 0);
    dizzy.pitch = std::numeric_limits<float>::infinity();
    CHECK(!s.players.handle_player_state(far, dizzy, now));
}

// ConstrainedIntentsTest.
void held(const Game& game) {
    sbg_rules_host host{};
    host.rune_reaches_all = [](void*, const sbg_rune_cast* cast) -> int32_t { return cast->number == 7 ? SBG_YES : SBG_NO; };
    Shop s(game, host);
    Player& her = s.her();
    const auto refused = [&](auto packet) { return s.held.refuse(her, Packet::of(packet)); };
    CHECK(!refused(net::DropItemC2S{}) && !refused(net::CraftC2S{}));  // she is free

    // Something has her in its claws.
    sbg_entity_host functions{};
    sbg_entity_desc d{};
    d.host = &functions;
    d.place = static_cast<sbg_place*>(&s.ground.place());
    d.who = 77;
    d.type = SBG_COW;
    d.as = SBG_AS_CREATURE;
    sbg_entity* const claws = sbg_entity_create(&d);
    if (claws == nullptr) give_up("a captor");
    claws->seats = std::make_unique<vehicles::Seats>(*claws, 1, true);
    claws->seats->set_name(0, vehicles::name_of(vehicles::kPlayer, her.player_id()));
    her.set_captor(living::Ref(claws));
    CHECK(her.is_constrained());
    s.ann.forget();

    net::RuneCastC2S area;
    area.cast_id = 7;
    CHECK(!refused(area) && refused(net::RuneCastC2S{}));
    for (int32_t effect = 0; effect < SBG_EFFECTS; effect++) {
        net::EntityStatusEffectC2S e;
        e.effect_id = static_cast<int8_t>(effect);
        const bool from_ground = effect == SBG_EFFECT_BURNING || effect == SBG_EFFECT_ARMOR_BREAK || effect == SBG_EFFECT_ROOT || effect == SBG_EFFECT_EXPOSED;
        CHECK(refused(e) == !from_ground);
    }
    CHECK(!refused(net::HotbarSelectC2S{0}) && !refused(Shop::click(Click::INVENTORY, Click::HOTBAR, 0, Click::DEPOSIT_CARRIED)) && !refused(net::ContainerViewC2S{}));
    CHECK(!refused(net::PlayerStateC2S{}) && !refused(net::RuneHoldC2S{}) && !refused(net::PlayerLifeC2S{}));
    net::ContainerViewC2S open;
    open.open = true;
    CHECK(refused(open) && refused(net::EntityDamageC2S{}) && refused(net::EntityKnockbackC2S{}) && refused(net::PlayerDamageC2S{}) && refused(net::DecoyCastC2S{}));
    CHECK(refused(net::BlockBreakStartC2S{}) && refused(net::CraftC2S{}) && refused(net::VehicleMoveC2S{}) && s.ann.take().empty());

    // These he did at home already.
    const auto synced = [&](auto packet) { return refused(packet) && s.ann.take<net::InventorySyncS2C>().size() == 1; };
    CHECK(synced(net::HotbarSelectC2S{3}) && synced(net::DropItemC2S{}) && synced(net::FishingRodC2S{}) && synced(net::BlockToggleC2S{}));
    CHECK(synced(net::ProjectileSpawnC2S{}) && synced(net::VehicleActionC2S{}) && synced(Shop::click(Click::INVENTORY, Click::HOTBAR, 0, Click::SORT)));
    her.vitals().take_dirty();
    CHECK(synced(net::ConsumeHeldC2S{}) && her.vitals().take_dirty());
    s.put(s.b.CHEST, SBG_CHEST);
    CHECK(refused(Shop::click(Click::CHEST, Click::CHEST_SLOTS, 0, Click::TAKE_ALL, 4)) && s.ann.take<net::BlockStateS2C>().size() == 1);
    net::BlockChangeC2S change;
    change.x = static_cast<int32_t>(Shop::BLOCK.x);
    change.y = static_cast<int32_t>(Shop::BLOCK.y);
    change.z = static_cast<int32_t>(Shop::BLOCK.z);
    CHECK(refused(change));
    const auto back = s.ann.take<net::BlockChangeS2C>();
    CHECK(!back.empty() && back[0].block == s.b.CHEST && s.ground.world().block(Shop::BLOCK) == s.b.CHEST);

    claws->seats->set_name(0, "");
    CHECK(!refused(net::DropItemC2S{}));  // it let go
    her.set_captor({});
    sbg_entity_drop(claws);
}

}  // namespace

int main(int, char** argv) {
    const Game game(argv[1], argv[2]);
    Smelter smelter(game.content());
    smelter.load();
    as_java_does_it(game, smelter, argv[3]);
    tosses(game);
    scattered(game);
    food(game);
    what_is_in_hand(game);
    pickups(game);
    clicks(game);
    answers(game);
    screens(game);
    crafting(game);
    reports(game);
    held(game);
    return report();
}
