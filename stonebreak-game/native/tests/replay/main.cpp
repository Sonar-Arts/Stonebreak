// Plays a recording of the Java server on this one and writes the same text: Testing/recording.py compare says where they part.
//   stonebreak-replay <the engine's library> <libstonebreak_worldgen> <the game's resources> <rules.json> <out folder> <recording>...
// Only quiet recordings: without creatures, abilities, spells and recipes, and with everything they do written down whole.
#include "recording.hpp"

#include "rule_tables.hpp"  // tests/game

#include "game/handle.hpp"
#include "game/net/handshake.hpp"
#include "game/net/names.hpp"
#include "game/net/player.hpp"
#include "game/net/protocol.hpp"
#include "game/server/login.hpp"
#include "game/server/player.hpp"
#include "game/server/player_inventory.hpp"
#include "game/server/server.hpp"
#include "server/runtime.hpp"

#include <chrono>
#include <cstdio>
#include <filesystem>
#include <fstream>
#include <functional>
#include <map>
#include <memory>
#include <numeric>
#include <stdexcept>
#include <string>
#include <thread>

using namespace stonebreak;
using namespace stonebreak::replay;
using mason::host::NetAddress;
using mason::host::NetworkClient;
using mason::host::Packet;
using mason::host::PacketBuffer;
using mason::host::PacketDirection;
namespace fs = std::filesystem;

namespace {

constexpr int64_t TICK = 50'000'000;
constexpr int32_t LAND = 80;  // the land there is, in blocks from the spawn
constexpr int64_t MARK = INT64_MIN;  // the number of the packet that says: everything before is there
constexpr size_t WHOLE = 256;  // longer packets are written as their digest

void wait_for(const std::string& what, const std::function<bool()>& holds) {
    const auto give_up = std::chrono::steady_clock::now() + std::chrono::seconds(20);
    while (!holds()) {
        if (std::chrono::steady_clock::now() > give_up) throw std::runtime_error("waited too long for " + what);
        std::this_thread::sleep_for(std::chrono::microseconds(50));
    }
}

// Words in the place of what is never twice the same.
class Masks {
public:
    std::string secret(const std::string& s) {
        if (s.empty()) return s;
        for (size_t i = 0; i < given_.size(); i++) if (given_[i] == s) return word(i);
        given_.push_back(s);
        return word(given_.size() - 1);
    }
    std::string real(const std::string& name) const {
        for (size_t i = 0; i < given_.size(); i++) if (word(i) == name) return given_[i];
        return name;
    }
    Packet of(const Packet& p) {
        if (const auto* w = p.as<net::WelcomeS2C>()) {
            net::WelcomeS2C copy = *w;
            copy.client_secret = secret(copy.client_secret);
            copy.model_path = "model";  // the one that is installed
            copy.model_id.clear();
            return Packet::of(std::move(copy));
        }
        if (const auto* d = p.as<net::PlayerDataS2C>()) {
            net::PlayerDataS2C copy = *d;
            std::string text(copy.json.begin(), copy.json.end());
            static constexpr std::string_view key = "\"lastSaved\"";
            for (size_t at = 0; (at = text.find(key, at)) != std::string::npos;) {
                const size_t open = text.find('"', at + key.size()), end = text.find('"', open + 1);
                if (open == std::string::npos || end == std::string::npos) break;
                text.replace(open + 1, end - open - 1, "-");
                at = open + 2;
            }
            for (size_t i = 0; i < given_.size(); i++)
                for (size_t at = 0; (at = text.find(given_[i], at)) != std::string::npos;) text.replace(at, given_[i].size(), word(i));
            copy.json.assign(text.begin(), text.end());
            return Packet::of(std::move(copy));
        }
        return p;
    }

private:
    static std::string word(size_t i) { return "secret-" + std::to_string(i + 1); }
    std::vector<std::string> given_;
};

// The client knows no packets, only numbers and bytes: what it sends may be anything.
template <int32_t Number>
struct Raw {
    std::string bytes;
};
constexpr int32_t NUMBERS = 64;

template <int32_t... N>
void add_raw(mason::host::PacketRegistry& to, std::integer_sequence<int32_t, N...>) {
    for (const PacketDirection way : {PacketDirection::serverbound, PacketDirection::clientbound}) {
        (to.add<Raw<N>>(way, N, "raw",
                        [](PacketBuffer& out, const Raw<N>& p) { out.raw(std::span(reinterpret_cast<const uint8_t*>(p.bytes.data()), p.bytes.size())); },
                        [](PacketBuffer& in) {
                            const auto all = in.read_raw(in.remaining());
                            return Raw<N>{std::string(all.begin(), all.end())};
                        }), ...);
    }
}
const mason::host::PacketRegistry& raw_registry() {
    static const mason::host::PacketRegistry all = [] {
        mason::host::PacketRegistry r;
        add_raw(r, std::make_integer_sequence<int32_t, NUMBERS>());
        return r;
    }();
    return all;
}
template <int32_t... N>
Packet raw_of(int32_t number, std::string bytes, std::integer_sequence<int32_t, N...>) {
    std::optional<Packet> out;
    ((number == N ? (void)(out = Packet::of(Raw<N>{std::move(bytes)})) : void()), ...);
    if (!out) throw std::runtime_error("no packet has the number " + std::to_string(number));
    return *out;
}
// What the server sent, as the game knows it.
Packet known(const Packet& raw) {
    PacketBuffer buffer;
    const int32_t number = raw_registry().encode_body(PacketDirection::clientbound, raw, buffer);
    PacketBuffer in(buffer.data());
    return net::registry().decode_body(PacketDirection::clientbound, number, in);
}

struct Client {
    Client(size_t i, bool tcp) : index(static_cast<int32_t>(i)), remote(tcp) {}

