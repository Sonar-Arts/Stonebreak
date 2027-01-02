// A whole server with players who come over TCP and from this process: who is let in and who is not, taking over, creating a character, coming back,
// floods, silence, the console, sleep, the C interface's small parts, and the end. Over the world of server_fakes.hpp, with files of its own.
//   game_server_test <the engine's library> <the game's resources> [<libstonebreak_worldgen>: only a world with land of its own]
#include "server_fakes.hpp"
#include "small_rules.hpp"

#include "game/net/handshake.hpp"
#include "game/net/limits.hpp"
#include "game/net/names.hpp"
#include "game/net/world.hpp"
#include "game/saves/player_names.hpp"
#include "game/saves/world_files.hpp"
#include "game/server/level_saving.hpp"
#include "game/server/commands.hpp"
#include "game/server/login.hpp"
#include "game/server/name_claims.hpp"
#include "game/server/player_inventory.hpp"
#include "game/server/server.hpp"
#include "stonebreak/server.h"

#include <filesystem>
#include <fstream>
#include <limits>
#include <thread>

namespace {

using namespace fakes;
using mason::host::NetAddress;
using mason::host::NetworkClient;
using server::Player;
using server::PlayerRef;
namespace fs = std::filesystem;

struct Folder {
    fs::path path = fs::temp_directory_path() / ("sbg-server-" + std::to_string(std::chrono::steady_clock::now().time_since_epoch().count()));
    Folder() { fs::create_directories(path); }
    ~Folder() {
        std::error_code ignored;
        fs::remove_all(path, ignored);
    }
};

// The world of the fakes with a clock, weather and files.
class Kept : public fakes::Level {
public:
    Kept(const Game& game, const fs::path& folder) : Level(game), files_(folder) {
        saves::Opened opened = files_.open(saves::LocalTime::now());
        saves::WorldRecord record = opened.world ? *opened.world : saves::WorldRecord{};
        host_ = std::move(opened.player);
        if (!opened.world) {
            record.name = "test";
            record.seed = 42;
            record.spawn = {0.5, 64, 0.5};
            record.created = record.last_played = saves::LocalTime::now();
        }
        edit_record() = record;
        clock_.set(record.ticks);
        saving_ = std::make_unique<server::LevelSaving>(server::ToSave{files_, record, [this](saves::WorldRecord& w) { w.ticks = clock_.ticks(); }, [] {}, [] {}, [] {}, {}});
    }
    WorldClock& clock() override { return clock_; }
    Weather& weather() override { return weather_; }
    server::Saving& saving() override { return *saving_; }
    saves::WorldRecord record() const override { return saving_->record(); }
    void change(const std::function<void(saves::WorldRecord&)>& what) override { saving_->change(what); }
    const std::optional<saves::PlayerRecord>& host_record() const override { return host_; }
    void set_anchors(std::function<std::vector<Anchor>()> of) override { anchors = std::move(of); }
    void close() override {
        saving_->close();
        closed = true;
    }
    std::function<std::vector<Anchor>()> anchors;
    static inline bool closed = false;

private:
    const saves::WorldFiles files_;
    WorldClock clock_{6000};
    Weather weather_{0, SBG_WEATHER_CLEAR, {}, std::numeric_limits<double>::quiet_NaN()};
    std::optional<saves::PlayerRecord> host_;
    std::unique_ptr<server::LevelSaving> saving_;
};

// Somebody's program.
class Program {
public:
    explicit Program(const NetAddress& to) : connection_(net_.connect(to)) {}

    void look() {
        net_.drain([&](const NetworkClient::Event& e) {
            if (e.kind == NetworkClient::Kind::disconnect) gone = true;
            if (e.packet) got.push_back(e.packet);
        });
    }
    template <class T>
    void send(T packet) const { connection_->send(Packet::of(std::move(packet))); }
    void leave() { connection_->close(); }

    template <class T>
    std::vector<T> all() const {
        std::vector<T> out;
        for (const Packet& p : got) {
            if (const T* one = p.as<T>()) out.push_back(*one);
        }
        return out;
    }
    template <class T>
    bool has() const { return !all<T>().empty(); }
    std::string kicked() const { return has<net::KickS2C>() ? all<net::KickS2C>()[0].reason : ""; }
    bool heard(std::string_view text) const {
        for (const auto& line : all<net::ChatMessageS2C>()) {
            if (line.text.find(text) != std::string::npos) return true;
        }
        return false;
    }

    std::vector<Packet> got;
    bool gone = false;

private:
    NetworkClient net_{net::registry()};
    std::shared_ptr<mason::host::ClientConnection> connection_;
};

class Play {
public:
    Play(const Game& game, const fs::path& folder, const sbg_rules_host& rules = {}, server::ServerOptions options = {}) {
        auto made = std::make_unique<Kept>(game, folder);
        level = made.get();
        options.clock = [this] { return now; };
        local_ = NetAddress::local("server-test-" + std::to_string(++last_));
        it = std::make_unique<server::Server>(game.handle(), rules, std::move(options));
        it->start(std::move(made), local_, NetAddress::tcp("127.0.0.1", 0));
    }

