// A server whose clients mean it no good: every packet there is, in any order, with the worst values its fields can have; before a handshake, while a
// character is made, dead, taken over. Nothing of it may end the server, stop it, or make two things out of one.
//   game_server_fuzz_test <the engine's library> <the game's resources>
//       a few seconds over a made-up world, no sockets: what clients do with things keeps their number, and some thousand packets of all kinds
//   ... <libstonebreak_worldgen> [<seconds> [<seed>]]
//       a whole server with land of its own, over TCP, with and without rules. Says what it logged, and how long the longest ticks took
#include "server_beings.hpp"
#include "small_rules.hpp"

#include "game/containers/containers.hpp"
#include "game/net/entity.hpp"
#include "game/net/handshake.hpp"
#include "game/net/names.hpp"
#include "game/net/vehicle.hpp"
#include "game/net/world.hpp"
#include "game/saves/world_files.hpp"
#include "game/server/container_actions.hpp"
#include "game/server/level_saving.hpp"
#include "game/server/player_inventory.hpp"
#include "game/server/players.hpp"
#include "game/server/server.hpp"

#include <algorithm>
#include <filesystem>
#include <limits>
#include <map>
#include <mutex>
#include <random>
#include <thread>

namespace {

using namespace fakes;
using mason::host::NetAddress;
using mason::host::NetworkClient;
using server::PlayerRef;
namespace fs = std::filesystem;

constexpr double kTwo31 = 2147483648.0, kTwo63 = 9223372036854775808.0;

struct Folder {
    fs::path path = fs::temp_directory_path() / ("sbg-fuzz-" + std::to_string(std::chrono::steady_clock::now().time_since_epoch().count()));
    Folder() { fs::create_directories(path); }
    Folder(const Folder&) = delete;
    Folder& operator=(const Folder&) = delete;
    ~Folder() {
        std::error_code ignored;
        fs::remove_all(path, ignored);
    }
};

// ---- What the server said -------------------------------------------------------------------------------------------------------------------------------------

// Warnings and errors, each kind once: numbers make no new kind.
class Said {
public:
    static void hear(int32_t level, const char* text) {
        if (level < SBG_LOG_WARN || std::string_view(text).starts_with("Closing connection")) return;
        std::string kind = (level == SBG_LOG_WARN ? "warn  " : "ERROR ") + std::string(text).substr(0, 170);
        for (char& c : kind) {
            if (c >= '0' && c <= '9') c = '#';
        }
        const std::lock_guard lock(mutex());
        auto& [count, first] = all()[kind];
        if (count++ == 0) first = text;
    }
    // A part of a tick that fails is never a client's to cause.
    static int32_t failed_steps() {
        const std::lock_guard lock(mutex());
        int32_t n = 0;
        for (const auto& [kind, said] : all()) {
            if (kind.find("Tick step") != std::string::npos || kind.find("Tick task") != std::string::npos || kind.find("led to failed") != std::string::npos) n += said.first;
        }
        return n;
    }
    static void print() {
        const std::lock_guard lock(mutex());
        for (const auto& [kind, said] : all()) std::printf("%7d  %s\n", said.first, said.second.substr(0, 260).c_str());
    }

private:
    static std::mutex& mutex() {
        static std::mutex one;
        return one;
    }
    static std::map<std::string, std::pair<int32_t, std::string>>& all() {
        static std::map<std::string, std::pair<int32_t, std::string>> of;
        return of;
    }
};

// ---- Values ---------------------------------------------------------------------------------------------------------------------------------------------------

class Dice {
public:
    explicit Dice(uint64_t seed) : random_(seed) {}

    bool one_in(int32_t n) { return below(n) == 0; }
    int32_t below(int32_t n) { return static_cast<int32_t>(random_() % static_cast<uint64_t>(n)); }
    int32_t between(int32_t low, int32_t high) { return low + below(high - low + 1); }
    template <class T>
    const T& of(const std::vector<T>& all) { return all[static_cast<size_t>(below(static_cast<int32_t>(all.size())))]; }

