// What clients are told of entities: whom each of them hears of, what is sent of them (the same bytes as Java: entity-values.txt), and when.
//   server_entities_test <engine> <resources> <test resources>/network
#include "server_beings.hpp"

#include "game/figures/behaviours.hpp"
#include "game/server/combat.hpp"
#include "game/server/entities.hpp"
#include "game/vehicles/boat.hpp"
#include "stonebreak/figures.h"
#include "stonebreak/options.h"

#include <bit>
#include <charconv>
#include <fstream>
#include <set>
#include <sstream>

using namespace stonebreak;
using namespace beings;
using mason::host::ReplicationPacket;
using mason::host::ReplicationServer;
using server::EntityHandler;

namespace {

constexpr double kChunk = 16;

struct Stage {
    explicit Stage(const fakes::Game& game, const sbg_rules_host& rules = {}) : server(game, SBG_WORLD_DETACHED, rules), level(game), entities(server.ctx) {
        server.ctx.set_level(&level);
        server.ctx.parts.entities = &entities;
    }
    ~Stage() { entities.on_session_end(); }

    fakes::Client& join(int32_t number, double x, double z, int32_t view) {
        fakes::Client& c = server.join(number, {x, 64, z});
        c.player->set_view_distance_chunks(view);
        entities.on_peer_joined(*c.player);
        return c;
    }
    Ref cow(double x, double z) {
        const Ref e = level.creature(SBG_COW, {x, 64, z});
        entities.on_entity_spawned(*e);
        return e;
    }
    void walk(Entity& e, double to, int ticks) {
        const double from = e.s.x;
        for (int i = 1; i <= ticks; ++i) {
            e.s.x = from + (to - from) * i / ticks;
            entities.tick();
        }
    }