    std::shared_ptr<Program> connect(bool host = false) {
        return programs_.emplace_back(std::make_shared<Program>(host ? local_ : NetAddress::tcp("127.0.0.1", it->tcp_port())));
    }
    // So many ticks.
    void run(int32_t ticks) {
        for (int32_t i = 0; i < ticks; i++) {
            now += server::Server::TICK_NANOS;
            it->tick();
            for (const auto& p : programs_) p->look();
        }
    }
    // Until something is so, on the real clock; the clock of play stands still, and keepalives with it.
    bool until(const std::function<bool()>& holds, bool ticks = true) {
        const auto end = std::chrono::steady_clock::now() + std::chrono::seconds(10);
        while (std::chrono::steady_clock::now() < end) {
            if (ticks) it->tick();
            for (const auto& p : programs_) p->look();
            if (holds()) return true;
            std::this_thread::sleep_for(std::chrono::microseconds(200));
        }
        return false;
    }
    // Long enough that an answer would be here.
    void quiet() {
        const auto end = std::chrono::steady_clock::now() + std::chrono::milliseconds(60);
        until([&] { return std::chrono::steady_clock::now() > end; });
    }
    PlayerRef player(std::string_view name) const { return it->context().player(net::stable_player_id(name)); }

    static net::HandshakeC2S hello(const std::string& name, const std::string& secret = "") { return {net::PROTOCOL_VERSION, name, secret, 0}; }
    std::string creation() const { return character::Character(it->context().builds->rules()).creation(); }
    std::shared_ptr<Program> join(const std::string& name, const std::string& secret = "", bool host = false) {
        auto p = connect(host);
        p->send(hello(name, secret));
        if (host) {
            if (!level->host_record()) p->send(net::CharacterCreationC2S{bytes(creation())});
        } else {
            CHECK(until([&] { return p->has<net::NeedsCharacterCreationS2C>() || p->has<net::WelcomeS2C>() || p->gone; }));
            if (p->has<net::NeedsCharacterCreationS2C>()) p->send(net::CharacterCreationC2S{bytes(creation())});
        }
        // The look is the last of a welcome.
        CHECK(until([&] { return p->has<net::PlayerAppearanceS2C>() || p->gone; }));
        return p;
    }
    static std::vector<uint8_t> bytes(const std::string& text) { return {text.begin(), text.end()}; }