    int32_t index;
    bool remote;
    NetworkClient net{raw_registry()};
    std::vector<Packet> received;
    std::shared_ptr<mason::host::ServerConnection> far;
    std::string name;
    bool greeted = false, joined = false, closed = false, told = false, marked = false;
};

class Replay {
public:
    Replay(sbg_content* content, const sbg_rules_host& rules, const Script& script, std::ostream& out) : content_(*content), rules_(rules), script_(script), out_(out) {
        home_ = fs::temp_directory_path() / ("stonebreak-replay-" + std::to_string(std::chrono::steady_clock::now().time_since_epoch().count()));
        fs::create_directories(home_);
    }
    ~Replay() {
        clients_.clear();
        server_.reset();
        std::error_code ignored;
        fs::remove_all(home_, ignored);
    }

    void run() {
        open();
        header();
        for (const std::string& line : script_.join) {
            out_.line(line);
            input(line);
            tick();
        }
        tick();
        settle();
        forget();
        out_.cubes("cubes", world());
        for (const std::string& line : script_.begin) {
            out_.line(line);
            input(line);
        }
        took_.clear();
        for (size_t t = 0; t < script_.ticks.size(); t++) {
            out_.line("tick " + std::to_string(t));
            for (const std::string& line : script_.ticks[t]) {
                if (line.starts_with("cubes ")) {
                    come_back();
                    continue;
                }
                out_.line(line);
                input(line);
                if (joining_ && line != "in do restart") tick();
            }
            now_ += TICK;
            tick();
            state();
            out_.changes(world());
            for (const auto& c : clients_) {
                for (const Packet& p : c->received) sent(*c, p);
                c->received.clear();
                if (c->closed && !c->told) out_.line("closed " + std::to_string(c->index));
                c->told |= c->closed;
            }
        }
        out_.cubes("end cubes", world());
        std::vector<double> sorted = took_;
        std::ranges::sort(sorted);
        std::printf("TICKS %s: median %.3f ms, 95%% %.3f ms, mean %.3f ms\n", script_.scene.c_str(), sorted[sorted.size() / 2], sorted[sorted.size() * 95 / 100],
                    std::accumulate(sorted.begin(), sorted.end(), 0.0) / static_cast<double>(sorted.size()));
    }

private:
    World& world() const { return server_->context().world(); }
    server::Level& level() const { return server_->context().level(); }

