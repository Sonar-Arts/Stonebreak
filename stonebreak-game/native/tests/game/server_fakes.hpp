// A server for tests of its parts, for everybody's: the game's own blocks and items, a world made up here in place of a level with its files, threads and
// generator, and clients in this process that keep what they are sent, as they read it off the wire.
//
//     int main(int, char** argv) {
//         fakes::Game game(argv[1], argv[2]);          // the engine's library, the game's resources; once in a program
//         fakes::Server server(game);                  // a world of air where every cube is there as soon as something is set in it
//         server::CubeHandler cubes(server.ctx);       // the parts that are tested, and those they ask
//         server.ctx.parts.cubes = &cubes;
//         fakes::Client& ann = server.join(7, {0.5, 64, 0.5});   // in the world, with a position
//         server.level.now += fakes::SECOND;           // the clock of play
//         ...
//         CHECK(ann.take<net::BlockChangeS2C>().size() == 1);    // what came since the last look at it
//     }
//
// Nothing ticks by itself. What falls out of blocks or is thrown away is written down in level.drops and level.broken instead of becoming entities; who
// needs those overrides the functions of fakes::Level, which are all virtual. What the world does by itself goes to level.listener, if there is one.
#pragma once

#include "check.hpp"

#include "game/drops.hpp"
#include "game/halves.hpp"
#include "game/handle.hpp"
#include "game/image.hpp"
#include "game/net/chat.hpp"
#include "game/server/context.hpp"
#include "game/server/level.hpp"
#include "game/server/player.hpp"
#include "stonebreak/world.h"

#include "mason/host/net.hpp"

#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <deque>
#include <map>
#include <memory>
#include <optional>
#include <string>
#include <thread>
#include <utility>
#include <vector>

namespace fakes {

using namespace stonebreak;
using mason::host::Packet;

constexpr int64_t MILLI = 1'000'000, SECOND = 1000 * MILLI;

[[noreturn]] inline void give_up(const std::string& why) {
    std::fprintf(stderr, "%s: %s\n", why.c_str(), sbg_last_error());
    std::exit(1);
}

// The engine, and every block and item of the game.
class Game {
public:
    Game(const char* engine, const char* resources) : files_(mason::host::folders({resources})), engine_(engine_at(engine)) {
        if (sbg_engine(engine_) != SBG_OK) give_up("the engine");
        sbg_host host{};
        host.user = &files_;
        host.read = [](void* user, const char* path, sbg_bytes* to) -> int32_t {
            const auto bytes = static_cast<const mason::host::AssetSource*>(user)->read(path);
            if (bytes) sbg_bytes_put(to, bytes->data(), static_cast<int64_t>(bytes->size()));
            return bytes ? 1 : 0;
        };
        host.list = [](void* user, const char* folder, const char* suffix, sbg_bytes* to) -> int32_t {
            std::string all;
            for (const std::string& path : static_cast<const mason::host::AssetSource*>(user)->list(folder, suffix)) (all += path) += '\0';
            sbg_bytes_put(to, all.data(), static_cast<int64_t>(all.size()));
            return 1;
        };
        host.run = [](void*, const void*) {};
        registry_ = mas_create();
        content_ = sbg_content_create(registry_, &host);
        if (content_ == nullptr || sbg_content_load(content_) != SBG_OK) give_up("the blocks and items");
    }
    Game(const Game&) = delete;
    Game& operator=(const Game&) = delete;
    ~Game() {
        sbg_content_destroy(content_);
        mas_destroy(registry_);
    }

    sbg_content& handle() const { return *content_; }
    const Content& content() const { return content_->content; }