    int64_t now = 100 * SECOND;
    Kept* level;
    std::unique_ptr<server::Server> it;

private:
    static inline int32_t last_ = 0;
    NetAddress local_;
    std::vector<std::shared_ptr<Program>> programs_;
};

fs::path file_of(const Folder& folder, const std::u16string& name) { return folder.path / "players" / (saves::file_of_player(name) + ".json"); }

void coming(const Game& game) {
    const Folder folder;
    Play play(game, folder.path);
    auto ava = play.connect();
    ava->send(net::ChatMessageC2S{"before the handshake"});
    ava->send(Play::hello("Ava"));
    CHECK(play.until([&] { return ava->has<net::NeedsCharacterCreationS2C>(); }));
    const int32_t id = net::stable_player_id("Ava");
    CHECK(ava->all<net::NeedsCharacterCreationS2C>()[0].player_id == id && ava->all<net::NeedsCharacterCreationS2C>()[0].world_seed == 42 && ava->got.size() == 1);
    ava->send(net::CharacterCreationC2S{Play::bytes(play.creation())});
    CHECK(play.until([&] { return ava->has<net::PlayerAppearanceS2C>(); }));
    const auto welcome = ava->all<net::WelcomeS2C>();
    CHECK(welcome.size() == 1 && welcome[0].player_id == id && welcome[0].client_secret.size() == 24 && welcome[0].spawn_y == 64 && welcome[0].world_seed == 42);
    CHECK(ava->got[1].as<net::WelcomeS2C>() && ava->got[2].as<net::TimeSyncS2C>() && ava->got[3].as<net::WeatherSyncS2C>() && ava->got[4].as<net::CheatsStateS2C>());
    CHECK(ava->has<net::PlayerDataS2C>() && ava->has<net::InventorySyncS2C>() && ava->has<net::PvpStateS2C>() && ava->got.back().as<net::PlayerAppearanceS2C>());
    play.run(1);
    CHECK(play.until([&] { return ava->has<net::PlayerHealthS2C>(); }) && ava->all<net::PlayerHealthS2C>()[0].health == 20);
    CHECK(play.player("Ava") && play.player("Ava")->handshake_done());

    // The next one and the first hear of each other.
    const size_t before = ava->got.size();
    auto ben = play.join("Ben");
    CHECK(ben->all<net::PlayerJoinS2C>().size() == 1 && ben->all<net::PlayerJoinS2C>()[0].username == "Ava");
    CHECK(play.until([&] { return ava->has<net::PlayerJoinS2C>(); }) && ava->all<net::PlayerJoinS2C>()[0].username == "Ben" && ava->got.size() > before);

    // A character nobody asked for, a second handshake.
    ava->send(net::CharacterCreationC2S{Play::bytes(play.creation())});
    ava->send(Play::hello("Dee"));
    play.quiet();
    CHECK(ava->all<net::WelcomeS2C>().size() == 1 && !ava->has<net::KickS2C>() && !ava->gone && !play.player("Dee") && play.player("Ava"));

    // Where players are for what comes by itself: only who said where he is, and the dead do not count as alive.
    CHECK(play.level->anchors().empty());
    ava->send(net::PlayerStateC2S{1, 64, 1, 0, 0, net::player_flags::ON_GROUND, 0, 1});
    CHECK(play.until([&] { return play.level->anchors().size() == 1; }) && play.level->anchors()[0].alive && play.level->anchors()[0].player == id);
    play.player("Ava")->set_dead(true);
    CHECK(play.level->anchors().size() == 1 && !play.level->anchors()[0].alive);

    ben->leave();
    CHECK(play.until([&] { return ava->has<net::PlayerLeaveS2C>(); }) && !play.player("Ben"));
}

void refused(const Game& game) {
    const Folder folder;
    const RuleTables tables = small_rules();
    Play play(game, folder.path, tables.host());
    const auto reason = [&](const net::HandshakeC2S& hello) {
        auto p = play.connect();
        p->send(hello);
        CHECK(play.until([&] { return p->gone; }) && !p->has<net::WelcomeS2C>());
        return p->kicked();
    };
    net::HandshakeC2S old = Play::hello("Old");
    old.protocol_version--;
    CHECK(reason(old) == "Protocol mismatch (server=" + std::to_string(net::PROTOCOL_VERSION) + ", client=" + std::to_string(net::PROTOCOL_VERSION - 1) + ")");
    for (const std::string& bad : {std::string("[SERVER]"), std::string("Bob  Smith"), std::string(" Bob"), std::string(), std::string(25, 'a')}) {
        CHECK(reason(Play::hello(bad)) == "Invalid name. " + std::string(net::PLAYER_NAME_RULE));
    }

    auto eve = play.connect();
    eve->send(Play::hello("Eve"));
    CHECK(play.until([&] { return eve->has<net::NeedsCharacterCreationS2C>(); }));
    std::string forged = play.creation();
    forged.replace(forged.find("\"remainingAp\":27"), 16, "\"remainingAp\":30");
    eve->send(net::CharacterCreationC2S{Play::bytes(forged)});
    CHECK(play.until([&] { return eve->gone; }) && !eve->has<net::WelcomeS2C>());
    CHECK(eve->kicked() == "Invalid character data: ability scores + remaining AP too high (90), max is 87");
    // Whatever the reason is, it reaches him, and he is gone: one too long for the packet did neither.
    const auto refused = [&](const char* name, std::string_view what, const std::string& with) {
        const auto who = play.connect();
        who->send(Play::hello(name));
        CHECK(play.until([&] { return who->has<net::NeedsCharacterCreationS2C>(); }));
        std::string json = play.creation();
        json.replace(json.find(what), what.size(), with);
        who->send(net::CharacterCreationC2S{Play::bytes(json)});
        CHECK(play.until([&] { return who->gone; }));
        return who->kicked();
    };
    CHECK(refused("Fay", "\"spentAbilityCp\":{}", "\"spentAbilityCp\":{\"berserker:p0:0\":5}") ==
          "Invalid character data: more spent than level 1 gives, a feat of a higher level, or ability scores + remaining AP over 87");
    CHECK(refused("Gus", "\"background\":\"", "\"background\":\"" + std::string(300, 'x')) == "Invalid character data: unknown background: " + std::string(84, 'x'));

    // What cannot be read now does not make him a new player; what makes no sense is put aside.
    fs::create_directories(file_of(folder, u"Quin"));
    CHECK(reason(Play::hello("Quin")) == server::Login::UNLOADABLE_SAVE && fs::is_directory(file_of(folder, u"Quin")) && fs::is_empty(file_of(folder, u"Quin")));
    const std::string damaged = R"({"position":{"x":1}})";
    std::ofstream(file_of(folder, u"Carol"), std::ios::binary) << damaged;
    auto carol = play.join("Carol");
    CHECK(!carol->gone && carol->heard("could not be read; it was kept as") && carol->has<net::NeedsCharacterCreationS2C>());
    fs::path aside = file_of(folder, u"Carol");
    aside += ".corrupt";
    std::ifstream in(aside, std::ios::binary);
    CHECK(in && std::string(std::istreambuf_iterator<char>(in), {}) == damaged);
}

void taken_over(const Game& game) {
    const Folder folder;
    Play play(game, folder.path);
    auto bob = play.join("Bob");
    const std::string secret = bob->all<net::WelcomeS2C>()[0].client_secret;
    const PlayerRef first = play.player("Bob");
    first->inventory().add(game.content().blocks.DIRT, 40);
    first->inventory().set_carried({game.content().blocks.CLAY, 7, {}});
    const int32_t dirt = first->inventory().count_of(game.content().blocks.DIRT);

    auto stranger = play.connect();
    stranger->send(Play::hello("Bob", "guess"));
    CHECK(play.until([&] { return stranger->gone; }) && stranger->kicked() == server::claims::ALREADY_ONLINE && play.player("Bob") == first && !bob->gone);

    // He goes on from what the first one had, also on his cursor.
    auto again = play.join("Bob", secret);
    CHECK(again->has<net::WelcomeS2C>() && !again->has<net::NeedsCharacterCreationS2C>() && again->all<net::WelcomeS2C>()[0].client_secret == secret);
    CHECK(play.until([&] { return bob->gone; }) && bob->kicked() == "You logged in from another location.");
    const PlayerRef second = play.player("Bob");
    CHECK(second != first && second && second->inventory().count_of(game.content().blocks.DIRT) == dirt && second->inventory().count_of(game.content().blocks.CLAY) == 7);
    play.quiet();
    CHECK(play.player("Bob") == second && !again->gone && !again->has<net::PlayerLeaveS2C>());  // the end of the first is not his

    // The host gets his name from whoever has it, and nobody gets it from him.
    auto host = play.join("Bob", "", true);
    CHECK(play.until([&] { return again->gone; }) && again->kicked() == server::claims::HOST_NAME && host->has<net::WelcomeS2C>() && !host->has<net::PlayerDataS2C>());
    CHECK(host->all<net::WelcomeS2C>()[0].client_secret.empty() && play.player("Bob")->is_local());
    auto late = play.connect();
    late->send(Play::hello("Bob", secret));
    CHECK(play.until([&] { return late->gone; }) && late->kicked() == server::claims::HOST_NAME && play.player("Bob")->is_local());
}

void back_again(const Game& game) {
    const Folder folder;
    const int32_t clay = game.content().blocks.CLAY;
    std::string secret;
    {
        Play play(game, folder.path);
        auto pat = play.join("Pat");
        secret = pat->all<net::WelcomeS2C>()[0].client_secret;
        play.player("Pat")->inventory().add(clay, 7);
        pat->leave();
        CHECK(play.until([&] { return !play.player("Pat"); }));
        auto next = play.join("Pat", secret);  // what he left with is being written
        CHECK(!next->has<net::NeedsCharacterCreationS2C>() && play.player("Pat")->inventory().count_of(clay) == 7 && next->all<net::WelcomeS2C>()[0].client_secret == secret);
        play.player("Pat")->inventory().add(clay, 2);

        auto host = play.join("Host", "", true);
        play.player("Host")->inventory().add(clay, 33);
        play.player("Host")->server_stats().set_level(4);
        host->send(net::DropItemC2S{});
        Kept::closed = false;
        play.it->finish();
        CHECK(Kept::closed);
        play.it->finish();
        CHECK(throws<Error>([&] { play.it->tick(); }));
    }
    {
        Play play(game, folder.path);
        auto pat = play.join("Pat");  // another program of his: it has no secret, and gets a new one
        CHECK(play.player("Pat")->inventory().count_of(clay) == 9 && pat->all<net::WelcomeS2C>()[0].client_secret != secret);
        auto host = play.join("Host", "", true);
        CHECK(play.player("Host")->inventory().count_of(clay) == 33 && play.player("Host")->level() == 4);
    }
}

void floods_and_silence(const Game& game) {
    const Folder folder;
    server::ServerOptions options;
    options.limits.packets_per_second = 50;
    options.limits.packet_burst = 200;
    options.limits.admission_timeout_millis = 300;
    options.silence_nanos = 10 * SECOND;
    Play play(game, folder.path, {}, options);
    auto quiet = play.join("Quiet"), loud = play.join("Loud"), host = play.join("Host", "", true);
    auto mute = play.connect();
    for (int i = 0; i < 400; i++) loud->send(net::KeepAliveC2S{1});
    // Why, he only hears when nothing of his was on the way any more as the line was cut.
    CHECK(play.until([&] { return loud->gone; }) && (loud->kicked().empty() || loud->kicked() == "Sending packets too fast.") && !quiet->gone);
    CHECK(play.until([&] { return mute->gone; }));  // it never said who it is

    quiet->got.clear();
    play.run(100);
    CHECK(play.until([&] { return quiet->has<net::WeatherSyncS2C>(); }));
    const auto asked = quiet->all<net::KeepAliveS2C>();
    CHECK(asked.size() == 1 && quiet->all<net::TimeSyncS2C>().size() == 1);
    play.now += 30 * MILLI;
    quiet->send(net::KeepAliveC2S{asked.empty() ? 0 : asked[0].nonce});
    CHECK(play.until([&] { return play.player("Quiet")->rtt_ms() > 0; }) && play.player("Quiet")->rtt_ms() == 30);
    play.run(300);  // more than ten seconds without a word; the host may be as silent as he likes
    CHECK(play.until([&] { return quiet->gone; }) && !play.player("Quiet") && play.player("Host") && !host->gone);
}

void host_and_console(const Game& game) {
    const Folder folder;
    Play play(game, folder.path);
    auto host = play.join("Host", "", true), ann = play.join("Ann B");
    const auto heard = [&](Program& p, const std::function<bool()>& holds) {
        (void)p;
        return play.until(holds);
    };
    ann->send(net::TimeSetC2S{13000});
    ann->send(net::WeatherSetC2S{SBG_WEATHER_STORM, true});
    ann->got.clear();
    ann->send(net::CheatsSetC2S{true});
    CHECK(heard(*ann, [&] { return ann->has<net::CheatsStateS2C>(); }) && !ann->all<net::CheatsStateS2C>()[0].enabled && !play.it->context().cheats());
    CHECK(play.level->clock().ticks() != 13000 && play.level->weather().mode() == SBG_WEATHER_CLEAR);
    ann->got.clear();
    host->send(net::TimeSetC2S{13000});
    host->send(net::TimeSetC2S{-1});
    host->send(net::WeatherSetC2S{SBG_WEATHER_STORM, false});
    host->send(net::CheatsSetC2S{true});
    CHECK(heard(*ann, [&] { return ann->has<net::CheatsStateS2C>(); }) && play.it->context().cheats());
    CHECK(ann->all<net::TimeSyncS2C>().size() == 1 && ann->all<net::TimeSyncS2C>()[0].ticks == 13000 && ann->all<net::WeatherSyncS2C>()[0].zones.size() == 1);

    server::Server& s = *play.it;
    CHECK(s.console("").empty() && s.console("help").find("kick <name>") != std::string::npos && s.console("dance").starts_with("No such command: dance"));
    CHECK(s.console("cheats") == "Cheats are on." && s.console("cheats off") == "Cheats are off." && !s.context().cheats() && s.console("cheats maybe") == "on or off?");
    CHECK(s.console("pvp on") == "PvP is on." && play.level->record().pvp);
    CHECK(s.console("time 14:30").find("2:30 PM") != std::string::npos && play.level->clock().ticks() == 8500 && s.console("time 25:00") == "No such time: 25:00");
    CHECK(s.console("time 24100").starts_with("Day 1,") && s.console("time night").starts_with("Day 1,") && play.level->clock().ticks() == 24000 + SBG_MIDNIGHT);
    CHECK(s.console("weather rain") == "The weather is rain." && play.level->weather().mode() == SBG_WEATHER_RAIN && s.console("weather snow") == "No such weather: snow");
    CHECK(s.console("list").starts_with("2 players:\n"));
    const int32_t stone = game.content().blocks.STONE;
    const int32_t had = play.player("Ann B")->inventory().count_of(stone);
    CHECK(s.console("give ann b stone 5") == "Ann B: Gave 5x Stone to player" && play.player("Ann B")->inventory().count_of(stone) == had + 5);
    CHECK(s.console("give Nobody stone") == "Nobody here is called Nobody." && s.console("level Ann B 7") == "Ann B: Level set to 7" && s.console("level Ann B") == "Ann B has level 7.");
    s.console("say the world ends at noon");
    CHECK(heard(*ann, [&] { return ann->heard("the world ends at noon"); }));
    CHECK(s.console("kick Ann B go to bed") == "Ann B was sent away." && play.until([&] { return ann->gone; }) && ann->kicked() == "go to bed");
    CHECK(s.console("save") == "Saving." && !s.wants_to_stop() && s.console("/stop") == "Stopping." && s.wants_to_stop());
}

void night(const Game& game) {
    const Folder folder;
    Play play(game, folder.path);
    auto ann = play.join("Ann", "", true), ben = play.join("Ben");
    const Pos bed{1, 64, 1};
    CHECK(play.level->world().set(bed, game.content().blocks.BED));
    const auto lie = [&](Program& p) {
        p.send(net::PlayerStateC2S{1.5, 64, 1.5, 0, 0, net::player_flags::ON_GROUND, 0, 1});
        p.send(net::BlockToggleC2S{1, 64, 1, 0});
    };
    lie(*ann);
    CHECK(play.until([&] { return ann->heard("You can only sleep at night."); }));
    play.it->console("time night");
    lie(*ann);
    CHECK(play.until([&] { return ben->heard("Ann is sleeping (1/1)."); }) && ben->has<net::PlayerSleepS2C>());
    lie(*ben);
    CHECK(play.until([&] { return ann->heard("Ben is sleeping (2/2)."); }));
    play.run(61);
    CHECK(play.until([&] { return ben->heard("Everyone slept through the night. Good morning."); }) && play.level->clock().ticks() == SBG_TICKS_PER_DAY);
    play.it->console("time night");
    ben->got.clear();
    lie(*ann);
    CHECK(play.until([&] { return ben->has<net::PlayerSleepS2C>(); }));
    ann->leave();  // nobody sees him lie there any more
    CHECK(play.until([&] { return ben->all<net::PlayerSleepS2C>().size() == 2; }) && !ben->all<net::PlayerSleepS2C>()[1].sleeping);
}

void rules_and_threads(const Game& game) {
    struct Heard {
        int32_t opened = 0, ticked = 0, left = 0, closing = 0;
        bool closed_first = false;
    } heard;
    sbg_rules_host host{};
    host.user = &heard;
    host.opened = [](void* user, sbg_server*) { return ++static_cast<Heard*>(user)->opened, int32_t{SBG_OK}; };
    host.ticked = [](void* user, float seconds) {
        static_cast<Heard*>(user)->ticked++;
        return seconds == 0.05f ? int32_t{SBG_ERROR} : int32_t{SBG_OK};  // it fails, and everything goes on
    };
    host.left = [](void* user, int32_t) { return ++static_cast<Heard*>(user)->left, int32_t{SBG_OK}; };
    host.closing = [](void* user) {
        static_cast<Heard*>(user)->closed_first = Kept::closed;
        return ++static_cast<Heard*>(user)->closing, int32_t{SBG_OK};
    };
    const Folder folder;
    Kept::closed = false;
    Play play(game, folder.path, host);
    auto ann = play.join("Ann");
    play.run(3);
    CHECK(heard.opened == 1 && heard.ticked == 3 && play.it->ticks() == 3);
    play.now += 2 * SECOND;  // five ticks are made up for, the rest is lost
    play.it->tick();
    CHECK(play.it->ticks() == 8);
    ann->leave();
    CHECK(play.until([&] { return heard.left == 1; }));

    std::thread::id ran;
    std::thread other([&] { play.it->execute_on_tick([&] { ran = std::this_thread::get_id(); }); });
    other.join();
    CHECK(ran == std::thread::id());
    play.it->tick();
    CHECK(ran == std::this_thread::get_id());
    bool now = false;
    play.it->execute_on_tick([&] { now = true; });
    CHECK(now);
    play.it->finish();
    std::thread late([&] { play.it->execute_on_tick([&] { ran = std::this_thread::get_id(); }); });
    const std::thread::id its = late.get_id();
    late.join();
    CHECK(ran == its && heard.closing == 1 && !heard.closed_first && Kept::closed);
}

// What the rules are only told of is done, whatever they make of it.
void rules_that_fail(const Game& game) {
    sbg_rules_host host{};
    host.left = host.rune_drop = [](void*, int32_t) { return int32_t{SBG_ERROR}; };
    const Folder folder;
    Play play(game, folder.path, host);
    auto ann = play.join("Ann"), ben = play.join("Ben");
    const PlayerRef him = play.player("Ben");
    him->inventory().add(game.content().blocks.CLAY, 7);
    ben->send(net::PlayerStateC2S{1, 64, 1, 0, 0, net::player_flags::ON_GROUND, 0, 1});
    ben->send(net::PlayerLifeC2S{true, 1, 64, 1});
    CHECK(play.until([&] { return him->is_dead(); }) && him->inventory().count_of(game.content().blocks.CLAY) == 0);
    ben->leave();
    CHECK(play.until([&] { return ann->has<net::PlayerLeaveS2C>(); }));
}

// It ends once it is asked to, and not in the middle of itself; nobody else walks the world while it does, and it says so when the disk did not take it.
void ending(const Game& game) {
    {
        struct Heard {
            server::Server* server = nullptr;
            int32_t refused = 0;
            std::thread other;
            std::thread::id asked, ran;
        } heard;
        sbg_rules_host host{};
        host.user = &heard;
        host.ticked = [](void* user, float) {
            auto& h = *static_cast<Heard*>(user);
            h.refused += throws<Error>([&] { h.server->finish(); }) && throws<Error>([&] { h.server->tick(); }) ? 1 : 0;
            return int32_t{SBG_OK};
        };
        host.closing = [](void* user) {  // as an autosave that comes due just now
            auto& h = *static_cast<Heard*>(user);
            h.asked = std::this_thread::get_id();
            h.other = std::thread([&h] { h.server->execute_on_tick([&h] { h.ran = std::this_thread::get_id(); }); });
            h.other.join();
            return h.ran == std::thread::id() ? int32_t{SBG_OK} : int32_t{SBG_ERROR};
        };
        const Folder folder;
        Play play(game, folder.path, host);
        heard.server = play.it.get();
        play.run(2);
        CHECK(heard.refused == 2);
        play.it->finish();
        CHECK(heard.ran == heard.asked && heard.ran != std::thread::id());
    }
    for (const bool of_player : {false, true}) {
        const Folder folder;
        Play play(game, folder.path);
        auto ann = play.join("Ann");
        fs::path taken = folder.path / "metadata.json";
        if (of_player) taken = file_of(folder, u"Ann");
        fs::create_directories(taken / "in the way");
        Kept::closed = false;
        std::string why;
        try {
            play.it->finish();
        } catch (const Error& e) {
            why = e.what();
        }
        CHECK(why.starts_with("not everything was saved: ") && Kept::closed);
        CHECK(play.until([&] { ann->look(); return ann->gone; }, false));
        play.it->finish();
    }
    const Folder folder;  // a reason that is too long for its packet is cut, and does its work
    Play play(game, folder.path);
    auto bob = play.join("Bob");
    play.it->console("kick Bob " + std::string(300, 'x'));
    CHECK(play.until([&] { return bob->gone; }) && bob->kicked() == std::string(net::MAX_REASON, 'x'));
}

void interface(const Game& game) {
    sbg_server_options o;
    sbg_server_options_init(&o);
    CHECK(o.port == -1 && o.keepalive_ticks == 100 && o.silence_nanos == 30 * SECOND && o.limits.connections == 64 && o.limits.packet_burst == 2400 && o.view == SBG_MAX_RENDER_DISTANCE);
    CHECK(sbg_server_open(&game.handle(), &o, nullptr) == nullptr && std::string_view(sbg_last_error()) == "no folder for the world");
    CHECK(sbg_server_tick(nullptr) == SBG_ERROR && sbg_server_stopping(nullptr) == SBG_NO);
    sbg_server_close(nullptr);
}

// A world with land of its own, through the C interface: somebody comes, looks around, gets something, and finds it again in the same place.
void real_land(const Game& game) {
    const Folder folder;
    const std::string at = (folder.path / "world").string();
    const int32_t clay = game.content().blocks.CLAY, id = net::stable_player_id("Ann");
    sbg_server_options o;
    sbg_server_options_init(&o);
    o.folder = at.c_str();
    o.seed = 12;
    o.address = "127.0.0.1";
    o.port = 0;
    double was[3] = {};
    for (int round = 0; round < 2; round++) {
        sbg_server* const s = sbg_server_open(&game.handle(), &o, nullptr);
        if (s == nullptr) give_up("a server with land");
        const auto until = [&](const std::function<bool()>& holds, Program& p) {
            const auto end = std::chrono::steady_clock::now() + std::chrono::seconds(20);
            while (std::chrono::steady_clock::now() < end) {
                if (sbg_server_tick(s) != SBG_OK) give_up("a tick");
                p.look();
                if (holds()) return true;
                std::this_thread::sleep_for(std::chrono::milliseconds(2));
            }
            return false;
        };
        Program ann(NetAddress::tcp("127.0.0.1", sbg_server_tcp_port(s)));
        ann.send(Play::hello("Ann"));
        CHECK(until([&] { return ann.has<net::NeedsCharacterCreationS2C>() || ann.has<net::WelcomeS2C>(); }, ann) && ann.has<net::NeedsCharacterCreationS2C>() == (round == 0));
        if (round == 0) ann.send(net::CharacterCreationC2S{Play::bytes(character::Character(server::Builds(sbg_rules_host{}).rules()).creation())});
        CHECK(until([&] { return ann.has<net::PlayerAppearanceS2C>(); }, ann));
        const net::WelcomeS2C welcome = ann.all<net::WelcomeS2C>().at(0);
        CHECK(welcome.world_seed == 12 && welcome.spawn_y > 60 && !welcome.model_path.empty());

        sbg_server_player p{};
        CHECK(sbg_server_player_get(s, id, &p) == SBG_OK && std::string_view(p.name) == "Ann" && p.joined == 1 && p.live == 0 && p.local == 0 && sbg_server_player_get(s, 1, &p) == SBG_NONE);
        sbg_server_player_get(s, id, &p);
        if (round == 0) {
            was[0] = p.at[0] + 2;
            was[1] = p.at[1];
            was[2] = p.at[2] + 1;
        }
        CHECK(round == 0 || (p.at[0] == was[0] && p.at[1] == was[1] && p.at[2] == was[2]));
        ann.send(net::PlayerStateC2S{was[0], was[1], was[2], 0, 0, net::player_flags::ON_GROUND, 0, 1});
        const Pos here{java::floor_long(was[0]), java::floor_long(was[1]), java::floor_long(was[2])};
        ann.send(net::CubeRequestC2S{{here.cube(), here.moved(0, -32, 0).cube()}});
        CHECK(until([&] { return ann.has<net::CubeDataS2C>(); }, ann) && !ann.all<net::CubeDataS2C>()[0].columns.empty());
        CHECK(sbg_server_player_get(s, id, &p) == SBG_OK && p.live == 1 && p.at[0] == was[0]);

        CHECK(sbg_server_count(s, id, clay) == (round == 0 ? 0 : 8));
        const sbg_stack stack{clay, 9, nullptr};
        if (round == 0) {
            CHECK(sbg_server_give(s, id, &stack) == SBG_OK && sbg_server_take(s, id, clay, 10) == SBG_NO && sbg_server_take(s, id, clay, 1) == SBG_YES);
            CHECK(sbg_server_hurt(s, id, 0.5f, net::PlayerHealthS2C::SELF) == 500 && sbg_server_heal(s, id, 0.25f) == 250);
        }
        sbg_stack got{};
        int32_t found = 0;
        for (int32_t i = 0; i < SBG_SLOTS; i++) found += sbg_server_slot(s, id, i, &got) == SBG_OK && got.item == clay ? got.count : 0;
        CHECK(found == 8 && sbg_server_slot(s, id, SBG_SLOTS, &got) == SBG_ERROR);
        CHECK(sbg_server_player_character(s, id)->state.level == 1 && sbg_server_world(s) != nullptr && sbg_server_entities(s) != nullptr && sbg_server_players(s, nullptr, 0) == 1);
        ann.got.clear();
        std::string said;
        CHECK(sbg_server_console(s, "say hi", nullptr, nullptr) == SBG_OK
              && sbg_server_console(s, "list", [](void* to, const char* text) { *static_cast<std::string*>(to) = text; }, &said) == SBG_OK && said.starts_with("1 player:\nAnn"));
        CHECK(until([&] { return ann.heard("hi") && sbg_server_ticks(s) > 40; }, ann));
        // Somebody names places where no land is. It is not made for him, which would take a tenth of a second for each: he hears at once that it is air.
        ann.got.clear();
        const auto asked = std::chrono::steady_clock::now();
        for (int32_t i = 1; i <= 60; i++) {
            const int32_t x = (round * 100 + i) * 20000;
            ann.send(net::BlockChangeC2S{x, 70, -x, 1, 0, "", 0});
            ann.send(net::SnowLayerC2S{x, 70, x, 2, 0});
            ann.send(net::BlockToggleC2S{-x, 70, x, 0});
            ann.send(net::ContainerViewC2S{-x, 70, -x, net::ContainerActionC2S::CHEST, false});
        }
        CHECK(until([&] { return ann.all<net::BlockChangeS2C>().size() == 60 && ann.all<net::BlockMetaS2C>().size() >= 60; }, ann) && ann.all<net::BlockChangeS2C>()[0].block == 0);
        CHECK(std::chrono::steady_clock::now() - asked < std::chrono::seconds(2));
        sbg_server_ask_to_stop(s);
        CHECK(sbg_server_stopping(s) == SBG_YES && sbg_server_stop(s) == SBG_OK && sbg_server_tick(s) == SBG_ERROR);
        sbg_server_close(s);
        CHECK(fs::exists(folder.path / "world" / "metadata.json"));
    }
}

}  // namespace

int main(int argc, char** argv) {
    const Game game(argv[1], argv[2]);
    if (argc > 3) {  // libstonebreak_worldgen
#if defined(_WIN32)
        const HMODULE library = LoadLibraryExW(fs::path(argv[3]).make_preferred().c_str(), nullptr, LOAD_WITH_ALTERED_SEARCH_PATH);
        const void* function = library == nullptr ? nullptr : reinterpret_cast<const void*>(GetProcAddress(library, "sbw_last_error"));
#else
        void* library = dlopen(argv[3], RTLD_NOW | RTLD_LOCAL);
        const void* function = library == nullptr ? nullptr : dlsym(library, "sbw_last_error");
#endif
        if (function == nullptr || sbg_worldgen(function) != SBG_OK) give_up("the generator");
        real_land(game);
        return report();
    }
    coming(game);
    refused(game);
    taken_over(game);
    back_again(game);
    floods_and_silence(game);
    host_and_console(game);
    night(game);
    rules_and_threads(game);
    rules_that_fail(game);
    ending(game);
    interface(game);
    return report();
}