    void open() {
        server::ServerOptions options;
        options.clock = [this] { return now_; };
        server_ = std::make_unique<server::Server>(content_, rules_, options);
        server::LevelOptions land;
        land.folder = home_ / "worlds" / "recording";
        land.name = "recording";
        land.seed = script_.world_seed;
        land.chance = script_.chance_seed;
        land.nanos = [this] { return now_; };
        auto level = server::Level::open(content_, land, server_->context().rules);
        level->saving().suspend();
        saves_ = false;
        level->set_spawn({script_.spawn[0], script_.spawn[1], script_.spawn[2]});
        server_->start(std::move(level), NetAddress::local("replay"), NetAddress::tcp("127.0.0.1", 0));
    }

    void header() {
        out_.line("recording 3");
        out_.line("scene " + script_.scene);
        out_.line("world-seed " + std::to_string(script_.world_seed));
        out_.line("chance-seed " + std::to_string(script_.chance_seed));
        out_.line("players " + std::to_string(script_.players));
        out_.line(script_.quiet ? "quiet 1" : "quiet 0");
        out_.line("spawn " + bits(static_cast<float>(script_.spawn[0])) + " " + bits(static_cast<float>(script_.spawn[1])) + " " + bits(static_cast<float>(script_.spawn[2])));
    }

    // All of the land goes, a wider stretch is completed and goes to the store, and the scene's comes back from there and stays.
    void settle() {
        level().load_land({}, 60);
        level().load_land({around(LAND + 64)}, 60);
        level().load_land({}, 60);
        level().load_land({around(LAND)}, 60);
        level().hold_stream();
        world().random().restart();
    }
    cv_center around(int32_t radius) const { return server::Level::center({script_.spawn[0], script_.spawn[1], script_.spawn[2]}, radius, radius); }

    void tick() {
        const auto from = std::chrono::steady_clock::now();
        server_->tick();
        took_.push_back(std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - from).count());
        for (const auto& c : clients_) collect(*c);
        // It is read on another thread, and is there for the next tick.
        wait_for("the records of those who join", [&] { return !server_->context().parts.login->is_reading(); });
    }

    // The world is saved and closed, and opened again by another server; what follows is how everybody joins it.
    void restart() {
        level().saving().resume();
        level().saving().save_all().get();
        clients_.clear();
        out_.other_world();
        server_->finish();
        server_.reset();
        open();
        joining_ = true;
    }
    void come_back() {
        tick();
        level().load_land({}, 60);
        level().load_land({around(LAND)}, 60);
        for (const living::Ref& e : level().entities().all(true)) level().entities().remove(*e);
        level().hold_stream();
        forget();
        out_.cubes("cubes", world());
        joining_ = false;
    }

    void forget() {
        for (const auto& c : clients_) {
            for (const Packet& p : c->received) masks_.of(p);
            c->received.clear();
        }
    }

    Client& connect(bool remote) {
        if (remote && !saves_) {  // a guest is saved when he leaves
            level().saving().resume();
            saves_ = true;
        }
        auto& c = *clients_.emplace_back(std::make_unique<Client>(clients_.size(), remote));
        const auto before = server_->net().connections().all();
        c.net.connect(remote ? NetAddress::tcp("127.0.0.1", server_->tcp_port()) : NetAddress::local("replay"));
        wait_for("a connection", [&] {
            server_->tick();
            for (const auto& s : server_->net().connections().all()) {
                if (std::ranges::find(before, s) == before.end()) c.far = s;
            }
            return c.far != nullptr;
        });
        return c;
    }

    void drain(Client& c) {
        c.net.drain([&](const NetworkClient::Event& e) {
            if (e.kind == NetworkClient::Kind::disconnect) c.closed = true;
            if (e.kind != NetworkClient::Kind::packet) return;
            const Packet packet = known(e.packet);
            const auto* alive = packet.as<net::KeepAliveS2C>();
            if (alive != nullptr && alive->nonce == MARK) c.marked = true;
            else c.received.push_back(packet);
        });
    }

    void collect(Client& c) {
        if (c.remote && !c.closed) {
            const bool sent = c.far->send(Packet::of(net::KeepAliveS2C{MARK, 0}));
            wait_for("what was sent to " + std::to_string(c.index), [&] {
                drain(c);
                return c.closed || (sent && c.marked && (c.far->writable() || !c.far->active()));
            });
            c.marked = false;
        }
        drain(c);
        const server::PlayerRef self = server_->context().player(net::stable_player_id(c.name));
        if (self != nullptr && self->connection() == c.far) c.joined = true;
    }

