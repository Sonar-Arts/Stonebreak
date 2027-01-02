// What a server knows of a player and what it lets him do: limits, health, builds, new characters, saved ones, commands, chat, sleep and looks. Over the
// world of server_fakes.hpp; server_test.cpp has the whole server and its connections.
//   game_server_login_test <the engine's library> <the game's resources> <the folder of rules.json>
#include "server_fakes.hpp"
#include "small_rules.hpp"

#include "game/net/entity.hpp"
#include "game/net/handshake.hpp"
#include "game/server/appearance.hpp"
#include "game/server/builds.hpp"
#include "game/server/chat.hpp"
#include "game/server/commands.hpp"
#include "game/server/login.hpp"
#include "game/server/name_claims.hpp"
#include "game/server/player_inventory.hpp"
#include "game/server/server.hpp"
#include "game/server/sleep.hpp"

#include <limits>

namespace {

using namespace fakes;
using server::Builds;
using server::Player;
using server::SleepCoordinator;
using server::SpendFloor;
using saves::PlayerRecord;
namespace builds = server::builds;
using Scores = std::array<int32_t, 6>;

saves::LocalTime wall() { return saves::LocalTime::now(); }

// ---- limits -----------------------------------------------------------------------------------------------------------------------------------------

void movement() {
    constexpr int64_t T = 1'000'000'000;
    using Guard = server::MovementGuard;
    {
        Guard g;
        CHECK(g.allow_move(0, 64, 0, Guard::BURST_BLOCKS - 1, 64, 0, T));
        CHECK(!g.allow_move(31, 64, 0, 41, 64, 0, T) && g.refusals() == 1);
    }
    {
        Guard g;  // climbing has its own, and what is refused costs nothing
        CHECK(g.allow_move(0, 64, 0, 0, 64 + Guard::CLIMB_BURST_BLOCKS - 1, 0, T));
        CHECK(!g.allow_move(0, 127, 0, 0, 147, 0, T));
        CHECK(g.allow_move(0, 127, 0, 20, 127, 0, T));
    }
    {
        Guard g;
        CHECK(g.allow_move(0, 600, 0, 0, -380, 0, T) && g.allow_move(0, -380, 0, 0, -383, 0, T) && g.refusals() == 0);
    }
    {
        Guard g;
        CHECK(g.allow_move(0, 0, 0, 0, Guard::CLIMB_BURST_BLOCKS, 0, T) && !g.allow_move(0, 64, 0, 0, 74, 0, T));
        CHECK(g.allow_move(0, 64, 0, 0, 74, 0, T + 500 * MILLI));
        g.reset(T + 500 * MILLI);
        CHECK(g.allow_move(0, 74, 0, 0, 74 + Guard::CLIMB_BURST_BLOCKS, 0, T + 500 * MILLI));
    }
    {
        Guard g;
        constexpr double far = 3.0e12, none = std::numeric_limits<double>::quiet_NaN();
        CHECK(g.allow_move(far, 64, far, far + 10, 64, far, T) && !g.allow_move(far, 64, far, far + 500, 64, far, T));
        CHECK(!g.allow_move(0, 64, 0, none, 64, 0, T) && !g.allow_move(0, 64, 0, 0, none, 0, T));
        CHECK(g.should_correct(T) && !g.should_correct(T + 499 * MILLI) && g.should_correct(T + 500 * MILLI));
    }
}

// ---- health -----------------------------------------------------------------------------------------------------------------------------------------

struct Falling {
    server::PlayerVitals v{20, 20};
    int64_t now = SECOND;
    Falling() {  // he stands, and his protection is over
        report(64, GROUND);
        now += 3 * SECOND;
        report(64, GROUND);
    }
    static constexpr int16_t GROUND = net::player_flags::ON_GROUND, AIR = net::player_flags::AIRBORNE;
    float report(double y, int32_t flags) {
        now += 50 * MILLI;
        return v.on_state_report(0, y, 0, static_cast<int16_t>(flags), false, now);
    }
    float fall(double apex, double land, int32_t landing = GROUND) {
        for (double y = 64; y <= apex; y++) report(y, AIR);
        for (double y = apex; y > land; y--) report(y, AIR);
        return report(land, landing);
    }
};

void vitals() {
    using Health = net::PlayerHealthS2C;
    namespace f = net::player_flags;
    const auto near = [](float a, float b) { return std::abs(a - b) < 1e-4f; };
    CHECK(Falling().fall(64, 60) == 0 && near(Falling().fall(64, 54), 3) && near(Falling().fall(66, 61), 0.5f));
    CHECK(Falling().fall(64, 44, f::ON_GROUND | f::PARTLY_IN_WATER) == 0 && Falling().fall(64, 44, f::ON_GROUND | f::SWIMMING) == 0);
    {
        Falling b;
        for (double y = 64; y > 40; y--) b.report(y, f::AIRBORNE | f::FLYING);
        CHECK(b.report(40, f::ON_GROUND) == 0);
        b = Falling();
        b.report(64, f::AIRBORNE);
        b.report(120, f::AIRBORNE);
        CHECK(b.report(118, f::ON_GROUND) == 0);
    }
    {
        server::PlayerVitals v(20, 20);  // he comes in the air, and is protected
        const int64_t t = 5 * SECOND;
        for (int i = 0; i <= 20; i++) v.on_state_report(0, 90 - i, 0, Falling::AIR, false, t + i * 50 * MILLI);
        CHECK(v.on_state_report(0, 69, 0, Falling::GROUND, false, t + 21 * 50 * MILLI) == 0);
        server::PlayerVitals w(20, 20);
        w.on_state_report(0, 64, 0, Falling::GROUND, false, t);
        CHECK(w.is_protected(t + 100 * MILLI));
        w.on_state_report(0, 64, 0, Falling::GROUND, false, t + 600 * MILLI);
        CHECK(!w.is_protected(t + 650 * MILLI));
    }
    {
        Falling b;
        CHECK(b.v.damage(50, Health::MOB, b.now) == 20 && b.v.health() == 0 && b.v.heal(5) == 0);
        CHECK(b.v.take_dirty() && !b.v.take_dirty() && b.v.take_cause() == Health::MOB && b.v.take_cause() == Health::NONE);
        server::PlayerVitals v(15, 20);
        CHECK(v.heal(8) == 5 && v.is_full_health());
        server::PlayerVitals w(15, 20);
        w.apply_max_health(24);
        CHECK(w.health() == 19);
        w.apply_max_health(16);
        CHECK(w.health() == 16);
    }
    {
        Falling b;
        b.report(64, f::ON_GROUND | f::DODGING);
        CHECK(b.v.damage(4, Health::MOB, b.now + 100 * MILLI) == 0 && b.v.damage(4, Health::PLAYER, b.now + 100 * MILLI) == 0);
        CHECK(b.v.damage(4, Health::FALL, b.now + 100 * MILLI) == 4 && b.v.damage(4, Health::MOB, b.now + 600 * MILLI) == 4);
        Falling held;  // who says it all the time gets one
        held.report(64, f::ON_GROUND | f::DODGING);
        held.report(64, f::ON_GROUND);
        held.report(64, f::ON_GROUND | f::DODGING);
        CHECK(held.v.damage(4, Health::MOB, held.now + 400 * MILLI) == 4);
    }
    {
        Falling b;
        float cactus = 0, fire = 0;
        for (int i = 0; i < 25; i++) cactus += b.v.on_cactus_contact(true, false, 0.05f, b.now, 0.5f, 0.5f);
        CHECK(near(cactus, 1) && b.v.on_cactus_contact(true, true, 1, b.now, 0.5f, 0.5f) == 0);
        b.v.ignite(3, 0.5f);
        b.v.ignite(3, 0.5f);
        for (int i = 0; i < 100; i++) fire += b.v.on_burn_tick(0.05f);
        CHECK(near(fire, 1.5f) && !b.v.is_burning());
    }
}

// ---- builds -----------------------------------------------------------------------------------------------------------------------------------------

PlayerRecord baseline() {
    PlayerRecord r;
    r.level = 3;
    r.xp = 40;
    r.cp = 1;
    r.sp = 2;
    r.fp = 1;
    r.ap = 5;
    r.scores = {12, 10, 11, 10, 10, 10};
    r.class_order = {{"berserker"}};
    r.ability_cp = {{"berserker:p0:0", 2}};
    r.skills = {{"mining", 2}};
    r.feats = {"double_jump"};
    r.kills = {{"COW", 4}, {"SHEEP", 2}};
    r.variants = {{"COW", {"angus"}}};
    r.weaknesses = {"COW"};
    return r;
}

using Change = std::function<void(PlayerRecord&)>;

// What becomes of a report that differs from what is held.
std::optional<PlayerRecord> report_of(const Builds& b, const Change& change, const PlayerRecord& held = baseline(), const SpendFloor& floor = {}) {
    character::Character stats(b.rules());
    take_record(stats, b, held);
    PlayerRecord candidate = held;
    change(candidate);
    return builds::normalize(b, stats, held, floor, candidate);
}

void reports(const Builds& b) {
    const auto ok = [&](const Change& c) { return report_of(b, c).has_value(); };
    const auto same = report_of(b, [](PlayerRecord&) {});
    CHECK(same && same->level == 3 && same->xp == 40 && same->cp == 1 && same->ap == 5 && same->text().size() <= static_cast<size_t>(builds::MAX_ACCEPTED_BYTES));
    const auto forged = report_of(b, [](PlayerRecord& r) {
        r.level = 100;
        r.xp = 999999;
        r.cp = r.sp = r.fp = r.ap = 500;
        r.slots[0] = {1, 64, {}};
        r.blobs.put("mine", "x");
    });
    CHECK(forged && forged->level == 3 && forged->xp == 40 && forged->cp == 1 && forged->sp == 2 && forged->fp == 1 && forged->ap == 5 && forged->slots[0].count == 0
          && forged->blobs.empty());
    CHECK(!ok([](PlayerRecord& r) { r.ability_cp["berserker:p0:0"] = 11; }) && !ok([](PlayerRecord& r) { r.ability_cp["berserker:p0:0"] = 4; }));
    CHECK(!ok([](PlayerRecord& r) { r.skills["mining"] = 10; }));
    CHECK(!ok([](PlayerRecord& r) { r.feats = {"double_jump", "strong", "swift", "lucky"}; }) && !ok([](PlayerRecord& r) { r.feats = {"not-a-feat"}; }));
    CHECK(!ok([](PlayerRecord& r) { r.scores[0] = 18; }));
    CHECK(!ok([](PlayerRecord& r) { r.character = "archmage-of-everything"; }) && ok([](PlayerRecord& r) { r.character = "berserker"; }));
    CHECK(!ok([](PlayerRecord& r) { r.ability_cp = {{"berserker:0", 1}}; }));  // an ability takes no ranks
    CHECK(!ok([](PlayerRecord& r) {
        r.class_order = {{"berserker", "berserker"}};
        r.ability_cp = {{"berserker:p0:0", 1}, {"ranger:p0:0", 1}};
    }));

    PlayerRecord rich = baseline();
    rich.cp = 50;
    rich.sp = 30;
    const auto kept = report_of(b, [](PlayerRecord&) {}, rich);
    CHECK(kept && kept->cp == 50 && kept->sp == 30);
    PlayerRecord four = baseline();
    four.cp = 4;
    const auto several = report_of(b, [](PlayerRecord& r) {
        r.class_order = {{"berserker", "ranger", "rogue"}};
        r.ability_cp = {{"berserker:p0:0", 2}, {"ranger:p0:0", 1}, {"rogue:p0:0", 1}};
    }, four);
    CHECK(several && several->cp == 1 && several->class_order->size() == 3);  // the third class costs two a rank

    const auto trained = report_of(b, [](PlayerRecord& r) { r.skills["proficiency.swords"] = 1; });
    CHECK(trained && trained->sp == 2 && !ok([](PlayerRecord& r) { r.skills["proficiency.swords"] = 2; }));
    const auto undone = report_of(b, [](PlayerRecord& r) {
        r.ability_cp.clear();
        r.skills.clear();
    });
    CHECK(undone && undone->cp == 3 && undone->sp == 4 && undone->class_order->empty());
    const auto lower = report_of(b, [](PlayerRecord& r) { r.scores[0] = 11; });
    const auto lowest = report_of(b, [](PlayerRecord& r) { r.scores = {1, 1, 1, 1, 1, 1}; });
    CHECK(lower && lower->ap == 6 && lowest && lowest->ap == 62);

    // Sums that would begin again at the other end.
    static constexpr int32_t kMost = std::numeric_limits<int32_t>::max();
    CHECK(!ok([](PlayerRecord& r) { r.scores = {10, 10, kMost, kMost, 21, 21}; }));
    CHECK(!ok([](PlayerRecord& r) { r.ability_cp = {{"a:0", kMost}, {"b:0", kMost}}; }));
    CHECK(!ok([](PlayerRecord& r) { r.skills = {{"s0", kMost}, {"s1", kMost}, {"s2", kMost}}; }));
    CHECK(!ok([](PlayerRecord& r) {
        for (int i = 0; i < 5000; i++) r.skills["pad" + std::to_string(i)] = 0;
    }));
}

// What holds with rules and without.
void reports_of_anybody(const Builds& b) {
    const auto ok = [&](const Change& c) { return report_of(b, c).has_value(); };
    CHECK(!ok([](PlayerRecord& r) { r.damage_dealt = -1; }) && !ok([](PlayerRecord& r) { r.weaknesses.clear(); }));
    CHECK(!ok([](PlayerRecord& r) { r.kills["COW"] = 3; }) && !ok([](PlayerRecord& r) { r.variants["COW"] = {"highland"}; }));
    CHECK(!ok([](PlayerRecord& r) { r.kills[std::string(65, 'x')] = 3; }));
    CHECK(!ok([](PlayerRecord& r) {
        for (int i = 0; i < 2000; i++) r.variants["T" + std::to_string(i)] = {"v"};
    }));
    auto more = report_of(b, [](PlayerRecord& r) {
        r.kills = {{"COW", 5}};
        r.variants = {{"SHEEP", {"white"}}};
        r.walked = 12;
    });
    CHECK(more && more->kills["COW"] == 5 && more->kills["SHEEP"] == 2 && more->variants["COW"].contains("angus") && more->variants["SHEEP"].contains("white")
          && more->walked == 12);
}

void reports_without_rules(const Builds& b) {
    const auto ok = [&](const Change& c) { return report_of(b, c).has_value(); };
    PlayerRecord held = baseline();
    held.character = "berserker";
    held.class_order.reset();
    const auto same = report_of(b, [](PlayerRecord& r) {
        r.cp = 77;  // his points are as the server has them, whatever he says
        r.class_order = {{"berserker"}};
    }, held);
    CHECK(same && same->cp == 1 && same->character == "berserker" && !same->class_order && same->ability_cp == held.ability_cp && same->level == 3);
    CHECK(!ok([](PlayerRecord& r) { r.character = "ranger"; }) && !ok([](PlayerRecord& r) { r.ability_cp["berserker:p0:0"] = 1; }));
    CHECK(!ok([](PlayerRecord& r) { r.skills["mining"] = 3; }) && !ok([](PlayerRecord& r) { r.feats.clear(); }) && !ok([](PlayerRecord& r) { r.scores[1] = 11; }));
    CHECK(!ok([](PlayerRecord& r) { r.class_order = {{"ranger", "berserker"}}; r.ability_cp["ranger:p0:0"] = 1; }));
}

void new_builds(const Builds& b) {
    const auto made = [&](const Change& change) {
        PlayerRecord r;
        change(r);
        return builds::normalize_creation(b, r);
    };
    const auto forged = made([](PlayerRecord& r) {
        r.level = 50;
        r.xp = 9999;
        r.cp = r.sp = r.fp = 1000;
    });
    CHECK(forged && forged->level == 1 && forged->xp == 0 && forged->cp == 4 && forged->sp == 3 && forged->fp == 1 && forged->ap == 27);
    CHECK(!made([](PlayerRecord& r) { r.ability_cp = {{"berserker:p0:0", 5}}; }));
    CHECK(!made([](PlayerRecord& r) { r.scores = {13, 10, 13, 10, 10, 10}; }));
    const auto one = made([](PlayerRecord& r) {
        r.scores[0] = 40;
        r.ap = 0;
    });
    CHECK(one && one->scores[0] == 40);
    CHECK(!made([](PlayerRecord& r) { r.feats = {"tough"}; }) && made([](PlayerRecord& r) { r.feats = {"double_jump"}; }));
    const auto fresh = builds::fresh_character(b, nullptr, std::nullopt, "w", {4, 66, 9});
    CHECK(fresh && fresh->position == (std::array<double, 3>{4, 66, 9}) && fresh->slots.size() == 36 && fresh->cp == 4 && fresh->ap == 27);
}

// ---- a player and what he is -----------------------------------------------------------------------------------------------------------------------------------------

// The parts that need no more than the world of the fakes.
struct Small {
    Server server;
    server::AppearanceHandler appearance{server.ctx};
    server::ChatHandler chat{server.ctx};
    server::CommandHandler commands{server.ctx};
    server::Login login{server.ctx};