    // A function of the engine that the library itself does not use.
    template <class F>
    F* of_engine(const char* name) const {
        void* const f = image::symbol(image::holding(engine_), name);
        if (f == nullptr) give_up(std::string("the engine has no ") + name);
        return reinterpret_cast<F*>(f);
    }

private:
    mason::host::AssetSource files_;
    const void* engine_;
    mas_registry* registry_ = nullptr;
    sbg_content* content_ = nullptr;
};

// Hears of nothing. A test overrides what it wants to hear.
struct Listener : server::LevelListener {
    void happened(int32_t, const Pos&, int32_t) override {}
    void state_changed(const Pos&) override {}
    void cube(int32_t, const CubePos&) override {}
    void joined(living::Entity&) override {}
    void left(living::Entity&) override {}
    void sound(int32_t, const std::string&, const Vec3d&) override {}
    void credit(int32_t, living::Entity&, float, bool, int32_t, bool, bool) override {}
    int32_t take(living::Entity&, int32_t) override { return 0; }
};

class Level : public server::Level {
public:
    // SBG_WORLD_DETACHED makes a cube as soon as something is set in it. In a world of SBG_WORLD_SERVER only those of `load` are there, and nothing is known
    // of the rest: as it is before the land has come.
    explicit Level(const Game& game, int32_t mode = SBG_WORLD_DETACHED) : game_(game) {
        const cv_world_desc v = {SBG_MIN_Y, SBG_MAX_Y, nullptr, nullptr, 0, 0, 0};
        voxels_ = game.of_engine<decltype(cv_world_create)>("cv_world_create")(&v);
        const sbg_looks looks{};
        if (voxels_ == nullptr || sbg_voxels_define(&game.handle(), voxels_, &looks) == SBG_ERROR) give_up("the voxels");
        sbg_world_desc d{};
        d.content = &game.handle();
        d.states = states_;
        d.voxels = voxels_;
        d.min_y = SBG_MIN_Y;
        d.max_y = SBG_MAX_Y;
        d.chance = 1;
        d.mode = mode;
        d.host.user = this;
        d.host.nanos = [](void* user) { return of(user).now; };
        d.host.cube = [](void* user, int32_t what, int64_t cx, int64_t cy, int64_t cz) {
            if (of(user).listener != nullptr) of(user).listener->cube(what, {cx, cy, cz});
        };
        d.host.mesh = [](void*, int32_t) {};
        d.host.block = [](void*, int64_t, int64_t, int64_t, int32_t, int32_t) {};
        d.host.state = [](void*, int64_t, int64_t, int64_t) {};
        d.host.happened = [](void* user, int32_t what, int64_t x, int64_t y, int64_t z, int32_t value) {
            server::LevelListener* const l = of(user).listener;
            if (l == nullptr) return;
            if (what == SBG_HAPPENED_META) {
                l->state_changed({x, y, z});
            } else {
                l->happened(what, {x, y, z}, value);
            }
        };
        d.host.broken = [](void* user, double x, double y, double z, int32_t block, const char* state) {
            of(user).break_block({x, y, z}, block, state == nullptr ? std::nullopt : Text(state), nullptr, 0, nullptr);
        };
        d.host.physics = [](void*) -> void* { return nullptr; };
        world_ = std::make_unique<sbg_world>(d);

        sbg_place_host around{};
        around.user = this;
        around.nanos = d.host.nanos;
        place_ = std::make_unique<living::Place>(world_.get(), 0, around);
        sbg_entities_host who{};
        who.user = this;
        who.joined = [](void* user, int64_t number) { return of(user).tell(&server::LevelListener::joined, number); };
        who.left = [](void* user, int64_t number) { return of(user).tell(&server::LevelListener::left, number); };
        who.aimed = [](void*) { return int32_t{SBG_OK}; };
        who.restore = [](void*, const sbg_saved_entity*, sbg_entity**) { return int32_t{SBG_NONE}; };
        who.settle = [](void*, int64_t, int64_t) { return int32_t{SBG_NONE}; };
        entities_ = std::make_unique<living::Entities>(*place_, who);

        smelter_ = std::make_shared<Smelter>(game.content());
        smelter_->load();
        sbg_containers_host holds{};
        holds.user = this;
        holds.changed = [](void* user, int32_t, int32_t x, int32_t y, int32_t z, const char*) {
            if (of(user).listener != nullptr) of(user).listener->state_changed({x, y, z});
        };
        holds.drop = [](void* user, double x, double y, double z, const sbg_stack* stack, const double* toward) {
            of(user).drop_toward({x, y, z}, stacks::of(*stack), toward);
        };
        holds.camps = [](void*, int32_t, int64_t, int64_t, int64_t) {};
        holds.camp = [](void*, int32_t, int32_t, int32_t, const char*) {};
        containers_ = std::make_unique<Containers>(game.content(), world_.get(), smelter_, holds);
        record_.name = "test";
    }
    ~Level() override {
        containers_->close();
        world_->close();
        entities_.reset();
        place_.reset();
        containers_.reset();
        world_.reset();
        game_.of_engine<decltype(cv_world_destroy)>("cv_world_destroy")(voxels_);
        sbg_states_destroy(states_);
    }

    // ---- For tests
    int64_t now = 10 * SECOND;
    server::LevelListener* listener = nullptr;
    bool columns_ready = true;
    struct Broken {  // what break_block was asked
        Vec3d at;
        int32_t block;
        Text state;
        int32_t tool;  // 0: none
    };
    std::vector<Broken> broken;
    std::vector<ItemStack> drops;  // everything that fell, also out of `broken`