    void send(Client& c, std::string_view name, std::string_view hex) {
        std::string bytes = from_hex(hex);
        int32_t id = -1;
        for (const auto& [number, known] : net::registry().all(PacketDirection::serverbound)) if (name == known) id = number;
        if (name == "HandshakeC2S") {
            PacketBuffer in(std::span(reinterpret_cast<const uint8_t*>(bytes.data()), bytes.size()));
            net::HandshakeC2S real = *net::registry().decode_body(PacketDirection::serverbound, id, in).as<net::HandshakeC2S>();
            real.client_secret = masks_.real(real.client_secret);
            c.name = real.username;
            c.greeted = true;
            PacketBuffer out;
            net::registry().encode_body(PacketDirection::serverbound, Packet::of(std::move(real)), out);
            bytes.assign(out.data().begin(), out.data().end());
        }
        const int64_t before = server_->net().stats().packets_in;
        if (!c.net.connection()->send(raw_of(id, std::move(bytes), std::make_integer_sequence<int32_t, NUMBERS>()))) throw std::runtime_error("not sent: " + std::string(name));
        if (c.remote) wait_for("the server to have " + std::string(name), [&] { return server_->net().stats().packets_in > before; });
    }

    ItemStack stack(const std::vector<std::string_view>& w, size_t at) const {  // block|item, number, count
        return {std::stoi(std::string(w.at(at + 1))), std::stoi(std::string(w.at(at + 2))), {}};
    }

    void input(const std::string& line) {
        const auto w = words(line);
        const size_t digits = std::string_view("in").size();
        if (w.at(1) == "set") {
            int32_t block = 0;  // once: air in the place of a plant in water leaves the water
            for (const sbg_block& b : content_.content.block_table().rows) if (w.at(5) == b.name) block = b.number;
            world().set(cell(w, 2), block);
        } else if (w.at(1) == "do") {
            call(line, w);
        } else {
            const size_t k = w[0].size() == digits ? 0 : std::stoul(std::string(w[0].substr(digits))) - 1;
            while (clients_.size() <= k) connect(false);
            send(*clients_[k], w.at(1), w.at(2));
        }
    }

    static Pos cell(const std::vector<std::string_view>& w, size_t at) {
        return {std::stoll(std::string(w.at(at))), std::stoll(std::string(w.at(at + 1))), std::stoll(std::string(w.at(at + 2)))};
    }
    static Vec3d place(const std::vector<std::string_view>& w, size_t at) { return {double_of(w.at(at)), double_of(w.at(at + 1)), double_of(w.at(at + 2))}; }
    server::Player& player(std::string_view index) const { return *server_->context().player(net::stable_player_id(clients_.at(std::stoul(std::string(index)))->name)); }

    void call(const std::string& line, const std::vector<std::string_view>& w) {
        const std::string_view what = w.at(2);
        if (what == "restart") {
            restart();
        } else if (what == "connect") {
            if (std::stoul(std::string(w.at(3))) != clients_.size()) throw std::runtime_error("connections are not in order: " + line);
            connect(w.at(4) == "remote");
        } else if (what == "close") {
            Client& c = *clients_.at(std::stoul(std::string(w.at(3))));
            c.net.connection()->close();
            c.closed = c.told = true;
            wait_for("the server to see it gone", [&] { return !c.far->active(); });
        } else if (what == "drop") {
            std::optional<Vec3f> way;
            if (w.size() > 9) way = Vec3f{float_of(w[9]), float_of(w[10]), float_of(w[11])};
            level().drop(place(w, 6), stack(w, 3), way)->s.called = 1;
        } else if (what == "dinghy") {
            level().dinghy(place(w, 3), float_of(w.at(6)))->s.called = 1;
        } else if (what == "left") {
            sbg_drop_values(static_cast<sbg_entity*>(out_.numbered(std::stoi(std::string(w.at(3)))).get()))->left = float_of(w.at(4));
        } else if (what == "state") {
            size_t at = 0;
            for (int i = 0; i < 6; i++) at = line.find(' ', at) + 1;
            const std::string state = line.substr(at);
            world().set_state(cell(w, 3), state == "-" ? TextView() : TextView(state));
        } else if (what == "snow") {
            world().set_snow(cell(w, 3), std::stoi(std::string(w.at(6))));
        } else if (what == "hurt") {
            level().place().roster()->hurt(player(w.at(3)).player_id(), place(w, 4), float_of(w.at(7)), float_of(w.at(8)));
        } else if (what == "burn") {
            player(w.at(3)).vitals().ignite(float_of(w.at(4)), float_of(w.at(5)));
        } else if (what == "hold") {
            server::Player& p = player(w.at(3));
            p.inventory().set_slot(p.inventory().selected_hotbar_slot(), {std::stoi(std::string(w.at(4))), std::stoi(std::string(w.at(5))), {}});
            p.queue_inventory_sync();
        } else if (what == "slot") {
            server::Player& p = player(w.at(3));
            ItemStack s;
            if (w.at(5) != "-") {
                s = stack(w, 5);
                if (w.size() > 8) s.state = std::string(w[8]);
            }
            p.inventory().set_slot(std::stoi(std::string(w.at(4))), s);
            p.queue_inventory_sync();
        } else {
            throw std::runtime_error("this cannot be played again: " + line);
        }
    }