    fakes::Server server;
    Level level;
    EntityHandler entities;
};

// ---- Whom a player hears of

bool within(const fakes::Game& game, double ex, double ez, double px, double pz, int32_t view) {
    Stage s(game);
    Viewer v(s.join(1, px, pz, view));
    return v.count(Event::SPAWN, s.cow(ex, ez)->s.network) == 1;
}

void interest(const fakes::Game& game) {
    constexpr int32_t kLeast = SBG_MIN_RENDER_DISTANCE;
    CHECK(within(game, 5, 5, 12, 12, kLeast));
    // The longer axis counts, not the distance.
    CHECK(within(game, 5 * kChunk, 5 * kChunk, 0, 0, 5));
    CHECK(!within(game, 5 * kChunk, 5 * kChunk, 0, 0, 4));
    // So many chunks away is still near.
    CHECK(within(game, 8 * kChunk, 0, 0, 0, 8));
    CHECK(!within(game, 9 * kChunk, 0, 0, 0, 8));
    // Just below 0 is another chunk.
    CHECK(within(game, -0.5, -0.5, (kLeast - 1) * kChunk + 0.5, -8, kLeast));
    CHECK(!within(game, -0.5, 0, kLeast * kChunk + 0.5, 0, kLeast));
    CHECK(within(game, 0.5, 0, kLeast * kChunk + 0.5, 0, kLeast));
    // Where in its chunk does not matter.
    CHECK(within(game, 80.1, 0, 15.9, 0, 5));
    CHECK(!within(game, 95.9, 0, 0.1, 0, 4));

    // It is let go farther out than it is taken in.
    Stage s(game);
    Viewer v(s.join(1, 0, 0, 8));
    const Ref cow = s.cow(8 * kChunk, 0);
    for (int past = 1; past <= 3; ++past) {
        cow->s.x = (8 + past) * kChunk;
        s.entities.tick();
        s.entities.tick();  // the crossing counts from the next one on
        CHECK((v.count(Event::DESPAWN, cow->s.network) == 1) == (past == 3));
    }
}

void tracking(const fakes::Game& game) {
    constexpr int32_t kView = 4;
    {  // it walks into view, and out
        Stage s(game);
        Viewer v(s.join(1, 8, 8, kView));
        const Ref cow = s.cow((kView + 3) * kChunk + 8, 8);
        const int32_t id = cow->s.network;
        s.entities.tick();
        CHECK(v.count(Event::SPAWN, id) == 0);
        s.walk(*cow, (kView - 1) * kChunk + 8, 120);
        s.entities.tick();
        CHECK(v.count(Event::SPAWN, id) == 1);
        s.walk(*cow, (kView + 4) * kChunk + 8, 160);
        s.entities.tick();
        CHECK(v.count(Event::DESPAWN, id) == 1);
    }
    {  // the player goes and comes back
        Stage s(game);
        fakes::Client& c = s.join(1, 8, 8, kView);
        Viewer v(c);
        const int32_t id = s.cow(24, 8)->s.network;
        CHECK(v.count(Event::SPAWN, id) == 1);
        c.player->update_state(8 + (kView + 2) * kChunk, 64, 8, 0, 0);
        s.entities.tick();
        CHECK(v.count(Event::DESPAWN, id) == 0);
        c.player->update_state(8 + (kView + 4) * kChunk, 64, 8, 0, 0);
        s.entities.tick();
        CHECK(v.count(Event::DESPAWN, id) == 1);
        c.player->update_state(8, 64, 8, 0, 0);
        s.entities.tick();
        CHECK(v.count(Event::SPAWN, id) == 2);
    }
    {  // nothing moves, nothing is sent
        Stage s(game);
        Viewer v(s.join(1, 8, 8, kView));
        const int32_t id = s.cow(24, 8)->s.network;
        for (int i = 0; i < 50; ++i) s.entities.tick();
        CHECK(v.count(Event::SPAWN, id) == 1);
        CHECK(v.count(Event::DESPAWN, id) == 0);
    }
    {  // each from where he is
        Stage s(game);
        Viewer near(s.join(1, 8, 8, kView)), far(s.join(2, 8 + 20 * kChunk, 8, kView));
        const Ref cow = s.cow(24, 8);
        CHECK(near.count(Event::SPAWN, cow->s.network) == 1);
        CHECK(far.count(Event::SPAWN, cow->s.network) == 0);
        s.walk(*cow, 8 + 18 * kChunk, 400);
        s.entities.tick();
        CHECK(near.count(Event::DESPAWN, cow->s.network) == 1);
        CHECK(far.count(Event::SPAWN, cow->s.network) == 1);
    }
    {  // the same player with a new connection starts with nothing
        Stage s(game);
        fakes::Client& before = s.join(7, 8, 8, kView);
        Viewer old(before);
        const Ref cow = s.cow(24, 8);
        CHECK(old.count(Event::SPAWN, cow->s.network) == 1);
        s.server.ctx.remove(*before.player);
        Viewer fresh(s.join(7, 8, 8, kView));
        CHECK(fresh.count(Event::SPAWN, cow->s.network) == 1);
        s.walk(*cow, 30, 10);
        CHECK(old.count(Event::MOVE, cow->s.network) == 0);
        CHECK(fresh.count(Event::MOVE, cow->s.network) > 0);
    }
    {  // gone before its crossing counted
        Stage s(game);
        Viewer v(s.join(1, 8, 8, kView));
        const Ref cow = s.cow((kView + 3) * kChunk + 8, 8);
        cow->s.x = 24;
        s.entities.tick();
        CHECK(v.count(Event::SPAWN, cow->s.network) == 0);
        s.entities.on_entity_despawned(*cow);
        s.entities.tick();
        CHECK(v.count(Event::SPAWN, cow->s.network) == 0);
        CHECK(s.entities.entity(cow->s.network) == nullptr);
    }
    {  // who lost track hears all of it again; numbers go up from 1, in the order they came
        Stage s(game);
        const Ref first = s.level.creature(SBG_COW, {9, 64, 8}), second = s.level.creature(SBG_SHEEP, {10, 64, 8});
        s.level.entities().tick(0.05f);
        s.entities.on_session_start();
        CHECK(first->s.network == 1 && second->s.network == 2);
        fakes::Client& c = s.join(1, 8, 8, kView);
        Viewer v(c);
        std::vector<int32_t> order;
        for (const Event& e : v.events()) {
            if (e.kind == Event::SPAWN) order.push_back(e.id);
        }
        CHECK((order == std::vector<int32_t>{1, 2}));
        s.entities.on_peer_resync(*c.player);
        const auto packets = c.take<ReplicationPacket>();
        CHECK(!packets.empty());
        // A copy that is right stays; a client that has none gets them.
        Viewer anew(c);
        for (const ReplicationPacket& p : packets) c.player->send(p);
        CHECK(anew.count(Event::SPAWN, 1) == 1 && anew.count(Event::SPAWN, 2) == 1);
    }
}

// ---- Health and effects

void status(const fakes::Game& game) {
    constexpr float kMost = 10;  // a cow's
    const auto said = [](Viewer& v) {
        std::vector<int64_t> out;
        for (const Event& e : v.events()) {
            if (e.kind == Event::NUMBER && e.field == server::replicas::STATUS) out.push_back(e.number);
        }
        return out;
    };
    Stage s(game);
    Viewer v(s.join(1, 0, 0, 8));
    const Ref cow = s.cow(3, 0);
    CHECK(cow->s.max_health == kMost);
    s.entities.tick();
    CHECK(said(v).empty());
    cow->wound(7.5f);
    cow->affect(SBG_EFFECT_FLAT_FOOTED, 3, 0, -1);
    s.entities.tick();
    s.entities.tick();
    CHECK(said(v) == std::vector{server::replicas::pack_status(0.25f, 1 << SBG_EFFECT_FLAT_FOOTED)});

    // Who comes later hears it with the cow.
    Viewer late(s.join(2, 0, 0, 8));
    CHECK(!late.events().empty() && late.events()[0].kind == Event::SPAWN);
    CHECK(said(late).size() == 1);
}

// Every clip of every creature goes over the wire as one byte from the second time on.
void clips() {
    std::set<std::string> all;
    for (int32_t type = 0; type < SBG_ENTITY_TYPES; ++type) {
        for (int32_t b = 0; b < SBG_MOB_BEHAVIOURS; ++b) all.insert(behaviours::clip(type, b));
    }
    struct Host final : mason::host::ReplicationHost {
        std::string spawn_data(int32_t) override { return ""; }
        bool send(int32_t, ReplicationPacket packet, bool) override {
            last = packet.data.size();
            return true;
        }
        size_t last = 0;
    } host;
    ReplicationServer out(server::replicas::schema(), {16, 2, 1000, 10, 0.005f, 0.5f});
    out.viewer(1, 0, 0, 1000);
    const auto say = [&](int32_t id, int32_t type, const std::string& clip, bool first) {
        auto& states = out.states().entity(id, type, 0, 64, 0, 0).text(clip);
        if (type == SBG_COW) states.text("Default").integer(server::replicas::pack_status(1, 0)).integer(0);
        if (first) {
            out.track();
        } else {
            out.tick();
        }
        out.flush(host);
        return host.last;
    };
    constexpr size_t kCoded = 4;
    say(7, SBG_COW, "", true);
    CHECK(say(7, SBG_COW, "Wingflap", false) > std::string("Wingflap").size());
    for (const std::string& c : all) say(7, SBG_COW, c, false);
    for (const std::string& c : all) CHECK(say(7, SBG_COW, c, false) == kCoded);
    // Who sits in a boat is another text each time, and leaves the numbers to the clips.
    say(8, SBG_DINGHY, "", true);
    for (int i = 0; i < 300; ++i) CHECK(say(8, SBG_DINGHY, std::to_string(i) + ",-2;p7;-", false) > kCoded);
    CHECK(say(7, SBG_COW, "Wingflap", false) == kCoded);
}

// ---- The same bytes as Java

std::string unquoted(const std::string& s) { return s.substr(1, s.size() - 2); }  // none of them has anything to escape

template <class T>
T number(const std::string& s, int base = 10) {
    T v{};
    std::from_chars(s.data(), s.data() + s.size(), v, base);
    return v;
}
float real(const std::string& s) { return std::bit_cast<float>(number<uint32_t>(s, 16)); }

struct Wire final : mason::host::ReplicationHost {
    explicit Wire(int32_t resync) : server(server::replicas::schema(), {16, 2, resync, 10, 0.005f, 0.5f}) { server.viewer(1, 0, 0, 8); }
    std::string spawn_data(int32_t) override { return metadata; }
    bool send(int32_t, ReplicationPacket packet, bool) override {
        for (const uint8_t b : packet.data) {
            hex += "0123456789abcdef"[b >> 4];
            hex += "0123456789abcdef"[b & 15];
        }
        return true;
    }
    void flush() {
        server.flush(*this);
        hex += '/';
    }
    ReplicationServer server;
    std::string metadata = "data", hex;
};

struct Told {  // what the rules say of a creature
    std::string metadata, state, look;
    int32_t awareness = 0;
};

Ref made(Level& level, const std::string& label, int32_t type, const std::string& health) {
    const Vec3d at{3.5, 64.25, -2.5};
    const ItemNumbers& items = level.content().items;
    if (label == "block") return level.drop(at, {level.content().blocks.DIRT, 1, std::nullopt}, std::nullopt);
    if (label == "item") return level.drop(at, {items.STICK, 5, std::nullopt}, std::nullopt);
    if (label == "bucket") return level.drop(at, {items.WOODEN_BUCKET, 1, "sb_wooden_bucket_water"}, std::nullopt);
    if (label == "arrow") return level.arrow(at, {0, 0, 1}, -1);
    if (label == "bolt") return level.fire_bolt(at, {0, 0, 1}, -1, {});
    if (label == "caltrops") {
        const sbg_entity_desc d = level.desc(type, at);
        return own(sbg_caltrops_create(&d, &alone(), 75, 0.6f, 3));
    }
    if (label.starts_with("bobber")) {
        const Ref e = level.bobber(at, {0, 0, 1}, 9);
        if (label != "bobber") {
            e->s.in_water = 1;
            e->tick(0.05f);
        }
        if (label == "bobber-bite") e->tick(20);
        e->put(at);
        return e;
    }
    if (label.starts_with("orb")) {
        const Ref e = level.orb(at, 4);
        auto* const orb = static_cast<sbg_entity*>(e.get());
        if (label != "orb") CHECK(sbg_orb_relight(orb, 30) == 1 && sbg_orb_relight(orb, 30) == 1);
        if (label == "orb-out") CHECK(sbg_orb_put_out(orb) == 1);
        return e;
    }
    if (label.starts_with("dinghy")) {
        const Ref e = level.dinghy(at, 30);
        if (label == "dinghy-rowed") {
            vehicles::Boat& boat = vehicles::boat_of(*e);
            CHECK(boat.board(7) == 0 && boat.board(12) == 1);
            boat.moved(at, 30, 1, -0.5f);
        }
        return e;
    }
    const sbg_entity_desc d = level.desc(type, at, type == SBG_ILLUSION_DECOY ? 0 : SBG_AS_CREATURE);
    const Ref e = own(sbg_entity_create(&d));
    e->s.health = real(health);
    return e;
}

// One creature the rules fail at, or say too much of, is shown as one that does nothing. It keeps nobody from hearing of the others.
void shown_badly(const fakes::Game& game) {
    static const std::string endless(20000, 'x');
    Level level(game);
    const Ref e = level.creature(SBG_COW, {0, 64, 0});
    e->s.network = 1;
    const server::Rules none;
    Wire usual(1000);
    server::replicas::write_state(none, *e, usual.server.states());
    usual.server.track();
    usual.flush();
    for (const bool fails : {true, false}) {
        sbg_rules_host host{};
        if (fails) {
            host.shown = [](void*, int64_t, sbg_shown*) { return int32_t{SBG_ERROR}; };
        } else {
            host.shown = [](void*, int64_t, sbg_shown* out) {
                *out = {endless.c_str(), endless.c_str(), endless.c_str(), 1, 0};
                return int32_t{SBG_YES};
            };
        }
        const server::Rules rules(host);
        Wire wire(1000);
        CHECK(!throws<Error>([&] {
            CHECK(server::replicas::metadata_for(rules, *e) == server::replicas::metadata_for(none, *e));
            server::replicas::write_state(rules, *e, wire.server.states());
            wire.server.track();
            wire.flush();
        }));
        CHECK(wire.hex == usual.hex);
    }
}

void same_as_java(const fakes::Game& game, const std::string& folder) {
    Told told;
    sbg_rules_host host{};
    host.user = &told;
    host.shown = [](void* user, int64_t, sbg_shown* out) {
        const Told& t = *static_cast<const Told*>(user);
        *out = {t.metadata.c_str(), t.look.c_str(), t.state.c_str(), t.awareness, 0};
        return int32_t{SBG_YES};
    };
    const server::Rules rules(host), none;
    Level level(game);
    std::ifstream in(folder + "/entity-values.txt");
    CHECK(in.good());
    int schemas = 0, entities = 0, swings = 0;
    for (std::string line; std::getline(in, line);) {
        std::istringstream split(line);
        std::vector<std::string> w;
        for (std::string part; split >> part;) w.push_back(part);
        const int before = failures;
        if (w[0] == "schema") {
            ++schemas;
            const auto type = number<int32_t>(w[1]);
            const bool four = w[2] == "4";
            Wire usual(1000), wire(2);
            const auto row = [&](Wire& to, const char* anim, const char* look, int64_t status, int64_t awareness, bool first) {
                auto& out = to.server.states().entity(1, type, 1, 2, 3, 45).text(anim);
                if (four) out.text(look).integer(status).integer(awareness);
                if (first) {
                    to.server.track();
                } else {
                    to.server.tick();
                }
                to.flush();
            };
            row(usual, "", "Default", server::replicas::pack_status(1, 0), 0, true);
            row(wire, "one", "Look", 7, 1, true);
            row(wire, "two", "Other", 8, 2, false);
            for (int i = 0; i < 5; ++i) row(wire, "one", "Look", 9, 3, false);
            CHECK(usual.hex == w[3]);
            CHECK(wire.hex == w[4]);
        } else if (w[0] == "status") {
            CHECK(server::replicas::pack_status(real(w[1]), number<int32_t>(w[2])) == number<int64_t>(w[3]));
        } else if (w[0] == "entity") {
            ++entities;
            const auto type = number<int32_t>(w[2]);
            const bool script = w[1] == "script";
            const Ref e = made(level, w[1], type, w[7]);
            if (number<int32_t>(w[9]) != 0) e->affect(SBG_EFFECT_FLAT_FOOTED, 3, 0, -1);
            CHECK(e->s.type == type && e->effect_bits() == number<int32_t>(w[9]));
            if (script) e->s.max_health = real(w[8]);
            e->s.network = 1;
            e->s.yaw = 30;
            told = {unquoted(w[3]), unquoted(w[4]), unquoted(w[5]), number<int32_t>(w[6])};
            Wire wire(1000);
            wire.metadata = server::replicas::metadata_for(script ? rules : none, *e);
            CHECK(wire.metadata == unquoted(w[3]));
            server::replicas::write_state(script ? rules : none, *e, wire.server.states());
            wire.server.track();
            wire.flush();
            CHECK(wire.hex == w[10]);
        } else if (w[0] == "melee") {
            ++swings;
            const auto item = number<int32_t>(w[1]);
            CHECK(server::combat_rules::max_melee_damage(game.content(), item, false) == real(w[2]));
            CHECK(server::combat_rules::max_melee_damage(game.content(), item, true) == real(w[3]));
        } else if (w[0] == "swing") {
            CHECK(server::combat_rules::MELEE_MIN_INTERVAL_NANOS == number<int64_t>(w[1]));
            CHECK(server::combat_rules::MELEE_MAX_REACH == real(w[2]));
            CHECK(server::combat_rules::EYE_HEIGHT == real(w[3]));
        } else if (w[0] == "shot") {
            const auto rule = server::combat_rules::shot_rule(game.content(), number<int8_t>(w[1]));
            CHECK(rule && rule->live_type == number<int32_t>(w[2]) && rule->max_live == number<int32_t>(w[3]) && rule->burst == number<int32_t>(w[4])
                  && rule->refill_per_second == real(w[5]) && rule->held_item == number<int32_t>(w[6]));
        } else if (w[0] == "reach") {
            double v[9];
            for (size_t i = 0; i < 9; ++i) v[i] = std::bit_cast<double>(number<uint64_t>(w[i + 2], 16));
            CHECK(server::combat_rules::within_melee_reach({v[0], v[1], v[2]}, v + 3) == (w[1] == "1"));
        } else {
            CHECK(false);
        }
        if (failures != before) std::fprintf(stderr, "     in: %s\n", line.substr(0, 120).c_str());
    }
    CHECK(schemas == SBG_ENTITY_TYPES - 1 && entities == 19 && swings > 40);

    // Without rules a creature is told as one that does nothing.
    const Ref cow = level.creature(SBG_COW, {0, 64, 0});
    cow->s.network = 5;
    Wire alone_(1000), usual(1000);
    server::replicas::write_state(none, *cow, alone_.server.states());
    alone_.server.track();
    alone_.flush();
    usual.server.states().entity(5, SBG_COW, 0, 64, 0, 0).text("Idle").text("Default").integer(server::replicas::pack_status(1, 0)).integer(SBG_UNAWARE);
    usual.server.track();
    usual.flush();
    CHECK(alone_.hex == usual.hex);
}

}  // namespace

int main(int argc, char** argv) {
    if (argc < 4) return 2;
    const fakes::Game game(argv[1], argv[2]);
    shown_badly(game);
    same_as_java(game, argv[3]);
    clips();
    interest(game);
    tracking(game);
    status(game);
    return report();
}