    // The land of a cube comes, all of one block.
    void load(const CubePos& c, int32_t fill = 0) {
        if (game_.of_engine<decltype(cv_cube_create)>("cv_cube_create")(voxels_, c.x, c.y, c.z, static_cast<uint16_t>(fill)) != CV_OK) give_up("a cube");
        world_->installed(c);
    }
    saves::WorldRecord& edit_record() { return record_; }

    // ---- The level
    void listen(server::LevelListener* l) override { listener = l; }
    sbg_content& handle() override { return game_.handle(); }
    const Content& content() const override { return game_.content(); }
    World& world() override { return *world_; }
    living::Place& place() override { return *place_; }
    living::Entities& entities() override { return *entities_; }
    Containers& containers() override { return *containers_; }
    const Smelter& smelter() const override { return *smelter_; }
    generation::Terrain& terrain() override { throw Error("a test's world has no terrain"); }
    WorldClock& clock() override { throw Error("a test's world has no clock"); }
    Weather& weather() override { throw Error("a test's world has no weather"); }
    cp_world* physics() override { return nullptr; }
    bool column_ready(int64_t, int64_t) const override { return columns_ready; }
    server::Saving& saving() override { throw Error("a test's world is not saved"); }
    int64_t nanos() const override { return now; }

    int64_t seed() const override { return record_.seed; }
    Vec3d spawn() const override { return {record_.spawn[0], record_.spawn[1], record_.spawn[2]}; }
    void set_spawn(const Vec3d& at) override { record_.spawn = {at.x, at.y, at.z}; }
    saves::WorldRecord record() const override { return record_; }
    void change(const std::function<void(saves::WorldRecord&)>& what) override { what(record_); }
    const std::optional<saves::PlayerRecord>& host_record() const override { return host_; }
    const std::optional<std::string>& notice() const override { return notice_; }
    void set_roster(std::shared_ptr<minds::Roster> roster) override { place_->watch(std::move(roster)); }
    void set_anchors(std::function<std::vector<Anchor>()>) override {}
    void set_centers(std::vector<cv_center>) override {}

    living::Ref drop(const Vec3d&, const ItemStack& stack, const std::optional<Vec3f>&) override {
        drops.push_back(stack);
        return {};
    }
    void drop_toward(const Vec3d&, const ItemStack& stack, const double*) override { drops.push_back(stack); }
    living::Ref toss(const Vec3d&, const Vec3f&, const ItemStack& stack) override {
        drops.push_back(stack);
        return {};
    }
    void break_block(const Vec3d& at, int32_t block, const Text& state, const ItemStack* tool, int32_t snow, const double*) override {
        if (block == content().blocks.AIR) return;
        const int32_t with = tool == nullptr ? 0 : tool->item;
        broken.push_back({at, block, state, with});
        const TextView raw = state ? TextView(*state) : std::nullopt;
        const auto floor = [](double v) { return static_cast<int64_t>(std::floor(v)); };
        if (block == content().blocks.SNOW && snow <= 0) snow = world_->snow({floor(at.x), floor(at.y), floor(at.z)});
        sbg_random dice{};
        dice.user = &world_->random().stream("drops");
        dice.next_int = [](void* user, int32_t bound) { return static_cast<JavaRandom*>(user)->nextInt(bound); };
        dice.next_float = [](void* user) { return static_cast<JavaRandom*>(user)->nextFloat(); };
        const auto roll = [&](int32_t what, TextView how) {
            for (const sbg_rolled& r : drops::of_broken(content(), what, how, with, snow, dice)) drops.push_back({r.item, r.count, std::nullopt});
        };
        if (const auto both = halves::of(content(), block, raw); both && halves::full(*both)) {
            roll(both->low, std::nullopt);
            roll(both->high, std::nullopt);
        } else {
            roll(block, raw);
        }
    }
    living::Ref arrow(const Vec3d&, const Vec3f&, int32_t) override { return {}; }
    living::Ref fire_bolt(const Vec3d&, const Vec3f&, int32_t, const std::vector<float>&) override { return {}; }
    living::Ref bobber(const Vec3d&, const Vec3f&, int32_t) override { return {}; }
    living::Ref dinghy(const Vec3d&, float) override { return {}; }
    living::Ref spawn_creature(int32_t, const Vec3d&) override { return {}; }

    void tick(float seconds) override { world_->tick(seconds); }
    void hold_stream() override {}
    void load_land(const std::vector<cv_center>&, int32_t) override {}
    void close() override {}

private:
    static Level& of(void* user) { return *static_cast<Level*>(user); }
    int32_t tell(void (server::LevelListener::*what)(living::Entity&), int64_t number) {
        if (listener == nullptr) return SBG_OK;
        try {
            if (const living::Ref e = entities_->named(number)) (listener->*what)(*e);
            return SBG_OK;
        } catch (const std::exception& e) {
            std::fprintf(stderr, "a listener failed: %s\n", e.what());
            return SBG_ERROR;
        }
    }