    void state() {
        out_.line("world " + std::to_string(level().clock().ticks()) + " " + bits(level().weather().seconds()));
        for (const auto& [id, p] : server_->context().players()) {
            const std::string n = std::to_string(id);
            out_.line("player " + n + " " + bits(p->x()) + " " + bits(p->y()) + " " + bits(p->z()) + " " + bits(p->health()));
            if (const living::Entity* e = p->captor()) out_.line("held " + n + " " + std::to_string(out_.number(*e)));
            if (const living::Entity* e = p->seated_vehicle()) out_.line("boat " + n + " " + std::to_string(out_.number(*e)));
        }
        out_.entities(level().entities(), content_.content);
    }

    void sent(const Client& c, const Packet& packet) {
        const Packet masked = masks_.of(packet);
        PacketBuffer buffer;
        try {
            net::registry().encode_body(PacketDirection::clientbound, masked, buffer);
        } catch (const std::exception&) {
            return;  // too long: over TCP nobody gets it
        }
        const auto bytes = buffer.data();
        out_.packet("out" + (c.index == 0 ? "" : std::to_string(c.index + 1)), net::registry().name(PacketDirection::clientbound, masked),
                    std::string(reinterpret_cast<const char*>(bytes.data()), bytes.size()), WHOLE);
    }

    sbg_content& content_;
    const sbg_rules_host& rules_;
    const Script& script_;
    Writer out_;
    fs::path home_;
    int64_t now_ = 1'000'000'000;
    bool saves_ = false;
    bool joining_ = false;  // again, in the middle of it
    std::unique_ptr<server::Server> server_;
    std::vector<std::unique_ptr<Client>> clients_;
    Masks masks_;
    std::vector<double> took_;  // by each tick of the scene, milliseconds
};

}  // namespace

int main(int argc, char** argv) {
    if (argc < 7) {
        std::fprintf(stderr, "stonebreak-replay <engine> <worldgen> <resources> <rules.json> <out folder> <recording>...\n");
        return 2;
    }
    int failed = 0;
    try {
        const program::Runtime runtime({.resources = {argv[3]}, .worldgen = argv[2], .engine = argv[1]});
        const RuleTables tables = RuleTables::read(argv[4]);
        const sbg_rules_host rules = tables.host();
        fs::create_directories(argv[5]);
        for (int i = 6; i < argc; i++) {
            const fs::path from = argv[i], to = fs::path(argv[5]) / from.filename();
            try {
                const Script script = Script::read(from.string());
                std::ofstream out(to, std::ios::binary);
                Replay(runtime.content(), rules, script, out).run();
                std::printf("played %s\n", to.string().c_str());
            } catch (const std::exception& e) {
                std::printf("FAILED %s: %s\n", from.string().c_str(), e.what());
                failed++;
            }
        }
    } catch (const std::exception& e) {
        std::fprintf(stderr, "%s\n", e.what());
        return 1;
    }
    return failed == 0 ? 0 : 1;
}