    int32_t whole() {
        static const std::vector<int32_t> worst{0, 1, -1, 2, 15, 16, 31, 32, 64, 127, 128, 255, 256, 32767, 32768, 65535, 65536, INT32_MAX, INT32_MAX - 1, INT32_MIN, INT32_MIN + 1};
        return one_in(4) ? static_cast<int32_t>(random_()) : of(worst);
    }
    int8_t tiny() { return static_cast<int8_t>(one_in(3) ? below(256) : between(-1, 15)); }
    int64_t large() {
        static const std::vector<int64_t> worst{0, 1, -1, 1 << 30, int64_t{1} << 31, -(int64_t{1} << 31), int64_t{1} << 32, int64_t{1} << 58, INT64_MAX, INT64_MIN, INT64_MAX - 32, INT64_MIN + 32};
        return one_in(4) ? static_cast<int64_t>(random_()) : of(worst);
    }
    float real() {
        using Limits = std::numeric_limits<float>;
        static const std::vector<float> worst{0.0f,           -0.0f,          1.0f,  -1.0f, 0.5f, 1e-7f, 1e10f, -1e10f, 1e20f, -1e20f, Limits::max(), -Limits::max(), Limits::denorm_min(),
                                              Limits::infinity(), -Limits::infinity(), Limits::quiet_NaN()};
        return one_in(2) ? static_cast<float>(between(-2000, 2000)) / 100.0f : of(worst);
    }
    double far() {  // a packet writes what is no number as 0
        static const std::vector<double> worst{0.0, 1e300, -1e300, kTwo31, -kTwo31, kTwo31 - 1, kTwo31 + 64, kTwo63, -kTwo63, 1e15, -1e15, 3e7, 640, 639.999, -384, -384.001, -448, 4736};
        return of(worst);
    }
    std::string text(int32_t most) {
        static const std::vector<std::string> parts{"a", " ", "/", "\n", "\"", "\\", "\xC3\xA9", "\xF0\x9F\x90\xB8", "\xFF", "%n", "^", "=", ";", "|", ":", ",", "{", "}", "[", "]", "0", "-1", "99999999999999999999", "stone", "facing", "NORTH", "anim", "half"};
        std::string out;
        for (int32_t n = one_in(8) ? most : below(24); n > 0 && static_cast<int32_t>(out.size()) < most; n--) out += of(parts);
        return out.substr(0, static_cast<size_t>(most));
    }

private:
    std::mt19937_64 random_;
};

// ---- Packets --------------------------------------------------------------------------------------------------------------------------------------------------

// What one of them knows of the world, so that some of what he sends is believed.
struct Aim {
    Vec3d at{0.5, 64, 0.5};                // where he may say he is
    std::vector<int32_t> blocks, items;    // that there are
    std::vector<int32_t> entities;         // their numbers on the wire
    std::vector<int32_t> players;
    std::vector<Pos> cells;                // with something in them
    std::string creation;                  // a good one
    int32_t sent = 0;                      // so many, which numbers what he does
};

Pos cell(Dice& d, const Aim& a) {
    if (!a.cells.empty() && d.one_in(2)) return d.of(a.cells);
    return {java::floor_long(a.at.x) + d.between(-5, 5), java::floor_long(a.at.y) + d.between(-4, 4), java::floor_long(a.at.z) + d.between(-5, 5)};
}
struct Cell32 {
    int32_t x, y, z;
};
Cell32 cell32(Dice& d, const Aim& a) {
    if (d.one_in(12)) return {d.whole(), d.one_in(2) ? d.whole() : 64, d.whole()};
    const Pos p = cell(d, a);
    return {static_cast<int32_t>(p.x), static_cast<int32_t>(p.y), static_cast<int32_t>(p.z)};
}
Vec3d place(Dice& d, const Aim& a) {
    if (d.one_in(12)) return {d.far(), d.one_in(2) ? d.far() : 64, d.far()};
    return {a.at.x + d.between(-60, 60) / 10.0, a.at.y + d.between(-30, 30) / 10.0, a.at.z + d.between(-60, 60) / 10.0};
}
int32_t entity(Dice& d, const Aim& a) { return a.entities.empty() || d.one_in(8) ? d.whole() : d.of(a.entities); }

std::string block_state(Dice& d) {
    static const std::vector<std::string> usual{"",
                                                "facing=NORTH",
                                                "facing=NORTH;half=top;climb=EAST",
                                                "door:open=true;facing=EAST",
                                                "^facing=EAST,anim=Open",
                                                "chest:1,64,|||",
                                                "campfire:state=Lit;camp=v2|3|Gruk",
                                                "wall=north",
                                                "north",
                                                "half:set;low=5;high=3",
                                                "sb_wooden_bucket_water"};
    return d.one_in(3) ? d.text(net::BlockChangeC2S::MAX_STATE) : d.of(usual);
}

net::NetItemStack stack(Dice& d, const Aim& a) {
    const int32_t item = d.one_in(10) ? d.whole() & INT32_MAX : d.of(d.one_in(2) ? a.blocks : a.items);
    return {item, d.one_in(6) ? d.whole() & INT32_MAX : d.between(1, 70), d.one_in(4) ? std::optional(block_state(d)) : std::nullopt};
}

std::vector<CubePos> cubes(Dice& d, const Aim& a) {
    std::vector<CubePos> out(static_cast<size_t>(d.one_in(12) ? net::MAX_LISTED_CUBES : d.below(40)));
    const Pos here{java::floor_long(a.at.x), java::floor_long(a.at.y), java::floor_long(a.at.z)};
    for (CubePos& c : out) c = d.one_in(20) ? CubePos{d.large(), d.large(), d.large()} : here.moved(d.between(-6, 6) * 32, d.between(-3, 3) * 32, d.between(-6, 6) * 32).cube();
    return out;
}

// Something that was JSON once.
std::string json(Dice& d, const std::string& good) {
    std::string out = good;
    if (d.one_in(3)) return out;
    static const std::vector<std::string> numbers{"-1", "1e999", "-1e999", "99999999999999999999999", "2147483648", "0", "NaN", "null", "[]", "{}", "\"\"", "1e-999"};
    for (int32_t n = d.between(1, 6); n > 0 && !out.empty(); n--) {
        const auto at = static_cast<size_t>(d.below(static_cast<int32_t>(out.size())));
        switch (d.below(4)) {
            case 0: out.erase(at, static_cast<size_t>(d.between(1, 40))); break;
            case 1: out.insert(at, d.text(40)); break;
            case 2: out.insert(at, out.substr(at / 2, 60)); break;
            default:
                if (const size_t colon = out.find(':', at); colon != std::string::npos) out.replace(colon + 1, std::min<size_t>(out.size() - colon - 1, 2), " " + d.of(numbers));
        }
    }
    return out;
}

net::ContainerActionC2S click(Dice& d, const Aim& a, int32_t seq) {
    using Click = net::ContainerActionC2S;
    Click c;
    const Cell32 at = cell32(d, a);
    c.x = at.x;
    c.y = at.y;
    c.z = at.z;
    static const std::vector<int8_t> own{Click::HOTBAR, Click::PACK};
    c.container_kind = d.of(std::vector<int8_t>{Click::INVENTORY, Click::CHEST, Click::FURNACE});
    switch (d.below(3)) {
        case 0: c.region = d.of(own); break;
        case 1:
            c.region = c.container_kind == Click::CHEST       ? int8_t{Click::CHEST_SLOTS}
                       : c.container_kind == Click::INVENTORY ? int8_t{Click::EQUIPMENT}
                                                              : static_cast<int8_t>(d.between(Click::FURNACE_INPUT, Click::FURNACE_OUTPUT));
            break;
        default: c.region = static_cast<int8_t>(d.between(-1, 11));
    }
    c.slot = static_cast<int8_t>(d.one_in(10) ? d.tiny() : d.below(12));
    if (d.one_in(3)) {
        c.origin_region = d.of(own);
        c.origin_slot = static_cast<int8_t>(d.below(9));
    }
    c.action = static_cast<int8_t>(d.one_in(15) ? d.tiny() : d.below(15));
    c.count = static_cast<int16_t>(d.one_in(3) ? d.whole() : d.between(0, 64));
    c.shift = d.one_in(2);
    c.seq = d.one_in(3) ? 0 : seq;
    return c;
}

constexpr int32_t kKinds = 39;  // of packets below

// Any of them, when he is in the world.
Packet any(Dice& d, Aim& a, int32_t kind) {
    const int32_t seq = d.one_in(20) ? d.whole() : ++a.sent;
    switch (kind) {
        case 0:
        case 1:
        case 2: {  // most often a step that is believed: everything else depends on where he is
            const Vec3d to = d.one_in(10) ? place(d, a) : Vec3d{a.at.x + d.between(-9, 9) / 10.0, a.at.y, a.at.z + d.between(-9, 9) / 10.0};
            return Packet::of(net::PlayerStateC2S{to.x, to.y, to.z, d.one_in(6) ? d.real() : static_cast<float>(d.between(-180, 180)), d.one_in(6) ? d.real() : 0.0f,
                                                  static_cast<int16_t>(d.whole()), d.tiny(), seq});
        }
        case 3: {
            const Cell32 p = cell32(d, a);
            return Packet::of(net::BlockBreakStartC2S{p.x, p.y, p.z});
        }
        case 4: {
            const Cell32 p = cell32(d, a);
            return Packet::of(net::BlockChangeC2S{p.x, p.y, p.z, 0, static_cast<int16_t>(d.one_in(2) ? 0 : d.of(a.blocks)), block_state(d), seq});
        }
        case 5:
        case 6: {
            const Cell32 p = cell32(d, a);
            return Packet::of(net::BlockChangeC2S{p.x, p.y, p.z, static_cast<int16_t>(d.one_in(10) ? d.whole() : d.of(a.blocks)), static_cast<int16_t>(d.one_in(3) ? d.whole() : 0), block_state(d), seq});
        }
        case 7: {
            const Cell32 p = cell32(d, a);
            return Packet::of(net::BlockToggleC2S{p.x, p.y, p.z, seq});
        }
        case 8: {
            const Cell32 p = cell32(d, a);
            return Packet::of(net::SnowLayerC2S{p.x, p.y, p.z, d.tiny(), seq});
        }
        case 9: return Packet::of(net::CubeRequestC2S{cubes(d, a)});
        case 10: return Packet::of(net::CubeUnloadC2S{cubes(d, a)});
        case 11: {
            net::CubeHashesC2S h{cubes(d, a), {}};
            for (size_t i = 0; i < h.cubes.size(); i++) h.hashes.push_back(d.whole());
            return Packet::of(std::move(h));
        }
        case 12: {
            if (d.one_in(200)) return Packet::of(net::CubeAckC2S{d.whole(), d.whole(), d.real()});  // this one costs him his connection
            const float wants = d.real();
            return Packet::of(net::CubeAckC2S{d.one_in(4) ? net::CubeAckC2S::MAX_PROCESSED : d.below(40), d.one_in(4) ? net::CubeAckC2S::MAX_PROCESSED : d.below(40), wants >= 0 && std::isfinite(wants) ? wants : 0});
        }
        case 13: return Packet::of(net::ViewDistanceC2S{d.one_in(3) ? d.whole() : 8, d.one_in(3) ? d.whole() : 64});
        case 14: return Packet::of(net::DropItemC2S{stack(d, a), seq});
        case 15: return Packet::of(net::HotbarSelectC2S{d.one_in(8) ? d.below(256) : d.below(9)});
        case 16:
        case 17:
        case 18: return Packet::of(click(d, a, seq));
        case 19: {
            const Cell32 p = cell32(d, a);
            return Packet::of(net::ContainerViewC2S{p.x, p.y, p.z, d.tiny(), d.one_in(2)});
        }
        case 20: return Packet::of(net::CraftC2S{d.text(200), d.whole()});
        case 21: return Packet::of(net::ConsumeHeldC2S{d.one_in(4) ? d.whole() : d.of(a.items), seq});
        case 22: return Packet::of(net::InventoryResyncC2S{});
        case 23: {
            const Vec3d p = place(d, a);
            return Packet::of(net::FishingRodC2S{p.x, p.y, p.z, d.real(), d.real(), d.real(), seq});
        }
        case 24: return Packet::of(net::PlayerPrefsC2S{d.whole(), d.one_in(2), json(d, a.creation)});
        case 25: {
            const Vec3d p = place(d, a);
            return Packet::of(net::PlayerLifeC2S{d.one_in(2), p.x, p.y, p.z});
        }
        case 26: {
            const std::string look = json(d, R"({"body":"stonebreak:Player","slots":{"hair":"short","hat":"none"},"colors":{"skin":"#ffccaa"}})");
            return Packet::of(net::PlayerAppearanceC2S{{look.begin(), look.end()}, d.one_in(2)});
        }
        case 27: return Packet::of(net::PlayerDamageC2S{a.players.empty() || d.one_in(6) ? d.whole() : d.of(a.players), d.real(), d.tiny(), d.tiny(), static_cast<int8_t>(d.between(-1, 3)), d.one_in(2)});
        case 28:
        case 29: return Packet::of(net::EntityDamageC2S{entity(d, a), d.real(), d.tiny(), d.tiny(), static_cast<int8_t>(d.between(-1, 3)), d.one_in(2)});
        case 30: return Packet::of(net::EntityKnockbackC2S{entity(d, a), d.real(), d.real(), d.real(), d.real()});
        case 31: return Packet::of(net::EntityStatusEffectC2S{entity(d, a), d.tiny(), d.real(), d.real()});
        case 32: return Packet::of(net::EntityShearC2S{entity(d, a)});
        case 33: {
            net::ProjectileSpawnC2S s;
            const Vec3d p = place(d, a);
            s.kind = static_cast<int8_t>(d.one_in(6) ? d.tiny() : d.between(1, 9));
            s.x = p.x;
            s.y = p.y;
            s.z = p.z;
            s.vx = d.real();
            s.vy = d.real();
            s.vz = d.real();
            for (int32_t n = d.below(9); n > 0; n--) s.params.push_back(d.real());
            s.seq = seq;
            return Packet::of(std::move(s));
        }
        case 34: return Packet::of(d.one_in(3) ? net::ChatMessageC2S{"/" + d.of(std::vector<std::string>{"obtain", "spawn", "pvp", "invincible", "level", "goblins"}) + " " + d.text(60)} : net::ChatMessageC2S{d.text(256)});
        case 35: {
            const Vec3d p = place(d, a);
            return Packet::of(net::VehicleActionC2S{static_cast<int8_t>(d.between(-1, 4)), entity(d, a), p.x, p.y, p.z, d.real(), seq});
        }
        case 36: {
            const Vec3d p = place(d, a);
            return Packet::of(net::VehicleMoveC2S{entity(d, a), p.x, p.y, p.z, d.real(), d.tiny(), d.tiny()});
        }
        case 37:
            switch (d.below(6)) {
                case 0: return Packet::of(net::EntityResyncC2S{});
                case 1: return Packet::of(net::DecoyCastC2S{});
                case 2: return Packet::of(net::RuneHoldC2S{d.whole(), d.one_in(2)});
                case 3: return Packet::of(net::TimeSetC2S{d.large()});
                case 4: return Packet::of(net::WeatherSetC2S{d.below(8), d.one_in(2)});
                default: return Packet::of(net::KeepAliveC2S{d.large()});
            }
        default: {
            net::RuneCastC2S r;
            const Vec3d p = place(d, a);
            r.cast_id = d.whole();
            r.x = p.x;
            r.y = p.y;
            r.z = p.z;
            r.dx = d.real();
            r.dy = d.real();
            r.dz = d.real();
            r.damage_mult = d.real();
            for (int32_t n = d.below(64); n > 0; n--) r.runes.push_back(d.below(SBG_RUNES));
            return Packet::of(std::move(r));
        }
    }
}

void know(const Content& content, Aim& a) {
    for (int32_t i = 1; i < 4000; i++) {
        if (content.block(i) != nullptr) a.blocks.push_back(i);
        if (content.item(i) != nullptr) a.items.push_back(i);
    }
}

// ---- Nothing out of nothing ---------------------------------------------------------------------------------------------------------------------------------

using Goods = std::map<int32_t, int64_t>;

void count(Goods& to, const ItemStack& s) {
    if (!s.empty()) to[s.item] += s.count;
}

// Everything there is of each item: on two players, in a chest and in a furnace that nobody lights, and what they threw away.
Goods all_goods(const fakes::Server& s, const std::vector<Client*>& who, Containers& containers, const Pos& chest, const Pos& furnace) {
    Goods out;
    for (const Client* c : who) {
        const server::PlayerInventory& has = c->player->inventory();
        for (int32_t i = 0; i < server::PlayerInventory::TOTAL_SLOTS; i++) count(out, has.slot(i));
        for (int32_t i = 0; i < server::PlayerInventory::EQUIPMENT_SLOTS; i++) count(out, has.equipment(i));
        count(out, has.carried());
    }
    for (const ItemStack& x : containers.need(SBG_CHEST, chest)->stacks()) count(out, x);
    for (const ItemStack& x : containers.need(SBG_FURNACE, furnace)->stacks()) count(out, x);
    for (const ItemStack& x : s.level.drops) count(out, x);
    return out;
}

void keeps_its_number(const Game& game, uint64_t seed) {
    Dice d(seed);
    fakes::Server s(game);
    server::ContainerActions containers(s.ctx);
    server::PlayerHandler players(s.ctx);
    s.ctx.parts.containers = &containers;
    s.ctx.parts.players = &players;
    Aim a;
    know(game.content(), a);
    const Pos chest{1, 64, 0}, furnace{-1, 64, 0};
    a.cells = {chest, furnace};
    CHECK(s.level.world().set(chest, game.content().blocks.CHEST) && s.level.world().set(furnace, game.content().blocks.FURNACE));
    const std::vector<Client*> who{&s.join(7, a.at), &s.join(8, a.at)};
    for (const Client* c : who) {
        for (int32_t i = 0; i < 20; i++) {
            const net::NetItemStack x = stack(d, a);
            c->player->inventory().add(x.item, std::min(x.count, 5), x.state);  // few of each, and many kinds
        }
    }
    const Goods before = all_goods(s, who, s.level.containers(), chest, furnace);
    CHECK(before.size() > 5);
    for (int32_t i = 0; i < 6000; i++) {
        server::Player& p = *d.of(who)->player;
        s.level.now += SECOND;  // so that throwing away is never too often
        try {
            switch (d.below(8)) {
                case 0: players.handle_drop_item(p, {stack(d, a), i}); break;
                case 1: p.inventory().select_hotbar_slot(d.below(9)); break;
                case 2: {  // what lies there is picked up again
                    if (s.level.drops.empty()) break;
                    const auto at = static_cast<size_t>(d.below(static_cast<int32_t>(s.level.drops.size())));
                    const ItemStack lies = s.level.drops[at];
                    s.level.drops.erase(s.level.drops.begin() + static_cast<std::ptrdiff_t>(at));
                    const int32_t taken = players.try_pickup(p.at(), 2, net::NetItemStack::of(lies));
                    if (taken < lies.count) s.level.drops.push_back({lies.item, lies.count - taken, lies.state});
                    break;
                }
                default: players.handle_container_action(p, click(d, a, i + 1));
            }
        } catch (const Error&) {  // a click that gets no answer; it may not have done half of it
        }
        if (i % 50 == 0 || i == 5999) {
            if (all_goods(s, who, s.level.containers(), chest, furnace) != before) {
                std::fprintf(stderr, "seed %llu: after %d clicks there is more or less of something than before\n", static_cast<unsigned long long>(seed), i);
                CHECK(false);
                return;
            }
        }
    }
    ++checks;
}

// ---- A whole server -----------------------------------------------------------------------------------------------------------------------------------------

// The made-up world with entities of its own, a clock, weather, and files nobody looks at.
class Made : public beings::Level {
public:
    Made(const Game& game, const fs::path& folder) : beings::Level(game), files_(folder) {
        saves::WorldRecord record;
        record.name = "fuzz";
        record.seed = 42;
        record.spawn = {0.5, 64, 0.5};
        record.created = record.last_played = saves::LocalTime::now();
        edit_record() = record;
        saving_ = std::make_unique<server::LevelSaving>(server::ToSave{files_, record, [this](saves::WorldRecord& w) { w.ticks = clock_.ticks(); }, [] {}, [] {}, [] {}, {}});
    }
    WorldClock& clock() override { return clock_; }
    Weather& weather() override { return weather_; }
    server::Saving& saving() override { return *saving_; }
    saves::WorldRecord record() const override { return saving_->record(); }
    void change(const std::function<void(saves::WorldRecord&)>& what) override { saving_->change(what); }
    void tick(float seconds) override {
        beings::Level::tick(seconds);
        entities().tick(seconds);
        containers().tick(seconds);
        made.clear();
    }
    void close() override { saving_->close(); }

private:
    const saves::WorldFiles files_;
    WorldClock clock_{6000};
    Weather weather_{0, SBG_WEATHER_CLEAR, {}, std::numeric_limits<double>::quiet_NaN()};
    std::unique_ptr<server::LevelSaving> saving_;
};

// One program. It comes, makes itself a character, does this and that, and goes or is thrown out.
class Foe {
public:
    Foe(const NetAddress& to, std::string name, const Aim& a) : aim(a), name_(std::move(name)), host_(to.is_local), connection_(net_.connect(to)) {}

    void act(Dice& d, const std::map<std::string, std::string>& secrets, int32_t packets) {
        if (!greeted_) {
            if (d.one_in(3)) {
                send(any(d, aim, d.below(kKinds)));  // before he has said who he is
                return;
            }
            greeted_ = true;
            const auto secret = secrets.find(name_);
            const bool knows = secret != secrets.end() && !d.one_in(3);
            net::HandshakeC2S hello{d.one_in(15) ? d.whole() : net::PROTOCOL_VERSION, d.one_in(15) ? d.text(30) : name_, knows ? secret->second : d.text(20), d.below(256)};
            send(Packet::of(std::move(hello)));
            asked_ = asked_once_ = host_;  // nobody asks the host for a character
            return;
        }
        if (asked_) {
            asked_ = false;
            const std::string made = json(d, d.one_in(2) ? aim.creation : std::string("{}"));
            send(Packet::of(net::CharacterCreationC2S{{made.begin(), made.end()}}));
            if (!d.one_in(6)) asked_ = !welcomed;
        }
        if (!welcomed) {
            send(any(d, aim, d.below(kKinds)));
            if (d.one_in(4)) asked_ = asked_once_;
            return;
        }
        for (int32_t i = 0; i < packets; i++) send(any(d, aim, d.below(kKinds)));
        if (d.one_in(40)) send(Packet::of(net::HandshakeC2S{net::PROTOCOL_VERSION, name_, "", 0}));
    }
    void look(std::map<std::string, std::string>& secrets) {
        net_.drain([&](const NetworkClient::Event& e) {
            if (e.kind == NetworkClient::Kind::disconnect) gone = true;
            if (e.packet.as<net::NeedsCharacterCreationS2C>()) asked_ = asked_once_ = true;
            if (const auto* w = e.packet.as<net::WelcomeS2C>()) {
                welcomed = true;
                secrets[name_] = w->client_secret;
                aim.at = {w->spawn_x, w->spawn_y, w->spawn_z};
            }
            if (const auto* p = e.packet.as<net::PlayerPositionS2C>()) aim.at = {p->x, p->y, p->z};
        });
    }
    void leave() { connection_->close(); }
    void send(const Packet& p) { connection_->send(p); }
    const std::string& name() const { return name_; }

    Aim aim;
    bool gone = false, welcomed = false;

private:
    const std::string name_;
    const bool host_;
    NetworkClient net_{net::registry(), [](const std::string&) {}};
    std::shared_ptr<mason::host::ClientConnection> connection_;
    bool greeted_ = false, asked_ = false, asked_once_ = false;
};

// Rules that allow everything they are asked, and make creatures that stand still.
struct Lax {
    const RuleTables tables = small_rules();
    server::Server* server = nullptr;
    int64_t last = 0;
    std::vector<living::Ref> made;

    sbg_rules_host host() {
        sbg_rules_host h = tables.host();
        h.user = this;
        h.spawn = [](void* user, int32_t type, int32_t, const double at[3], int64_t* who) {
            Lax& of = *static_cast<Lax*>(user);
            if (of.server == nullptr) return int32_t{SBG_NO};
            server::Level& level = of.server->context().level();
            const sbg_entity_desc d = {&beings::still(), static_cast<sbg_place*>(&level.place()), ++of.last, 42, at[0], at[1], at[2], type, SBG_AS_CREATURE};
            const living::Ref e = beings::own(sbg_entity_create(&d));
            level.entities().add(*e);
            of.made.push_back(e);
            *who = d.who;
            return int32_t{SBG_YES};
        };
        const auto allow = [](sbg_allowed* out) {
            *out = {30, 12, 10, 3, 0.5f, 8};
            return int32_t{SBG_YES};
        };
        static const auto allowed = allow;
        h.ability_hit = [](void*, int32_t, int64_t, int32_t, int32_t, sbg_allowed* out) { return allowed(out); };
        h.effect = [](void*, int32_t, int64_t, int32_t, sbg_allowed* out) { return allowed(out); };
        h.worth = [](void*, int64_t) { return int32_t{INT32_MAX / 2}; };
        h.life_steal = [](void*, int32_t, float dealt) { return dealt; };
        return h;
    }
};

struct Times {
    std::vector<std::pair<double, int64_t>> longest;  // milliseconds, tick
    double all = 0;
    void take(double ms, int64_t tick) {
        all += ms;
        longest.emplace_back(ms, tick);
        std::ranges::sort(longest, std::greater<>());
        if (longest.size() > 6) longest.pop_back();
    }
};

struct Run {
    bool tcp = false;
    double seconds = 0;   // or so many ticks
    int32_t ticks = 0;
    int32_t foes = 5;
    int32_t packets = 12;  // of each in a turn
};

void play(server::Server& s, const Game& game, const NetAddress& to, Dice& d, const Run& run, const std::function<void()>& pass) {
    Aim usual;
    know(game.content(), usual);
    usual.creation = character::Character(s.context().builds->rules()).creation();
    std::map<std::string, std::string> secrets;
    std::vector<std::unique_ptr<Foe>> foes;
    const std::vector<std::string> names{"Ann", "Ben", "Cid", "Dee", "Eve", "Flo"};
    Times times;
    const auto end = std::chrono::steady_clock::now() + std::chrono::duration<double>(run.seconds);
    for (int64_t turn = 0; run.ticks > 0 ? turn < run.ticks : std::chrono::steady_clock::now() < end; turn++) {
        while (static_cast<int32_t>(foes.size()) < run.foes) foes.push_back(std::make_unique<Foe>(to, d.of(names), usual));
        // What can be hit, sat in and clicked.
        std::vector<int32_t> entities, players;
        for (const living::Ref& e : s.context().entities().all(false)) {
            if (e->s.network >= 0) entities.push_back(e->s.network);
        }
        for (const auto& [id, p] : s.context().players()) players.push_back(id);
        for (const auto& f : foes) {
            f->aim.entities = entities;
            f->aim.players = players;
            f->act(d, secrets, run.packets);
            if (const PlayerRef p = s.context().player(net::stable_player_id(f->name())); p && p->has_reported_position()) {
                f->aim.at = p->at();
                if (d.one_in(3)) {  // something to do it with
                    const int32_t slot = d.below(36);
                    p->inventory().set_slot(slot, {d.of(d.one_in(2) ? usual.blocks : usual.items), d.between(1, 64), std::nullopt});
                }
                if (d.one_in(10)) p->inventory().set_slot(p->inventory().selected_hotbar_slot(), {d.of(std::vector<int32_t>{game.content().items.BOW, game.content().items.STAFF, game.content().items.FISHING_ROD, game.content().items.DINGHY, game.content().items.SHEARS}), 1, std::nullopt});
                if (d.one_in(10)) p->inventory().add(game.content().items.ARROW, 20);
                if (d.one_in(10)) {
                    const BlockNumbers& b = game.content().blocks;
                    const Pos at{java::floor_long(f->aim.at.x) + d.between(-2, 2), java::floor_long(f->aim.at.y) + d.between(-1, 1), java::floor_long(f->aim.at.z) + d.between(-2, 2)};
                    f->aim.cells.push_back(at);
                    if (f->aim.cells.size() > 12) f->aim.cells.erase(f->aim.cells.begin());
                    const int32_t what = d.of(std::vector<int32_t>{b.CHEST, b.FURNACE, b.CAMPFIRE, b.MEAT_RACK, b.BED, b.OAK_DOOR, b.WORKBENCH, b.SNOW, b.LIMESTONE_STALAGMITE, b.BLUEBERRY_BUSH, b.PALISADE});
                    if (s.context().world().loaded(at) && s.context().world().set(at, what)) {
                        for (const auto& [kind, block] : {std::pair{SBG_CHEST, b.CHEST}, std::pair{SBG_FURNACE, b.FURNACE}, std::pair{SBG_CAMPFIRE, b.CAMPFIRE}, std::pair{SBG_MEAT_RACK, b.MEAT_RACK}}) {
                            if (block == what) s.context().level().containers().placed(kind, at);
                        }
                    }
                }
                if (d.one_in(60)) p->set_health(0.5f);
            }
            if (d.one_in(250)) f->leave();
        }
        if (d.one_in(30)) s.console(d.of(std::vector<std::string>{"cheats on", "cheats off", "pvp on", "pvp off", "time night", "time day", "save", "list", "weather storm", "kick Ann", "give Ben stone 64"}));
        pass();
        const auto began = std::chrono::steady_clock::now();
        s.tick();
        times.take(std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - began).count(), turn);
        for (const auto& f : foes) {
            if (!d.one_in(5)) f->look(secrets);
        }
        std::erase_if(foes, [](const auto& f) { return f->gone; });
        if (run.tcp) std::this_thread::sleep_for(std::chrono::milliseconds(1));
    }
    std::printf("%lld ticks; the longest turns, ms:", static_cast<long long>(s.ticks()));
    for (const auto& [ms, tick] : times.longest) std::printf(" %.1f", ms);
    std::printf("; %zu entities in the end\n", s.context().entities().all(true).size());
}

void made_up(const Game& game, uint64_t seed) {
    const Folder folder;
    Dice d(seed);
    Lax lax;
    int64_t now = 100 * SECOND;
    server::ServerOptions options;
    options.clock = [&] { return now; };
    const NetAddress local = NetAddress::local("fuzz-" + std::to_string(seed));
    {
        server::Server s(game.handle(), seed % 2 == 0 ? lax.host() : sbg_rules_host{}, std::move(options));
        auto level = std::make_unique<Made>(game, folder.path);
        for (int64_t x = -8; x <= 8; x++) {
            for (int64_t z = -8; z <= 8; z++) level->world().set({x, 63, z}, game.content().blocks.DIRT);
        }
        s.start(std::move(level), local, std::nullopt);
        lax.server = &s;
        play(s, game, local, d, {.ticks = 1200}, [&] { now += server::Server::TICK_NANOS; });
        s.finish();
        lax.made.clear();
        lax.server = nullptr;
    }
    CHECK(Said::failed_steps() == 0);
}

void over_tcp(const Game& game, double seconds, uint64_t seed) {
    const Folder folder;
    Dice d(seed);
    Lax lax;
    const auto machine = [] { return static_cast<int64_t>(std::chrono::duration_cast<std::chrono::nanoseconds>(std::chrono::steady_clock::now().time_since_epoch()).count()); };
    for (int32_t round = 0; round < 2; round++) {  // the second one reads what the first has saved
        server::ServerOptions options;
        options.limits.packets_per_second = options.limits.packet_burst = 1e9;  // here it is not about floods
        options.limits.bytes_per_second = options.limits.byte_burst = 1e12;
        options.max_view = 10;
        server::Server s(game.handle(), seed % 2 == 0 ? lax.host() : sbg_rules_host{}, std::move(options));
        server::LevelOptions at;
        at.folder = folder.path / "world";
        at.name = "fuzz";
        at.seed = 12;
        at.nanos = machine;
        s.start(server::Level::open(game.handle(), at, s.context().rules), std::nullopt, NetAddress::tcp("127.0.0.1", 0));
        lax.server = &s;
        play(s, game, NetAddress::tcp("127.0.0.1", s.tcp_port()), d, {.tcp = true, .seconds = seconds / 2}, [] {});
        const auto began = std::chrono::steady_clock::now();
        s.finish();
        std::printf("ended in %.1f s\n", std::chrono::duration<double>(std::chrono::steady_clock::now() - began).count());
        lax.server = nullptr;
        lax.made.clear();
    }
    CHECK(Said::failed_steps() == 0);
}

}  // namespace

int main(int argc, char** argv) {
    const Game game(argv[1], argv[2]);
    sbg_log_to(&Said::hear);
    if (argc > 3) {
#if defined(_WIN32)
        const HMODULE library = LoadLibraryExW(fs::path(argv[3]).make_preferred().c_str(), nullptr, LOAD_WITH_ALTERED_SEARCH_PATH);
        const void* function = library == nullptr ? nullptr : reinterpret_cast<const void*>(GetProcAddress(library, "sbw_last_error"));
#else
        void* library = dlopen(argv[3], RTLD_NOW | RTLD_LOCAL);
        const void* function = library == nullptr ? nullptr : dlsym(library, "sbw_last_error");
#endif
        if (function == nullptr || sbg_worldgen(function) != SBG_OK) give_up("the generator");
        over_tcp(game, argc > 4 ? std::atof(argv[4]) : 20, argc > 5 ? std::strtoull(argv[5], nullptr, 10) : 1);
        Said::print();
        return report();
    }
    for (uint64_t seed = 1; seed <= 3; seed++) keeps_its_number(game, seed);
    for (uint64_t seed = 1; seed <= 2; seed++) made_up(game, seed);
    Said::print();
    return report();
}