    const Game& game_;
    cv_world* voxels_ = nullptr;
    sbg_states* states_ = sbg_states_create(nullptr, nullptr);
    std::unique_ptr<sbg_world> world_;
    std::unique_ptr<living::Place> place_;
    std::unique_ptr<living::Entities> entities_;
    std::shared_ptr<Smelter> smelter_;
    std::unique_ptr<Containers> containers_;
    saves::WorldRecord record_;
    std::optional<saves::PlayerRecord> host_;
    std::optional<std::string> notice_;
};

// Somebody who is connected, and what his program was sent.
class Client {
public:
    Client(const mason::host::NetAddress& address, int32_t n) : number(n), net_(net::registry()), connection_(net_.connect(address)) {}

    const int32_t number;
    server::PlayerRef player;  // who he is at the server

    // Everything that came since the last take, in order.
    std::vector<Packet> take() {
        receive();
        return std::exchange(got_, {});
    }
    // Those of one kind; the others are forgotten as well.
    template <class T>
    std::vector<T> take() {
        std::vector<T> out;
        for (const Packet& p : take()) {
            if (const T* one = p.as<T>()) out.push_back(*one);
        }
        return out;
    }
    void forget() { take(); }

    void send(const Packet& packet) const { connection_->send(packet); }

private:
    // Until a line of chat comes that was sent just now: then everything before it is here.
    void receive() {
        const std::string mark = "\x01mark " + std::to_string(++marks_);
        if (!player || !player->send(net::ChatMessageS2C{0, "test", mark})) return;
        bool here = false;
        const auto until = std::chrono::steady_clock::now() + std::chrono::seconds(10);
        while (!here) {
            net_.drain([&](const mason::host::NetworkClient::Event& e) {
                const auto* const chat = e.packet.as<net::ChatMessageS2C>();
                if (chat != nullptr && chat->text == mark) {
                    here = true;
                } else if (e.packet) {
                    got_.push_back(e.packet);
                }
            });
            if (here) return;
            if (std::chrono::steady_clock::now() > until) give_up("what was sent never came");
            std::this_thread::yield();
        }
    }

    mason::host::NetworkClient net_;
    std::shared_ptr<mason::host::ClientConnection> connection_;
    std::vector<Packet> got_;
    int32_t marks_ = 0;
};

// The level, the connections and the context. It has no parts: a test makes those it needs.
class Server {
public:
    explicit Server(const Game& game, int32_t mode = SBG_WORLD_DETACHED, const sbg_rules_host& host = {})
        : level(game, mode), rules(host), net(net::registry()), ctx(game.handle(), net, rules), address_(mason::host::NetAddress::local(next_name())) {
        ctx.set_level(&level);
        // As the server does: nobody hears of the world before he is in it.
        net.connections().set_broadcast_filter([](const mason::host::ServerConnection& c) {
            const auto who = c.attachment<server::Player>();
            return who && who->handshake_done();
        });
        net.start(address_, std::nullopt);
    }
    ~Server() {
        for (Client& c : clients_) c.player->connection()->set_attachment(nullptr);  // each holds the other
    }
    Server(const Server&) = delete;
    Server& operator=(const Server&) = delete;

    Level level;
    const server::Rules rules;
    mason::host::NetworkServer net;
    server::Context ctx;

    // Connected and known to the server, but not in the world.
    Client& connect(int32_t number) {
        Client& c = clients_.emplace_back(address_, number);
        const auto until = std::chrono::steady_clock::now() + std::chrono::seconds(10);
        while (!c.player) {
            drain([&](const mason::host::NetworkServer::Event& e) {
                if (e.kind != mason::host::NetworkServer::Kind::connect) return;
                c.player = std::make_shared<server::Player>(ctx, e.connection, number);
                e.connection->set_attachment(c.player);
            });
            if (std::chrono::steady_clock::now() > until) give_up("nobody came");
            std::this_thread::yield();
        }
        return c;
    }
    // In the world, where he says he is.
    Client& join(int32_t number, const Vec3d& at) {
        Client& c = connect(number);
        c.player->update_state(at.x, at.y, at.z, 0, 0);
        c.player->mark_handshake_done();
        ctx.add(c.player);
        return c;
    }
    void drain(const mason::host::NetworkServer::Receiver& receiver) { net.drain(receiver); }

private:
    static std::string next_name() {
        static int32_t last = 0;
        return "fakes-" + std::to_string(++last);
    }

    const mason::host::NetAddress address_;
    std::deque<Client> clients_;  // they stay where they are
};

}  // namespace fakes