    explicit Small(const Game& game, const sbg_rules_host& rules = {}) : server(game, SBG_WORLD_DETACHED, rules) {
        server.ctx.parts.appearance = &appearance;
        server.ctx.parts.chat = &chat;
        server.ctx.parts.commands = &commands;
        server.ctx.parts.login = &login;
        server.level.set_spawn({4, 66, 9});
    }
    // Nobody is connected to him: he is like somebody far away.
    std::shared_ptr<Player> player(int32_t number = 11) { return std::make_shared<Player>(server.ctx, nullptr, number); }
};

void respec(const Game& game, const RuleTables& tables) {
    Small s(game, tables.host());
    PlayerRecord held = baseline();
    held.sp = 3;
    held.fp = 2;
    // What the server does with a report that comes with the sheet open, or closes it. True: it was accepted.
    const auto report = [&](Player& p, bool open, const Change& change) {
        PlayerRecord candidate = held;
        change(candidate);
        const auto spent = [&] { return p.progression_baseline()->text(); };
        candidate.walked = p.progression_baseline()->walked + 1;  // so that an accepted one can be told from none
        s.login.handle_player_prefs(p, {1, open, candidate.text()});
        return p.progression_baseline()->walked == candidate.walked && !spent().empty();
    };
    const auto seeded = [&](const PlayerRecord& r) {
        auto p = s.player();
        p->accept_baseline(r);
        return p;
    };
    const Change nothing = [](PlayerRecord&) {}, more = [](PlayerRecord& r) { r.ability_cp["berserker:p0:0"] = 3; }, other = [](PlayerRecord& r) {
        r.class_order = {{"ranger"}};
        r.ability_cp = {{"ranger:p0:0", 2}};
    };
    auto p = seeded(held);
    CHECK(!report(*p, false, other) && !report(*p, true, other));
    CHECK(!report(*p, true, [](PlayerRecord& r) { r.skills["mining"] = 1; }) && !report(*p, true, [](PlayerRecord& r) { r.feats.clear(); }));
    CHECK(!report(*p, true, [](PlayerRecord& r) { r.scores = {10, 12, 11, 10, 10, 10}; }));

    p = seeded(held);  // thrown away
    CHECK(report(*p, true, more) && p->respec_window_open() && p->progression_baseline()->cp == 0);
    CHECK(report(*p, false, nothing) && !p->respec_window_open() && p->progression_baseline()->cp == 1);
    p = seeded(held);  // kept
    CHECK(report(*p, true, more) && report(*p, false, more) && !report(*p, true, nothing));
    p = seeded(held);  // fought with
    CHECK(report(*p, true, more));
    p->commit_spends();
    CHECK(!p->respec_window_open() && !report(*p, true, nothing));
    p = seeded(held);  // a refusal closes it too
    CHECK(report(*p, true, more) && !report(*p, false, [](PlayerRecord& r) { r.ability_cp["berserker:p0:0"] = 5; }) && !p->respec_window_open() && !report(*p, true, nothing));

    p = seeded(held);
    CHECK(!report(*p, true, [](PlayerRecord& r) { r.feats.insert("titan"); r.level = 99; }));
    CHECK(report(*p, true, [](PlayerRecord& r) { r.feats.insert("tough"); }) && p->progression_baseline()->fp == 1);
    PlayerRecord old = held;
    old.feats.insert("titan");
    p = seeded(old);
    p->record_prefs_ack(7);
    CHECK(p->build_progression().ack_seq == 7 && p->build_progression().remaining_cp == 1);
    const auto titan = [](PlayerRecord& r) { r.feats.insert("titan"); };
    CHECK(report(*p, false, titan));
    CHECK(server::Server::is_combat_intent(Packet::of(net::EntityDamageC2S{})) && server::Server::is_combat_intent(Packet::of(net::DecoyCastC2S{}))
          && !server::Server::is_combat_intent(Packet::of(net::EntityStatusEffectC2S{})) && !server::Server::is_combat_intent(Packet::of(net::PlayerPrefsC2S{})));
}

std::string creation(const std::shared_ptr<const character::Rules>& rules, const char* background, bool with_class = true) {
    character::Character c(rules);
    c.set_background(background);
    for (int32_t i = 0; i < 27; i++) c.raise_score(i % 6);
    if (with_class) c.add_rank("berserker:p0:0");
    return c.creation();
}

std::string replaced(std::string text, std::string_view what, std::string_view with) {
    const size_t at = text.find(what);
    CHECK(at != std::string::npos);
    return at == std::string::npos ? text : text.replace(at, what.size(), with);
}

void characters(const Game& game, const RuleTables& tables) {
    Small s(game, tables.host());
    const Builds& b = *s.server.ctx.builds;
    {
        auto p = s.player();
        CHECK(s.login.seed(*p, std::nullopt));
        const sbg_character_state& has = p->stats().view().state;
        CHECK(has.talent_points == 4 && has.skill_points == 3 && has.feat_points == 1 && has.score_points == 27 && has.level == 1);
        CHECK(p->at() == (Vec3d{4, 66, 9}) && p->inventory().count_of(game.content().blocks.STONE) == 10 && p->health() == 20 && !p->appearance_stored());
    }
    {
        auto p = s.player();
        CHECK(s.login.accept_character_creation(*p, creation(b.rules(), "mercenary")));
        CHECK(p->score(SBG_STRENGTH) == 17 && p->score(SBG_CONSTITUTION) == 16 && p->score(SBG_INTELLIGENCE) == 12 && p->stats().view().state.score_points == 0);
        CHECK(std::string_view(p->stats().view().state.character) == "berserker" && p->stats().view().state.talent_points == 3);
        CHECK(p->inventory().count_of(1001) == 5 + 3 && p->appearance_stored());  // the sticks of everybody, and the background's
        character::Character mirror(b.rules());
        mirror.join(*p->creation_echo);
        mirror.publish();
        CHECK(mirror.view().state.scores[SBG_STRENGTH] == 17 && mirror.view().state.score_points == 0);
        // What his client then reports is no cheat.
        CHECK(builds::normalize(b, p->stats(), *p->progression_baseline(), p->spend_floor(), *p->progression_baseline()));
    }
    {
        auto p = s.player();
        CHECK(s.login.accept_character_creation(*p, creation(b.rules(), "tinkerer")) && p->stats().skill("tinkering") == 1 && p->stats().view().state.skill_points == 3);
        CHECK(p->creation_echo->find("\"tinkering\":1") != std::string::npos);
    }
    const std::string good = creation(b.rules(), "adventurer");
    CHECK(!server::problem_of_creation(b, good) && server::background_of_creation(good) == "adventurer" && server::background_of_creation("{}") == "adventurer");
    const auto problem = [&](const std::string& json) { return server::problem_of_creation(b, json).value_or(""); };
    CHECK(problem("") == "empty character creation data" && problem("{}") == "missing abilityScores");
    CHECK(problem(replaced(good, "\"remainingAp\":0", "\"remainingAp\":3")) == "ability scores + remaining AP too high (90), max is 87");
    CHECK(problem(replaced(good, "\"remainingAp\":0", "\"remainingAp\":-1")) == "remainingAp out of range (0-81), got -1");
    CHECK(problem(replaced(good, "\"remainingAp\":0", "\"remainingAp\":99999999999")) == "malformed character data");
    CHECK(problem(replaced(good, "\"remainingCp\":3", "\"remainingCp\":1001")) == "remainingCp out of range (0-1000), got 1001");
    CHECK(problem(replaced(good, "\"berserker\"", "\"wizard\"")) == "unknown class: wizard");
    CHECK(problem(replaced(good, "\"adventurer\"", "\"king\"")) == "unknown background: king");
    CHECK(problem(replaced(good, "\"acquiredFeats\":[]", "\"acquiredFeats\":[\"fly\"]")) == "unknown feat: fly");
    CHECK(problem(R"({"abilityScores":[1,2,3]})") == "abilityScores must have 6 values");
    CHECK(problem(R"({"abilityScores":[1,2,3,4,5,x]})") == "abilityScores contains non-integer values");
    CHECK(problem(R"({"abilityScores":[1,2,3,4,5,0]})") == "ability scores must be 1-82, got 0");
    // The first that looks like one counts, wherever it is.
    CHECK(problem(R"({"characterClass": 3, "x": {"characterClass" : null}, "characterClass":"wizard","abilityScores":[1,2,3,4,5,6]})").empty());
    {
        auto p = s.player();
        CHECK(!s.login.accept_character_creation(*p, replaced(good, "\"remainingAp\":0", "\"remainingAp\":3")) && !p->is_inventory_seeded() && !p->progression_baseline());
        CHECK(!s.login.accept_character_creation(*p, replaced(good, "\"spentAbilityCp\":{\"berserker:p0:0\":1}", "\"spentAbilityCp\":{\"berserker:p0:0\":5}")));
    }
    {  // Without rules: whoever he says he is, he has his scores and all his points.
        Small none(game);
        auto p = none.player();
        CHECK(none.login.accept_character_creation(*p, creation(b.rules(), "mercenary")));
        const sbg_character_state& has = p->stats().view().state;
        CHECK(has.character == nullptr && has.talent_points == 4 && has.rank_count == 0 && p->score(SBG_STRENGTH) == 15 && p->inventory().count_of(1001) == 5);
    }
}

// The game's own classes and backgrounds, as Java has them.
void game_rules(const Game& game, const std::filesystem::path& file) {
    const RuleTables tables = RuleTables::read(file);
    Small s(game, tables.host());
    const Builds& b = *s.server.ctx.builds;
    CHECK(b.known() && b.rules()->classes.size() == 6 && b.rules()->talent("berserker:p0:0")->talent().most == 8 && b.rules()->weapon_of("proficiency.ranged") == 3);
    auto p = s.player();
    CHECK(s.login.accept_character_creation(*p, creation(b.rules(), "mercenary")) && p->inventory().count_of(game.content().items.SWORD) == 1 && p->score(SBG_STRENGTH) == 17);
    p = s.player();
    CHECK(s.login.accept_character_creation(*p, creation(b.rules(), "tinkerer")) && p->inventory().count_of(game.content().items.TINKERING_TOOLS) == 1);

    // Ranks that are bought with the points of a level that was given here are good, and are saved.
    p = s.player();
    p->accept_baseline(*builds::fresh_character(b, nullptr, std::nullopt, "w", {}));
    CHECK(s.commands.set_level(*p, "10") == "Level set to 10");
    character::Character his(b.rules());
    take_record(his, b, *p->progression_baseline());
    for (const char* key : {"berserker:p0:0", "berserker:p1:0", "berserker:p2:0", "berserker:p0:1"}) {
        while (his.add_rank(key)) {
        }
    }
    his.publish();
    CHECK(his.view().talent_points_spent > 4);
    PlayerRecord r = *p->progression_baseline();
    r.character = his.view().state.character;
    r.class_order = {{"berserker"}};
    for (int32_t i = 0; i < his.view().state.rank_count; i++) r.ability_cp[his.view().state.ranks[i].name] = his.view().state.ranks[i].count;
    s.login.handle_player_prefs(*p, {1, false, r.text()});
    const PlayerRecord kept = record_of(*p, "w");
    CHECK(kept.level == 10 && kept.ability_cp == r.ability_cp && kept.cp == his.view().state.talent_points && kept.character == "berserker");
}

void saved(const Game& game) {
    Small s(game);
    PlayerRecord r = baseline();
    r.character = "berserker";
    r.class_order.reset();
    r.position = {120.5, 71, -33};
    r.rotation = {90, -10};
    r.slots[3] = {game.content().blocks.DIRT, 12, {}};
    r.worn[0] = {};
    r.hotbar = 3;
    r.health = 11;
    r.spectator = true;
    r.blobs.put("quest", "3");
    auto p = s.player();
    CHECK(s.login.seed(*p, r.text()));
    CHECK(p->inventory().count_of(game.content().blocks.DIRT) == 12 && p->inventory().held_item_id() == game.content().blocks.DIRT && p->health() == 11 && p->spectator);
    CHECK(!p->has_reported_position() && p->at() == (Vec3d{120.5, 71, -33}));
    p->client_secret = "kept";
    p->inventory().set_carried({game.content().blocks.STONE, 5, {}});
    const PlayerRecord again = PlayerRecord::read(record_of(*p, "w").text(), wall());
    CHECK(again.position == r.position && again.rotation == r.rotation && again.secret == "kept" && again.slots[3].count == 12 && again.health == 11 && again.world == "w");
    CHECK(again.slots[0].item == game.content().blocks.STONE && again.slots[0].count == 5 && p->inventory().carried().count == 5);  // on the cursor: in the save too
    // What nobody here knows is as it was.
    CHECK(again.character == "berserker" && again.ability_cp == r.ability_cp && again.skills == r.skills && again.cp == 1 && again.level == 3 && !again.class_order
          && again.blobs == r.blobs && !again.look);

    PlayerRecord dead = r;
    dead.health = 0;
    p = s.player();
    CHECK(s.login.seed(*p, dead.text()) && p->health() == 22 && p->at() == (Vec3d{4, 66, 9}));
    p = s.player();
    p->inventory().add(1001, 3);
    CHECK(!s.login.seed(*p, R"({"position":{"x":1}})") && p->inventory().count_of(1001) == 3 && !p->is_inventory_seeded());
}

void claims() {
    namespace c = server::claims;
    const std::string stored = c::issue_secret();
    CHECK(stored.size() == 24 && c::secret_for(stored, stored) == stored);
    const std::string other = c::secret_for("", stored);
    CHECK(other != stored && other != c::secret_for("", std::nullopt));
    CHECK(c::secret_matches("abc", "abc") && !c::secret_matches("abc", "abd") && !c::secret_matches("abc", "abcd") && !c::secret_matches("", "") && !c::secret_matches("abc", std::nullopt));
}

// ---- lines with a slash -----------------------------------------------------------------------------------------------------------------------------------------

void lines(const Game& game) {
    Small s(game);
    Client& ann = s.server.join(5, {0.5, 64, 0.5});
    Client& bob = s.server.join(6, {9.5, 64, 0.5});
    ann.player->set_username("Ann");
    Player& p = *ann.player;
    const int32_t stone = game.content().blocks.STONE;
    const auto said = [&](Client& c) {
        std::string all;
        for (const auto& m : c.take<net::ChatMessageS2C>()) all += m.sender_name + ": " + m.text + "\n";
        return all;
    };
    const auto cheats = [&](bool on) { s.server.level.edit_record().cheats = on; };

    CHECK(s.commands.handle_command(p, "/obtain stone 5") && p.inventory().count_of(stone) == 0 && said(ann) == "Server: Cheats are not enabled on this world.\n");
    cheats(true);
    CHECK(s.commands.handle_command(p, "/obtain stone 5") && p.inventory().count_of(stone) == 5);
    const auto got = ann.take();
    CHECK(got.size() == 2 && got[0].as<net::InventorySyncS2C>() && got[1].as<net::ChatMessageS2C>()->text == "Gave 5x Stone to player" && bob.take().empty());
    CHECK(s.commands.handle_command(p, "/obtain nonsense_item 1") && said(ann) == "Server: Unknown item: nonsense_item\n");
    CHECK(s.commands.obtain(p, "stone", "x") == "Invalid count: x" && s.commands.obtain(p, "stone", "0") == "Count must be greater than 0!"
          && s.commands.obtain(p, "stone", "1000") == "Count too large! Maximum is 999");

    p.accept_baseline(*builds::fresh_character(*s.server.ctx.builds, nullptr, std::nullopt, "w", {}));
    cheats(false);
    s.commands.handle_command(p, "/level 5");
    CHECK(p.level() == 1);
    cheats(true);
    for (const char* bad : {"0", "-3", "1001", "banana"}) s.commands.handle_command(p, std::string("/level ") + bad);
    CHECK(p.level() == 1);
    ann.forget();
    s.commands.handle_command(p, "/level 10");
    const auto progress = ann.take<net::ProgressS2C>();
    CHECK(p.level() == 10 && progress.size() == 1 && progress[0].remaining_cp == 31 && p.progression_baseline()->level == 10 && record_of(p, "w").cp == 31);

    cheats(false);
    CHECK(s.commands.handle_command(p, "/invincible") && !p.invincible && said(ann) == "Server: Cheats are not enabled on this world.\n");
    cheats(true);
    s.commands.handle_command(p, "/invincible");
    CHECK(p.invincible);
    s.commands.handle_command(p, "/invincible");
    CHECK(!p.invincible);
    s.commands.handle_command(p, "/invincible on");
    s.commands.handle_command(p, "/invincible on");
    CHECK(p.invincible);
    ann.forget();
    s.commands.handle_command(p, "/invincible banana");
    CHECK(said(ann) == "Server: Usage: /invincible [on|off]\n");
    cheats(false);
    s.commands.handle_command(p, "/invincible off");
    CHECK(!p.invincible);

    bob.forget();
    s.commands.handle_command(p, "/pvp on");
    CHECK(s.server.level.record().pvp && said(bob) == "Server: Ann turned PvP on.\n");  // who is connected from here is the host
    ann.forget();
    CHECK(s.commands.handle_command(p, "/spawn cow") && said(ann) == "Server: Cheats are not enabled on this world.\n");
    cheats(true);
    s.commands.handle_command(p, "/spawn cow");
    s.commands.handle_command(p, "/spawn dragon");
    s.commands.handle_command(p, "/goblins");
    CHECK(said(ann) == "Server: Failed to spawn Cow!\nServer: Unknown mob: dragon\nServer: This server has no goblins.\n");

    bob.forget();
    CHECK(!s.commands.handle_command(p, "/shrug hi") && !s.commands.handle_command(p, "/ ") && !s.commands.handle_command(p, "level 3"));
    s.chat.handle_chat(p, {"/shrug hi"});
    s.chat.handle_chat(p, {" \x07hello\x7f "});
    s.chat.handle_chat(p, {" \n "});
    CHECK(said(bob) == "Ann: /shrug hi\nAnn: hello\n");
    CHECK(server::ChatHandler::sanitize(std::string(300, 'a')).size() == 256);
    ann.forget();
    for (int i = 0; i < 20; i++) s.chat.handle_chat(p, {"spam"});
    CHECK(bob.take<net::ChatMessageS2C>().size() == 6);  // eight at once, and two are used
    const std::string told = said(ann);
    CHECK(told.find("Server: You are sending messages too fast.") != std::string::npos);
}

// Rules that know a line of their own.
void lines_of_rules(const Game& game) {
    std::string heard;
    sbg_rules_host host{};
    host.user = &heard;
    host.command = [](void* user, int32_t, const char* line) -> int32_t {
        *static_cast<std::string*>(user) += line;
        return std::string_view(line) == "/dance" ? SBG_YES : SBG_NO;
    };
    Small s(game, host);
    Client& ann = s.server.join(5, {0.5, 64, 0.5});
    CHECK(s.commands.handle_command(*ann.player, "/dance") && !s.commands.handle_command(*ann.player, "/sing") && !s.commands.handle_command(*ann.player, "hm"));
    CHECK(heard == "/dance/sing");
}

// ---- sleep -----------------------------------------------------------------------------------------------------------------------------------------

void sleep_rules() {
    using Body = SleepCoordinator::Body;
    using Use = SleepCoordinator::Use;
    const Pos bed{10, 64, 10};
    constexpr int64_t NIGHT = SBG_MIDNIGHT;
    constexpr int32_t DELAY = SleepCoordinator::FALL_ASLEEP_TICKS;
    const auto lying = [](int32_t id, float health = 20) { return Body{id, 10.5, 64, 10.5, health, true}; };
    const auto any = [](const Pos&) { return true; };
    const auto none = [](const Pos&) { return false; };
    const auto run = [&](SleepCoordinator& s, const std::vector<Body>& all, int32_t ticks) {
        SleepCoordinator::Tick last{{}, false};
        for (int32_t i = 0; i < ticks && !last.morning; i++) last = s.tick(all, NIGHT, any);
        return last;
    };
    using Woken = std::vector<int32_t>;
    {
        SleepCoordinator s;
        CHECK(s.use(lying(1), bed, SBG_NOON) == Use::not_night && s.use(lying(1), bed, SBG_DUSK - 1) == Use::not_night && !s.is_sleeping(1));
        CHECK(s.use(lying(1), bed, SBG_DUSK) == Use::fell_asleep && s.is_sleeping(1));
        CHECK(!run(s, {lying(1)}, DELAY - 1).morning);
        const auto last = s.tick({lying(1)}, NIGHT, any);
        CHECK(last.morning && last.woken == Woken{1} && !s.is_sleeping(1));
    }
    {
        SleepCoordinator s;
        const Body ben{2, 12.5, 64, 10.5, 20, true};
        s.use(lying(1), bed, NIGHT);
        CHECK(!run(s, {lying(1), ben}, DELAY * 3).morning && s.is_sleeping(1));
        s.use(ben, {12, 64, 10}, NIGHT);
        CHECK(run(s, {lying(1), ben}, DELAY).morning);
    }
    {
        SleepCoordinator s;
        const Body watcher{2, 0, 64, 0, 20, false};
        s.use(lying(1), bed, NIGHT);
        CHECK(SleepCoordinator::needed({lying(1), watcher}) == 1 && run(s, {lying(1), watcher}, DELAY).morning);
    }
    {
        SleepCoordinator s;
        s.use(lying(1), bed, NIGHT);
        CHECK(s.tick({lying(1)}, NIGHT, any).woken.empty());
        Body moved = lying(1);
        moved.z += SleepCoordinator::LEAVE_DISTANCE + 0.1;
        CHECK(s.tick({moved}, NIGHT, any).woken == Woken{1} && !s.is_sleeping(1));
        s.use(lying(1), bed, NIGHT);
        CHECK(s.tick({lying(1, 18)}, NIGHT, any).woken == Woken{1});
        s.use(lying(1), bed, NIGHT);
        CHECK(s.tick({lying(1)}, NIGHT, none).woken == Woken{1});
    }
    {
        SleepCoordinator s;
        const Body beside{1, 13, 64, 10.5, 20, true};
        s.use(beside, bed, NIGHT);
        bool early = false;
        for (int32_t i = 0; i < SleepCoordinator::SETTLE_TICKS; i++) early = early || !s.tick({beside}, NIGHT, any).woken.empty();
        CHECK(!early && s.tick({beside}, NIGHT, any).woken == Woken{1});
        s.use(beside, bed, NIGHT);
        s.tick({beside}, NIGHT, any);
        CHECK(s.tick({lying(1)}, NIGHT, any).woken.empty() && s.tick({beside}, NIGHT, any).woken == Woken{1});
    }
    {
        SleepCoordinator s;
        s.use(lying(1), bed, NIGHT);
        run(s, {lying(1)}, DELAY - 1);
        CHECK(s.use(lying(1), bed, NIGHT) == Use::got_up);
        s.use(lying(1), bed, NIGHT);
        CHECK(!s.tick({lying(1)}, NIGHT, any).morning);
        s.use(lying(2), bed, NIGHT);
        s.remove(2);
        CHECK(s.sleeping() == 1 && run(s, {lying(1)}, DELAY).morning);
    }
    {
        SleepCoordinator s;
        s.use(lying(1), bed, NIGHT);
        const auto dawn = s.tick({lying(1), lying(2)}, SBG_DAWN, any);
        CHECK(!dawn.morning && dawn.woken == Woken{1});
    }
    CHECK(SleepCoordinator::next_morning(3LL * SBG_TICKS_PER_DAY + SBG_MIDNIGHT) == 4LL * SBG_TICKS_PER_DAY && SleepCoordinator::next_morning(SBG_DUSK) == SBG_TICKS_PER_DAY
          && SleepCoordinator::next_morning(SBG_MAX_TICKS) == SBG_MAX_TICKS);
}

// ---- looks -----------------------------------------------------------------------------------------------------------------------------------------

void looks(const Game& game) {
    Small s(game);
    Client& ann = s.server.join(5, {0.5, 64, 0.5});
    Client& bob = s.server.join(6, {9.5, 64, 0.5});
    Player& p = *ann.player;
    const int64_t now = s.server.level.now;
    const auto usual = server::AppearanceHandler::binary(s.appearance.defaults());
    character::Look red = s.appearance.defaults();
    CHECK(!red.tints.empty());
    red.tints.begin()->second = 0xFF0000;
    const auto bytes = server::AppearanceHandler::binary(red);
    s.appearance.handle(p, {bytes, true}, now);
    const auto heard = bob.take<net::PlayerAppearanceS2C>();
    CHECK(heard.size() == 1 && heard[0].player_id == 5 && heard[0].appearance == bytes && p.appearance_stored());
    s.appearance.handle(p, {usual, true}, now);  // an offer, and he has one
    CHECK(bob.take().empty());
    ann.forget();
    character::Look bad = red;
    bad.items["Hat"] = "NO_SUCH_HAT";
    s.appearance.handle(p, {server::AppearanceHandler::binary(bad), false}, now);
    const auto back = ann.take<net::PlayerAppearanceS2C>();
    CHECK(back.size() == 1 && back[0].appearance == bytes && bob.take().empty());
    for (int i = 0; i < 10; i++) s.appearance.handle(p, {usual, false}, now);
    CHECK(bob.take<net::PlayerAppearanceS2C>().size() == 6);  // of eight two are used
    CHECK(server::AppearanceHandler::binary(*s.appearance.from_save(server::AppearanceHandler::json(red))) == bytes && !s.appearance.from_save("{}x") && !s.appearance.from_save({}));
    PlayerRecord r;
    r.look = server::AppearanceHandler::json(red);
    auto other = s.player();
    CHECK(s.login.seed(*other, r.text()) && other->appearance_stored() && server::AppearanceHandler::binary(other->appearance()) == bytes);
}

// ---- what he may do how often ------------------------------------------------------------------------------------------------------------------------

void player_state(const Game& game) {
    Small s(game);
    int64_t& now = s.server.level.now;
    auto p = s.player();
    const auto times = [](const std::function<bool()>& one) {
        int32_t n = 0;
        while (n < 10000 && one()) n++;
        return n;
    };
    CHECK(times([&] { return p->allow_resync(); }) == 32 && times([&] { return p->allow_drop(); }) == 20 && times([&] { return p->allow_cube_request(now); }) == 8192);
    CHECK(p->allow_claimed_death() && !p->allow_claimed_death());
    now += 10 * SECOND + 1;
    CHECK(p->allow_claimed_death() && p->allow_resync() && p->allow_drop());

    CHECK(!p->answer_keepalive(0, now));
    p->mark_keepalive_sent(3, now);
    CHECK(!p->answer_keepalive(2, now) && p->answer_keepalive(3, now + 42 * MILLI) && p->rtt_ms() == 42 && !p->answer_keepalive(3, now));

    p->start_break({1, 2, 3}, now);
    CHECK(p->is_breaking({1, 2, 3}) && !p->is_breaking({1, 2, 4}) && p->break_start_ns() == now);
    p->finish_break(now + SECOND);  // it came early: the next one has to wait for it
    p->start_break({1, 2, 4}, now);
    CHECK(p->break_start_ns() == now + SECOND);

    CHECK(p->take_held_item_change() == 0 && !p->take_held_item_change());
    p->inventory().add(1001, 1);
    CHECK(p->take_held_item_change() == 1001);
    p->record_action_seq(9);
    p->record_action_seq(4);
    CHECK(p->inventory_sync().ack == 9 && p->slot_intent_ack({1, 1, 1}) == 0);

    const int64_t seen = s.server.ctx.seen;
    p->mark_handshake_done();
    p->update_state(1, 2, 3, 0, 0);
    CHECK(s.server.ctx.seen > seen && p->is_live_in_world());
    now += 100 * MILLI;
    p->update_state(1.5, 2, 3, 0, 0);  // five blocks a second
    CHECK(std::abs(p->movement_loudness() - SBG_LOUD_WALK) < 1e-6f);
    p->set_movement_flags(net::player_flags::SPRINTING);
    CHECK(std::abs(p->movement_loudness() - SBG_LOUD_SPRINT) < 1e-6f);
    p->set_dead(true);
    CHECK(!p->is_live_in_world());
    p->set_view_distance_chunks(99);
    p->set_vertical_view_blocks(1);
    CHECK(p->view_distance_chunks() == SBG_MAX_RENDER_DISTANCE && p->vertical_view_blocks() == 32);
}

}  // namespace

int main(int, char** argv) {
    const Game game(argv[1], argv[2]);
    const RuleTables tables = small_rules();
    const sbg_rules_host host = tables.host();
    const Builds known(host), unknown(sbg_rules_host{});
    movement();
    vitals();
    reports(known);
    reports_of_anybody(known);
    reports_of_anybody(unknown);
    reports_without_rules(unknown);
    new_builds(known);
    respec(game, tables);
    characters(game, tables);
    game_rules(game, std::filesystem::path(argv[3]) / "rules.json");
    saved(game);
    claims();
    lines(game);
    lines_of_rules(game);
    sleep_rules();
    looks(game);
    player_state(game);
    return report();
}
