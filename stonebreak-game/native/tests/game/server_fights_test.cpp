// What hurts whom on a server: blows, abilities and shots of players as their clients tell of them, creatures' blows and arrows on players, falls and
// what stings, death and life again, being carried off; and what goes with an angler and a boat.
//   server_fights_test <engine> <resources>
#include "server_beings.hpp"

#include "game/items.hpp"
#include "game/minds/noise.hpp"
#include "game/net/world.hpp"
#include "game/server/combat.hpp"
#include "game/server/entities.hpp"
#include "game/server/fishing.hpp"
#include "game/server/health.hpp"
#include "game/server/locator.hpp"
#include "game/server/player_inventory.hpp"
#include "game/server/players.hpp"
#include "game/server/sleep.hpp"
#include "game/server/vehicles.hpp"
#include "game/vehicles/boat.hpp"
#include "stonebreak/player.h"

#include <algorithm>
#include <cmath>
#include <limits>

using namespace stonebreak;
using namespace beings;
using fakes::Client;
using mason::host::Packet;
using server::HitKind;
namespace flags = net::player_flags;

namespace {

constexpr Vec3d kFeet{0.5, 64, 0.5};

// Rules that allow what the test says, and write down what they hear.
struct Script {
    bool abilities = false, shears = false;
    sbg_allowed allowed{};
    std::vector<std::string> heard;
    int32_t worth = 0;

    static Script& of(void* user) { return *static_cast<Script*>(user); }
    sbg_rules_host host() {
        sbg_rules_host h{};
        h.user = this;
        h.ability_hit = [](void* user, int32_t, int64_t, int32_t kind, int32_t crit, sbg_allowed* out) {
            of(user).heard.push_back(std::string("hit ") + (kind == SBG_KIND_MELEE ? "melee" : "ability") + (crit != 0 ? " crit" : ""));
            *out = of(user).allowed;
            return of(user).abilities ? 1 : 0;
        };
        h.effect = [](void* user, int32_t, int64_t, int32_t effect, sbg_allowed* out) {
            *out = of(user).allowed;
            return of(user).abilities && effect != SBG_EFFECT_AMPLIFIED ? 1 : 0;
        };
        h.shot = [](void* user, int32_t player, const sbg_cast* cast) {
            of(user).heard.push_back("shot " + std::to_string(player) + " " + std::to_string(cast->kind) + " " + std::to_string(cast->param_count));
            return of(user).abilities ? 1 : 0;
        };
        h.rune_drop = [](void* user, int32_t player) {
            of(user).heard.push_back("drop " + std::to_string(player));
            return int32_t{SBG_OK};
        };
        h.life_steal = [](void* user, int32_t player, float dealt) { return of(user).abilities && player == 1 ? dealt * 0.25f : 0.0f; };
        h.hurt_by = [](void* user, int32_t player, int64_t) {
            of(user).heard.push_back("hurt by " + std::to_string(player));
            return int32_t{SBG_OK};
        };
        h.shear = [](void* user, int32_t, int64_t) { return of(user).shears ? 1 : 0; };
        h.worth = [](void* user, int64_t) { return of(user).worth; };
        return h;
    }
    std::vector<std::string> take() { return std::exchange(heard, {}); }
};

struct Stage {
    explicit Stage(const fakes::Game& game, const sbg_rules_host& rules = {})
        : server(game, SBG_WORLD_DETACHED, rules), level(game), entities(server.ctx), health(server.ctx), players(server.ctx), vehicles(server.ctx), fishing(server.ctx),
          sleep(server.ctx), locator(server.ctx) {
        server::Parts& p = server.ctx.parts;
        p.entities = &entities;
        p.health = &health;
        p.players = &players;
        p.vehicles = &vehicles;
        p.fishing = &fishing;
        p.sleep = &sleep;
        server.ctx.set_level(&level);
        level.set_roster(locator.roster());
        level.set_spawn({0, 80, 0});
    }
    ~Stage() {
        fishing.on_session_end();
        entities.on_session_end();
    }

    // His protection and first tick are long over.
    Client& join(int32_t number, const Vec3d& at) {
        Client& c = server.join(number, at);
        c.player->update_state(at.x, at.y, at.z, 0, 0);
        return c;
    }
    Ref creature(int32_t type, const Vec3d& at) {
        const Ref e = level.creature(type, at);
        entities.on_entity_spawned(*e);
        return e;
    }
    // One a little to the side of the player.
    Ref cow(double dx) { return creature(SBG_COW, {kFeet.x + dx, kFeet.y, kFeet.z}); }
    void pvp(bool on) {
        level.change([&](saves::WorldRecord& r) { r.pvp = on; });
    }
    // Everybody who was made is in the list from now on.
    void settle() { level.entities().tick(0); }
    minds::Roster& roster() { return *locator.roster(); }
    int64_t noise() { return level.place().noises()->latest(); }
    const ItemNumbers& items() const { return level.content().items; }

    fakes::Server server;
    Level level;
    server::EntityHandler entities;
    server::HealthHandler health;
    server::PlayerHandler players;
    server::VehicleHandler vehicles;
    server::FishingHandler fishing;
    server::Sleep sleep;
    server::PlayerLocator locator;
};

net::EntityDamageC2S hit(const Ref& e, float amount, HitKind kind, int32_t source = SBG_BY_PLAYER, bool crit = false) {
    return {e->s.network, amount, static_cast<int8_t>(source), static_cast<int8_t>(SBG_UNTYPED), static_cast<int8_t>(kind), crit};
}

// ---- Blows of players on creatures

void blows(const fakes::Game& game) {
    Script script;
    Stage s(game, script.host());
    Client& c = s.join(4, kFeet);
    server::Player& p = *c.player;
    const float fist = server::combat_rules::max_melee_damage(game.content(), 0, false);

    const Ref cow = s.cow(2);
    const int64_t before = s.noise();
    s.entities.handle_entity_damage(p, hit(cow, 1, HitKind::melee));
    CHECK(cow->s.health == 9);
    const auto credits = c.take<net::KillCreditS2C>();
    CHECK(credits.size() == 1);
    if (credits.size() == 1) {
        CHECK(credits[0].target_network_id == cow->s.network && credits[0].entity_type == SBG_COW);
        CHECK(credits[0].hit_kind == 0 && credits[0].source == SBG_BY_PLAYER && credits[0].damage_dealt == 1 && !credits[0].killed && !credits[0].crit);
        CHECK(std::fabs(credits[0].y - (64 + static_cast<double>(cow->s.height * 0.9f))) < 1e-5);
    }
    CHECK(s.noise() == before + 1);
    CHECK(script.take() == std::vector<std::string>{"hurt by 4"});  // no rules were asked about a plain blow

    // Another at once is too soon, whoever it is for; refused, it costs nothing.
    const Ref other = s.cow(-1.5);
    s.entities.handle_entity_damage(p, hit(other, 1, HitKind::melee));
    CHECK(other->s.health == 10);
    s.level.now += server::combat_rules::MELEE_MIN_INTERVAL_NANOS;
    s.entities.handle_entity_damage(p, hit(other, 1000, HitKind::melee));
    CHECK(std::fabs(other->s.health - (10 - fist)) < 1e-4f);

    // A critical blow does twice as much, or what the rules say.
    s.level.now += fakes::SECOND;
    const Ref third = s.cow(1);
    s.entities.handle_entity_damage(p, hit(third, 1000, HitKind::melee, SBG_BY_PLAYER, true));
    CHECK(std::fabs(third->s.health - (10 - 2 * fist)) < 1e-4f);
    c.forget();
    script.abilities = true;
    script.allowed.damage = 9;
    script.worth = 7;
    s.level.now += fakes::SECOND;
    third->live(1);  // it is no longer safe from his fist
    s.entities.handle_entity_damage(p, hit(third, 1000, HitKind::melee, SBG_BY_PLAYER, true));
    CHECK(!third->alive());
    script.abilities = false;
    const auto got = c.take();
    const auto* const progress = got.empty() ? nullptr : got.front().as<net::ProgressS2C>();
    CHECK(progress != nullptr && progress->xp == 7);  // before the number is shown
    CHECK(!got.empty() && got.back().as<net::KillCreditS2C>() != nullptr && got.back().as<net::KillCreditS2C>()->killed);

    // Who cannot be followed is not remembered.
    script.take();
    p.game_mode = 1;
    s.entities.send_kill_credit(p, *cow, 1, false, SBG_BY_ARROW, HitKind::projectile, {true, true});
    CHECK(script.take().empty());
    const auto arrow = c.take<net::KillCreditS2C>();
    CHECK(arrow.size() == 1 && arrow[0].crit && arrow[0].saved && arrow[0].hit_kind == 2);
    p.game_mode = 0;

    // Too far from where the server has him; no amount; a shot, which nobody has to tell of.
    s.level.now += fakes::SECOND;
    const Ref far = s.cow(static_cast<double>(server::combat_rules::MELEE_MAX_REACH) + 3);
    s.entities.handle_entity_damage(p, hit(far, 1, HitKind::melee));
    const Ref near = s.cow(1);
    for (const float amount : {0.0f, -1.0f, std::numeric_limits<float>::quiet_NaN(), std::numeric_limits<float>::infinity()}) {
        s.entities.handle_entity_damage(p, hit(near, amount, HitKind::melee));
    }
    s.entities.handle_entity_damage(p, hit(near, 3, HitKind::projectile, SBG_BY_ARROW));
    s.entities.handle_entity_damage(p, {near->s.network, 3, 1, 0, 3, false});
    s.entities.handle_entity_damage(p, {999, 3, 1, 0, 0, false});
    CHECK(far->s.health == 10 && near->s.health == 10);
    CHECK(c.take<net::KillCreditS2C>().empty());

    // A blow is never magic.
    near->affect(SBG_EFFECT_SPELLMARKED, 5, 0, -1);
    s.entities.handle_entity_damage(p, hit(near, 1, HitKind::melee, SBG_BY_ARCANE));
    CHECK(near->has(SBG_EFFECT_SPELLMARKED) && near->s.health < 10);

    // Shoved only right after, and no farther than any ability can.
    near->s.vx = near->s.vz = 0;
    s.entities.handle_entity_knockback(p, {far->s.network, 1, 0, 5, 1});
    CHECK(far->s.vx == 0);
    constexpr float kInfinite = std::numeric_limits<float>::infinity();
    s.entities.handle_entity_knockback(p, {near->s.network, kInfinite, 0, 5, 1});  // no way at all, and it would be no number that it moves by
    CHECK(near->s.vx == 0 && near->s.vy == 0);
    s.entities.handle_entity_knockback(p, {near->s.network, 3, 0, 5, 1000});
    CHECK(near->s.vx == 5 && near->s.vy == 4);
    s.level.now += fakes::SECOND;
    near->s.vx = 0;
    s.entities.handle_entity_knockback(p, {near->s.network, 1, 0, 5, 1});
    CHECK(near->s.vx == 0);

    // Who said nothing of where he is hits nobody.
    Client& lost = s.server.connect(5);
    lost.player->mark_handshake_done();
    s.server.ctx.add(lost.player);
    const float left = near->s.health;
    s.entities.handle_entity_damage(*lost.player, hit(near, 1, HitKind::melee));
    CHECK(near->s.health == left);
}

// A figure of a player takes no hits of this kind.
void decoys(const fakes::Game& game) {
    Script script;
    script.abilities = true;
    script.allowed = {5, 20, 5, 1, 1, 4};
    Stage s(game, script.host());
    Client& c = s.join(4, kFeet);
    const sbg_entity_desc d = s.level.desc(SBG_ILLUSION_DECOY, {2, 64, 0.5});
    const Ref decoy = own(sbg_entity_create(&d));
    s.entities.on_entity_spawned(*decoy);
    CHECK(decoy->s.network > 0);
    s.entities.handle_entity_damage(*c.player, hit(decoy, 1, HitKind::melee));
    s.entities.handle_entity_status_effect(*c.player, {decoy->s.network, SBG_EFFECT_CRIPPLE, 2, 0.5f});
    CHECK(decoy->alive() && !decoy->has(SBG_EFFECT_CRIPPLE) && c.take<net::KillCreditS2C>().empty());
}

void abilities(const fakes::Game& game) {
    {  // without rules nobody has one
        Stage s(game);
        Client& c = s.join(4, kFeet);
        const Ref cow = s.cow(3);
        s.entities.handle_entity_damage(*c.player, hit(cow, 2, HitKind::ability));
        s.entities.handle_entity_status_effect(*c.player, {cow->s.network, SBG_EFFECT_FLAT_FOOTED, 2, 0});
        s.entities.handle_projectile_spawn(*c.player, {net::ProjectileSpawnC2S::CALTROP, 1, 64, 0, 0, 0, 0, {75}, 0});
        s.entities.handle_projectile_spawn(*c.player, {net::ProjectileSpawnC2S::ARROW, 1, 64, 0, 9, 0, 0, {}, 0});
        CHECK(cow->s.health == 10 && cow->effect_bits() == 0 && s.level.made.size() == 1);
    }
    Script script;
    script.abilities = true;
    script.allowed = {4, 10, 1.5f, 0.3f, 2, 2};
    Stage s(game, script.host());
    Client& c = s.join(4, kFeet);
    server::Player& p = *c.player;
    std::vector<Ref> cows;
    for (int i = 0; i < 4; ++i) cows.push_back(s.cow(8));
    const Ref far = s.cow(12);
    s.entities.handle_entity_damage(p, hit(far, 1, HitKind::ability));
    CHECK(far->s.health == 10);
    cows[0]->affect(SBG_EFFECT_SPELLMARKED, 5, 0, -1);
    s.entities.handle_entity_damage(p, hit(cows[0], 2, HitKind::ability, SBG_BY_ARCANE));
    CHECK(!cows[0]->has(SBG_EFFECT_SPELLMARKED) && cows[0]->s.health < 8);  // magic stays magic
    s.entities.handle_entity_damage(p, hit(cows[1], 1000, HitKind::ability));
    CHECK(cows[1]->s.health == 6);
    s.entities.handle_entity_damage(p, hit(cows[2], 1, HitKind::ability));  // two at once are all there are
    CHECK(cows[2]->s.health == 10);
    s.level.now += 2 * fakes::SECOND;
    s.entities.handle_entity_damage(p, hit(cows[2], 1, HitKind::ability));
    CHECK(cows[2]->s.health == 9);
    script.allowed.burst = 3;  // another class: another budget
    s.entities.handle_entity_damage(p, hit(cows[3], 1, HitKind::ability));
    CHECK(cows[3]->s.health == 9);

    // Effects: as long and as strong as they may be.
    const Ref& cow = cows[1];
    s.entities.handle_entity_status_effect(p, {cow->s.network, SBG_EFFECT_ARMOR_BREAK, 3, 50});
    CHECK(cow->strength(SBG_EFFECT_ARMOR_BREAK) == 0.3f);
    cow->effects_pass(1.6f);
    CHECK(!cow->has(SBG_EFFECT_ARMOR_BREAK));
    s.entities.handle_entity_status_effect(p, {cow->s.network, SBG_EFFECT_AMPLIFIED, 2, 0.2f});
    s.entities.handle_entity_status_effect(p, {cow->s.network, SBG_EFFECTS, 2, 0.2f});
    s.entities.handle_entity_status_effect(p, {cow->s.network, -1, 2, 0.2f});
    s.entities.handle_entity_status_effect(p, {cow->s.network, SBG_EFFECT_ROOT, std::numeric_limits<float>::quiet_NaN(), 0});
    s.entities.handle_entity_status_effect(p, {cow->s.network, SBG_EFFECT_ROOT, 1, std::numeric_limits<float>::infinity()});
    CHECK(cow->effect_bits() == 0);
    s.entities.handle_entity_status_effect(p, {far->s.network, SBG_EFFECT_ROOT, 1, 0});
    CHECK(!far->has(SBG_EFFECT_ROOT));
    int taken = 0;  // 64 at once; some of them were used just now
    for (int i = 0; i < 70; ++i) {
        cow->cure(SBG_EFFECT_ROOT);
        s.entities.handle_entity_status_effect(p, {cow->s.network, SBG_EFFECT_ROOT, 1, 0});
        taken += cow->has(SBG_EFFECT_ROOT) ? 1 : 0;
    }
    CHECK(taken == 63);

    // Shots of a spell are the rules', from near him; they hear how many numbers came along.
    script.take();
    const int64_t quiet = s.noise();
    s.entities.handle_projectile_spawn(p, {net::ProjectileSpawnC2S::RUNE_BOLT, kFeet.x, 65, kFeet.z, 0, 0, 1, {0, 4, 16}, 0});
    CHECK(s.noise() == quiet + 1);
    s.entities.handle_projectile_spawn(p, {net::ProjectileSpawnC2S::RUNE_BOLT, kFeet.x + 9, 65, kFeet.z, 0, 0, 1, {0, 4, 16}, 0});
    s.entities.handle_projectile_spawn(p, {net::ProjectileSpawnC2S::CALTROP, kFeet.x + 30, 64, kFeet.z, 0, 0, 0, {75}, 0});
    s.entities.handle_projectile_spawn(p, {net::ProjectileSpawnC2S::CALTROP, kFeet.x + 33, 64, kFeet.z, 0, 0, 0, {75}, 0});
    s.entities.handle_projectile_spawn(p, {net::ProjectileSpawnC2S::CALTROP, kFeet.x, 64, kFeet.z, 0, 0, 0, {std::numeric_limits<float>::quiet_NaN()}, 0});
    s.entities.handle_projectile_spawn(p, {4, kFeet.x, 64, kFeet.z, 0, 0, 0, {75}, 0});  // a number that is used up
    CHECK((script.take() == std::vector<std::string>{"shot 4 6 3", "shot 4 5 1"}));
    CHECK(s.noise() == quiet + 1);  // what is scattered is not heard
}

void shearing(const fakes::Game& game) {
    Script script;
    Stage s(game, script.host());
    Client& c = s.join(4, kFeet);
    server::Player& p = *c.player;
    const Ref sheep = s.creature(SBG_SHEEP, {2, 64, 0.5});
    const auto echoes = [&] {
        s.level.now += fakes::SECOND;
        c.forget();
        s.entities.handle_entity_shear(p, {sheep->s.network});
        return !c.take<mason::host::ReplicationPacket>().empty();
    };
    script.shears = true;
    CHECK(echoes());  // nothing in hand
    p.inventory().set_slot(0, {s.items().SHEARS, 1, std::nullopt});
    CHECK(!echoes());
    c.forget();
    s.entities.handle_entity_shear(p, {sheep->s.network});  // too soon
    CHECK(!c.take<mason::host::ReplicationPacket>().empty());
    script.shears = false;  // it is shorn already
    CHECK(echoes());
    script.shears = true;
    sheep->s.x = 12;
    CHECK(echoes());
}

void shots(const fakes::Game& game) {
    Stage s(game);
    Client& c = s.join(4, kFeet);
    server::Player& p = *c.player;
    net::ProjectileSpawnC2S bolt{net::ProjectileSpawnC2S::FIRE_BOLT, kFeet.x, 65.5, kFeet.z, 3, 0, 0, {}, 0};
    s.entities.handle_projectile_spawn(p, bolt);
    CHECK(s.level.made.empty() && c.take<net::InventorySyncS2C>().empty());
    p.inventory().set_slot(0, {s.items().STAFF, 1, std::nullopt});
    const int64_t quiet = s.noise();
    for (int i = 0; i < 5; ++i) s.entities.handle_projectile_spawn(p, bolt);
    CHECK(s.level.made.size() == 2);  // at once
    CHECK(s.noise() == quiet + 2);
    CHECK(!s.level.made.empty() && s.level.made[0]->s.owner == 4 && s.level.made[0]->s.type == SBG_FIRE_BOLT);
    // So many of his fly at most, those to come too.
    for (int i = 0; i < 20; ++i) {
        s.level.now += fakes::SECOND;
        s.entities.handle_projectile_spawn(p, bolt);
    }
    CHECK(s.level.made.size() == 16);
    s.level.made.clear();

    // An arrow comes out of his bag, and back into his client's when there is none.
    c.forget();
    net::ProjectileSpawnC2S arrow{net::ProjectileSpawnC2S::ARROW, kFeet.x, 65.5, kFeet.z, 300, 400, 0, {}, 0};
    p.inventory().set_slot(1, {s.items().ARROW, 2, std::nullopt});
    s.entities.handle_projectile_spawn(p, arrow);
    CHECK(s.level.made.empty() && p.inventory().count_of(s.items().ARROW) == 2 && c.take<net::InventorySyncS2C>().size() == 1);
    p.inventory().set_slot(0, {s.items().BOW, 1, std::nullopt});
    for (int i = 0; i < 3; ++i) {
        s.level.now += fakes::SECOND;
        s.entities.handle_projectile_spawn(p, arrow);
    }
    CHECK(s.level.made.size() == 2 && p.inventory().count_of(s.items().ARROW) == 0 && c.take<net::InventorySyncS2C>().size() == 1);
    if (!s.level.made.empty()) {
        const sbg_entity_state& v = s.level.made[0]->s;
        CHECK(std::fabs(v.vx - 36) < 1e-3f && std::fabs(v.vy - 48) < 1e-3f);  // no faster than 60
    }
    arrow.x += 9;
    s.entities.handle_projectile_spawn(p, arrow);
    CHECK(c.take<net::InventorySyncS2C>().size() == 1);
}

// An orb of light goes out at somebody else's blow.
void orbs(const fakes::Game& game) {
    Stage s(game);
    Client &his = s.join(4, kFeet), &other = s.join(5, kFeet);
    const Ref orb = s.level.orb({1.5, 65, 0.5}, 4);
    s.entities.on_entity_spawned(*orb);
    const auto* const values = sbg_orb_values(static_cast<sbg_entity*>(orb.get()));
    s.entities.handle_entity_damage(*his.player, hit(orb, 1, HitKind::melee));
    s.entities.handle_entity_damage(*other.player, hit(orb, 1, HitKind::ability));
    CHECK(values->out == 0);
    s.entities.handle_entity_damage(*other.player, hit(orb, 1, HitKind::melee));
    CHECK(values->out == 1);
}

// ---- What happens to players

void creatures_on_players(const fakes::Game& game) {
    Stage s(game);
    Client &host = s.join(1, {40, 64, 0}), &guest = s.join(2, {2, 64, 0});
    CHECK(s.roster().hurt(SBG_NOBODY, {0, 64, 0}, 3, 5));
    CHECK(guest.player->health() == 17 && host.player->health() == 20);
    auto got = guest.take();
    const auto pushes = std::count_if(got.begin(), got.end(), [](const Packet& p) {
        const auto* const k = p.as<net::PlayerKnockbackS2C>();
        return k != nullptr && k->vx == 5 && k->vy == 4 && k->vz == 0;
    });
    CHECK(pushes == 1);
    CHECK(std::any_of(got.begin(), got.end(), [](const Packet& p) { return p.as<net::SoundEventS2C>() != nullptr; }));  // he hears himself
    CHECK(!s.roster().hurt(1, {0, 64, 0}, 3, 5));  // no blow reaches so far
    CHECK(host.player->health() == 20);

    // A creature's shot is in one of them, or in nobody.
    sbg_blow blow{};
    blow.amount = 4;
    CHECK(s.roster().hit_at({2.1, 65, 0}, 0.4f, blow, -1));
    CHECK(!s.roster().hit_at({10, 65, 0}, 0.4f, blow, -1));
    CHECK(guest.player->health() == 13);
    // ... as it flies.
    const Ref arrow = s.level.arrow({2, 65, 0}, {1, 0, 0}, -1);
    const Ref goblin = s.creature(SBG_GOBLIN, {0, 64, 0});
    const sbg_dice four{0, 1, 4};
    CHECK(sbg_arrow_fired_by(static_cast<sbg_entity*>(arrow.get()), static_cast<sbg_entity*>(goblin.get()), &four) == SBG_OK);
    arrow->tick(0.01f);
    CHECK(!arrow->alive() && guest.player->health() == 9);

    // Fire burns twice a second, each time 1d4, and once more for what is left.
    guest.player->vitals().set_health(20);
    CHECK(s.roster().ignite_at({2, 65, 0}, 0.1f, 2.5f, 1));
    CHECK(guest.player->vitals().is_burning());
    static const sbg_random ones{nullptr, [](void*, int32_t) { return int32_t{0}; }, [](void*) { return 0.5f; }};
    combat::fix(&ones);
    for (int i = 0; i < 60; ++i) s.health.tick(0.05f, s.level.now += 50 * fakes::MILLI);
    combat::fix(nullptr);
    CHECK(!guest.player->vitals().is_burning() && guest.player->health() == 14);

    // The dead are nobody's target.
    s.health.hurt(*guest.player, 20, net::PlayerHealthS2C::MOB, s.level.now);
    CHECK(guest.player->is_dead());
    Client& third = s.join(3, {4, 64, 0});
    CHECK(s.roster().hurt(SBG_NOBODY, {0, 64, 0}, 3, 0));
    CHECK(third.player->health() == 17);
}

void players_on_players(const fakes::Game& game) {
    const auto blow_at = [](const Client& c, float amount) { return net::PlayerDamageC2S{c.number, amount, SBG_BY_PLAYER, 0, 0, false}; };
    Script script;
    Stage s(game, script.host());
    Client &a = s.join(1, {0, 64, 0}), &b = s.join(2, {1.5, 64, 0});
    sbg_blow arrow{};
    arrow.amount = 4;
    arrow.crit = 1;
    s.health.handle_player_damage(*a.player, blow_at(b, 1));
    CHECK(!s.roster().hit_at({1.5, 65, 0}, 0.1f, arrow, 1));  // it flies on
    CHECK(b.player->health() == 20 && a.take<net::KillCreditS2C>().empty());

    s.pvp(true);
    s.health.handle_player_damage(*a.player, blow_at(b, 1));
    CHECK(b.player->health() == 19);
    const auto credits = a.take<net::KillCreditS2C>();
    CHECK(credits.size() == 1 && credits[0].damage_dealt == 1 && !credits[0].killed && credits[0].entity_type == SBG_REMOTE_PLAYER && credits[0].target_network_id == -1);
    CHECK(b.take<net::PlayerKnockbackS2C>().size() == 1);
    s.level.now += fakes::SECOND;
    s.health.handle_player_damage(*a.player, blow_at(b, 500));
    const float cap = server::combat_rules::max_melee_damage(game.content(), 0, false);
    CHECK(std::fabs(b.player->health() - (19 - cap)) < 1e-4f);

    // Out of reach, himself, an ability nobody allows.
    s.level.now += fakes::SECOND;
    Client& far = s.join(3, {20, 64, 0});
    s.health.handle_player_damage(*a.player, blow_at(far, 1));
    s.health.handle_player_damage(*a.player, blow_at(a, 1));
    s.health.handle_player_damage(*a.player, {3, 1, 0, 0, 1, false});
    CHECK(far.player->health() == 20 && a.player->health() == 20);
    script.abilities = true;
    script.allowed = {6, 30, 0, 0, 1, 1};
    s.health.handle_player_damage(*a.player, {3, 100, SBG_BY_ARCANE, 0, 1, false});
    CHECK(far.player->health() == 14);
    const auto spell = a.take<net::KillCreditS2C>();
    CHECK(!spell.empty() && spell.back().source == SBG_BY_ARCANE && spell.back().hit_kind == 1);

    // An arrow is in whoever shot it when it leaves the bow.
    CHECK(!s.roster().hit_at({0, 65, 0}, 0.1f, arrow, 1));
    const float left = b.player->health();
    CHECK(s.roster().hit_at({1.5, 65, 0}, 0.1f, arrow, 1));
    CHECK(b.player->health() == left - 4 && a.player->health() == 20);
    const auto shot = a.take<net::KillCreditS2C>();
    CHECK(shot.size() == 1 && shot[0].crit && shot[0].source == SBG_BY_ARROW && shot[0].hit_kind == 2);

    // A part comes back to who rages, if the rules know him.
    for (Client* who : {&a, &b}) {
        who->player->set_movement_flags(static_cast<int16_t>(flags::LIFESTEAL));
        who->player->vitals().set_health(10);
        s.health.apply_lifesteal(*who->player, 8);
    }
    CHECK(a.player->health() == 12 && b.player->health() == 10);
    a.player->set_movement_flags(0);
    s.health.apply_lifesteal(*a.player, 8);
    CHECK(a.player->health() == 12);
}

void told(const fakes::Game& game) {
    Stage s(game);
    Client& c = s.join(1, {0, 64, 0});
    s.health.tick(0.05f, s.level.now);
    c.forget();
    s.health.hurt(*c.player, 2, net::PlayerHealthS2C::FALL, s.level.now);
    s.health.hurt(*c.player, 1, net::PlayerHealthS2C::MOB, s.level.now);
    s.health.tick(0.05f, s.level.now);
    s.health.tick(0.05f, s.level.now);
    const auto all = c.take<net::PlayerHealthS2C>();
    CHECK(all.size() == 1);
    CHECK(!all.empty() && all[0].player_id == 1 && all[0].health == 17 && all[0].max_health == 20 && !all[0].dead && all[0].cause == net::PlayerHealthS2C::MOB);

    // Who cannot be hurt can still give up.
    c.player->invincible = true;
    CHECK(s.health.hurt(*c.player, 5, net::PlayerHealthS2C::MOB, s.level.now) == 0);
    s.health.handle_life(*c.player, {true, 0, 0, 0}, s.level.now);
    CHECK(c.player->is_dead());

    s.pvp(true);
    Client& late = s.join(2, {5, 64, 0});
    s.health.on_peer_joined(*late.player);
    const auto got = late.take();
    CHECK(std::any_of(got.begin(), got.end(), [](const Packet& p) { return p.as<net::PvpStateS2C>() != nullptr && p.as<net::PvpStateS2C>()->enabled; }));
    CHECK(std::any_of(got.begin(), got.end(), [](const Packet& p) {
        const auto* const h = p.as<net::PlayerHealthS2C>();
        return h != nullptr && h->player_id == 1 && h->dead;
    }));
}

void death(const fakes::Game& game) {
    Script script;
    Stage s(game, script.host());
    Client& c = s.join(7, {10.5, 65, 10.5});
    server::Player& p = *c.player;
    while (p.allow_drop()) {}  // what he may throw away is used up
    for (int32_t i = 0; i < server::PlayerInventory::TOTAL_SLOTS; ++i) p.inventory().set_slot(i, {s.items().STICK, i + 1, std::nullopt});
    p.inventory().set_carried({s.items().STICK, 5, std::nullopt});
    const int64_t before = s.noise();
    s.health.hurt(p, 1000, net::PlayerHealthS2C::MOB, s.level.now);
    CHECK(p.is_dead());
    CHECK(s.level.drops.size() == static_cast<size_t>(server::PlayerInventory::TOTAL_SLOTS) + 1);
    CHECK(p.inventory().count_of(s.items().STICK) == 0 && p.inventory().carried().empty());
    CHECK(c.take<net::InventorySyncS2C>().size() >= 1);
    CHECK(s.noise() > before);
    CHECK(script.take() == std::vector<std::string>{"drop 7"});

    // Back at the spawn, whole and safe for a while; only the dead come back.
    s.health.handle_life(p, {false, 1, 2, 3}, s.level.now);
    CHECK(!p.is_dead() && p.health() == 20 && p.at() == Vec3d(0, 80, 0) && p.vitals().is_protected(s.level.now));
    const auto there = c.take<net::PlayerPositionS2C>();
    CHECK(there.size() == 1 && there[0].y == 80 && there[0].refused == 0);
    s.health.handle_life(p, {false, 1, 2, 3}, s.level.now);
    CHECK(c.take<net::PlayerPositionS2C>().empty());

    // He can give himself up once in a while only: each time all he has lies there.
    s.level.drops.clear();
    s.level.now += 20 * fakes::SECOND;
    p.inventory().set_slot(0, {s.items().STICK, 1, std::nullopt});
    s.health.handle_life(p, {true, 0, 0, 0}, s.level.now);
    CHECK(p.is_dead() && s.level.drops.size() == 1);
    s.health.handle_life(p, {false, 0, 0, 0}, s.level.now);
    p.inventory().set_slot(0, {s.items().STICK, 3, std::nullopt});
    s.health.handle_life(p, {true, 0, 0, 0}, s.level.now);
    CHECK(p.is_live_in_world() && s.level.drops.size() == 1 && p.inventory().count_of(s.items().STICK) == 3);
}

void stings(const fakes::Game& game) {
    Stage s(game);
    const BlockNumbers& b = game.content().blocks;
    Client& c = s.join(1, {0.5, 64, 0.5});
    server::Player& p = *c.player;
    const auto tick = [&](int times) {
        for (int i = 0; i < times; ++i) s.health.tick(0.05f, s.level.now += 50 * fakes::MILLI);
    };
    tick(20);
    CHECK(p.health() == 20);
    s.level.world().set({1, 64, 0}, b.CACTUS);
    p.update_state(0.69, 64, 0.5, 0, 0);  // beside it
    tick(21);
    CHECK(p.health() == 19);
    s.level.world().set({1, 64, 0}, b.AIR);

    // The points lean to the south: who is before them is pricked and thrown that way, who is behind or beside them is not.
    s.level.world().set({0, 64, 0}, b.PALISADE);
    s.level.world().set_state({0, 64, 0}, "palisade:facing=SOUTH");
    c.forget();
    const float whole = p.health();
    for (const Vec3d& at : {Vec3d{0.5, 64, -0.35}, Vec3d{1.35, 64, 0.5}}) {
        p.update_state(at.x, at.y, at.z, 0, 0);
        tick(12);
        CHECK(p.health() == whole);
    }
    p.update_state(0.5, 64, 1.35, 0, 0);
    tick(1);
    CHECK(p.health() == whole - 2);
    tick(5);
    CHECK(p.health() == whole - 2);
    tick(6);
    CHECK(p.health() == whole - 4);
    const auto pushes = c.take<net::PlayerKnockbackS2C>();
    CHECK(pushes.size() == 2 && pushes[0].vx == 0 && pushes[0].vy == 4 && pushes[0].vz == 4);
    p.set_movement_flags(static_cast<int16_t>(flags::FLYING));
    tick(20);
    CHECK(p.health() == whole - 4);
}

// ---- Who creatures know of

void known(const fakes::Game& game) {
    Stage s(game);
    Client& c = s.join(1, {3, 64, 0});
    const Vec3d goose{0, 64, 0};
    const auto near = [&] { return s.roster().nearest(goose); };
    CHECK(near() && near()->id == 1 && near()->x == 3 && near()->loudness == 0);  // he stands still
    s.level.now += 100 * fakes::MILLI;
    c.player->update_state(3.5, 64, 0, 0, 0);
    CHECK(near()->loudness == SBG_LOUD_WALK && (near()->flags & SBG_SEEN_STEALTHED) == 0);
    c.player->set_movement_flags(static_cast<int16_t>(flags::SPRINTING));
    CHECK(near()->loudness == SBG_LOUD_SPRINT && (near()->flags & SBG_SEEN_SPRINTING) != 0);
    c.player->set_movement_flags(static_cast<int16_t>(flags::STEALTHED));
    CHECK(near()->loudness == SBG_LOUD_STEALTH && (near()->flags & SBG_SEEN_STEALTHED) != 0);
    c.player->set_movement_flags(static_cast<int16_t>(flags::STEALTHED | flags::DODGE_NOISE));
    CHECK(near()->loudness == SBG_LOUD_DODGE);

    // Neither who is still coming in nor the dead.
    Client& coming = s.server.connect(3);
    s.server.ctx.add(coming.player);
    c.player->set_dead(true);
    CHECK(!near());
    s.join(5, {9, 64, 0});
    CHECK(near() && near()->x == 9);
}

void carried_off(const fakes::Game& game) {
    constexpr int32_t kId = 4;
    Script script;
    Stage s(game, script.host());
    Client& c = s.join(kId, {0, 64, 0});
    server::Player& p = *c.player;
    const Ref vulture = s.level.captor({0, 66, 0}), rival = s.level.captor({0, 66, 0});
    s.settle();
    const auto names = [&](bool him) { vulture->seats->set_name(0, him ? "p4" : "-"); };
    const auto& host = s.roster().host();
    const auto can = [&](int32_t id) { return host.can_seize(host.user, id) == 1; };
    const auto seize = [&] {
        CHECK(host.seize(host.user, kId, vulture->who()) == 1);
        names(true);
        CHECK(p.is_constrained());
    };

    CHECK(can(kId) && !can(kId + 1));
    script.take();
    p.start_break({0, 63, 0}, s.level.now);
    seize();
    CHECK(script.take() == std::vector<std::string>{"drop 4"} && !p.break_target());
    CHECK(host.holds(host.user, kId, vulture->who()) == 1 && p.seated_vehicle() == nullptr);
    CHECK(!can(kId) && host.seize(host.user, kId, rival->who()) == 0);
    host.release(host.user, kId, rival->who());
    CHECK(p.is_constrained());
    host.release(host.user, kId, vulture->who());
    names(false);
    CHECK(!p.is_constrained());

    p.set_movement_flags(static_cast<int16_t>(flags::FLYING));
    CHECK(!can(kId));
    p.set_movement_flags(0);
    p.spectator = true;
    CHECK(!can(kId));
    p.spectator = false;
    p.game_mode = 1;
    CHECK(!can(kId));
    p.game_mode = 0;
    CHECK(can(kId));
    p.set_dead(true);
    CHECK(!can(kId));
    p.set_dead(false);

    const Ref boat = s.level.dinghy({0, 64, 0}, 0);
    vehicles::boat_of(*boat).board(kId);
    p.set_boarded_vehicle(boat);
    CHECK(!can(kId));
    vehicles::boat_of(*boat).leave(kId);
    p.vitals().protect(s.level.now);
    CHECK(!can(kId));
    s.level.now += 60 * fakes::SECOND;
    p.vitals().on_state_report(0, 64, 0, static_cast<int16_t>(flags::ON_GROUND), false, s.level.now);
    s.level.now += 60 * fakes::SECOND;
    CHECK(can(kId));
    p.vitals().on_state_report(0, 64, 0, static_cast<int16_t>(flags::ON_GROUND | flags::DODGING), false, s.level.now);
    CHECK(!can(kId));
    s.level.now += 60 * fakes::SECOND;

    // Dexterity helps against it.
    static const sbg_random twelve{nullptr, [](void*, int32_t) { return int32_t{11}; }, [](void*) { return 0.5f; }};
    combat::fix(&twelve);
    CHECK(host.saves(host.user, kId, 12) == 1 && host.saves(host.user, kId, 13) == 0);
    combat::fix(nullptr);
    CHECK(host.saves(host.user, 99, 30) == 1);

    // What ends it: it lets go, it dies, he is somewhere else, he dies.
    seize();
    names(false);
    CHECK(!p.is_constrained());
    host.release(host.user, kId, vulture->who());
    p.set_captor({});
    seize();
    p.update_state(3, 66, 0, 0, 0);
    s.health.on_player_state(p, static_cast<int16_t>(flags::AIRBORNE), s.level.now);
    CHECK(p.is_constrained());  // he swings a little behind
    p.update_state(3 + static_cast<double>(SBG_CAPTIVE_RANGE), 66, 0, 0, 0);
    s.health.on_player_state(p, static_cast<int16_t>(flags::AIRBORNE), s.level.now);
    CHECK(!p.is_constrained());
    p.update_state(0, 64, 0, 0, 0);
    seize();
    s.health.hurt(p, 1000, net::PlayerHealthS2C::SELF, s.level.now);
    p.set_dead(false);
    CHECK(!p.is_constrained());
    p.vitals().set_health(20);
    seize();
    s.entities.on_entity_despawned(*vulture);  // the land it was in goes
    CHECK(!vulture->alive() && host.holds(host.user, kId, vulture->who()) == 0);
}

void falls(const fakes::Game& game) {
    Stage s(game);
    Client& c = s.join(4, {0, 64, 0});
    server::Player& p = *c.player;
    const Ref vulture = s.level.captor({0, 66, 0});
    const auto report = [&](double y, int32_t f) {
        p.update_state(0, y, 0, 0, 0);
        s.health.on_player_state(p, static_cast<int16_t>(f), s.level.now);
        s.level.now += 50 * fakes::MILLI;
    };
    report(64, flags::ON_GROUND);
    s.level.now += 60 * fakes::SECOND;
    report(64, flags::ON_GROUND);
    p.set_captor(vulture);
    vulture->seats->set_name(0, "p4");
    double y = 64;
    const auto carried = [&] {
        grip().y = y + 2;
        report(y, flags::AIRBORNE);
    };
    for (; y < 110; y += 2) carried();
    for (; y > 90; y -= 2) carried();  // it comes down with him: that is no fall of his
    CHECK(p.health() == 20);
    vulture->seats->set_name(0, "-");
    for (; y >= 84; y -= 2) report(y, flags::AIRBORNE);
    report(82, flags::ON_GROUND);
    CHECK(std::fabs(20 - p.health() - (92 - 82 - SBG_SAFE_FALL) * SBG_FALL_DAMAGE_PER_BLOCK) < 1e-3f);  // from where he was let go
    grip() = {0, 66, 0};
}

// ---- Fishing

void fishing(const fakes::Game& game) {
    Stage s(game);
    Client& c = s.join(9, {10, 64, 10});
    server::Player& p = *c.player;
    const net::FishingRodC2S use{10, 65.6, 10, 1, 0, 0, 0};
    p.inventory().set_slot(0, {s.items().FISHING_ROD, 1, std::nullopt});
    const auto rod = [&] { return p.inventory().slot(0).state.value_or("none"); };
    const auto syncs = [&] { return c.take<net::InventorySyncS2C>().size(); };
    const auto again = [&] { s.level.now += fakes::SECOND; };
    const auto bites = [&] {  // it is in water, and the longest wait is over
        Entity* const e = s.fishing.active_bobber(p);
        CHECK(e != nullptr);
        if (e == nullptr) return;
        e->s.in_water = 1;
        e->tick(20);
        CHECK(sbg_bobber_values(static_cast<sbg_entity*>(e))->bites == 1);
    };

    s.fishing.handle_rod_use(p, {60, 65, 10, 1, 0, 0, 0});  // from too far off
    CHECK(s.level.made.empty() && rod() == "none" && syncs() == 1);
    again();
    s.fishing.handle_rod_use(p, {10, 65.6, 10, 1e20f, 0, 0, 0});  // a way too long to have a direction: a bobber without one ended every tick of the world
    CHECK(s.level.made.empty() && rod() == "none" && syncs() == 1);
    again();
    s.fishing.handle_rod_use(p, use);
    const Ref first(s.fishing.active_bobber(p));
    CHECK(first && first->s.owner == 9 && rod() == "Cast" && syncs() == 1);
    s.fishing.handle_rod_use(p, use);  // at once: the line stays out, and he is answered
    CHECK(s.fishing.active_bobber(p) == first.get() && rod() == "Cast" && syncs() == 1);
    again();
    s.fishing.handle_rod_use(p, use);  // nothing bit
    CHECK(s.level.drops.empty() && !first->alive() && rod() == "Reeled in");

    // Something is on it, and flies to him.
    int bass = 0, caught = 0;
    for (int i = 0; i < 12; ++i) {
        s.level.drops.clear();
        again();
        s.fishing.handle_rod_use(p, use);
        bites();
        if (Entity* const e = s.fishing.active_bobber(p)) {
            e->s.chance = 977 * i;  // other luck each time
            e->put({16, 62, 10});
        }
        c.forget();
        again();
        s.fishing.handle_rod_use(p, use);
        CHECK(s.level.drops.size() == 1 && s.fishing.active_bobber(p) == nullptr);
        if (s.level.drops.empty()) continue;
        const int32_t item = s.level.drops[0].item;
        CHECK(item == s.items().BASS || item == s.items().STICK);
        CHECK(s.level.made.back()->s.vx < 0);
        const auto stats = c.take<net::StatCreditS2C>();
        CHECK(stats.size() == (item == s.items().BASS ? 1U : 0U));
        bass += item == s.items().BASS ? 1 : 0;
        ++caught;
    }
    CHECK(bass > 0 && bass < caught);

    // The bobber went, so the rod is reeled in; no rod in hand; the angler went.
    again();
    s.fishing.handle_rod_use(p, use);
    CHECK(rod() == "Cast");
    s.fishing.active_bobber(p)->s.alive = 0;
    s.fishing.tick();
    CHECK(s.fishing.active_bobber(p) == nullptr && rod() == "Reeled in");
    c.forget();
    p.flush_inventory_resync();
    CHECK(syncs() == 1);
    p.inventory().select_hotbar_slot(1);
    again();
    s.fishing.handle_rod_use(p, use);
    CHECK(s.fishing.active_bobber(p) == nullptr && syncs() == 1);
    p.inventory().select_hotbar_slot(0);
    again();
    s.fishing.handle_rod_use(p, use);
    const Ref last(s.fishing.active_bobber(p));
    s.server.ctx.remove(p);
    s.fishing.tick();
    CHECK(last && !last->alive());
}

// ---- Boats

void boats(const fakes::Game& game) {
    using Action = net::VehicleActionC2S;
    Stage s(game);
    Client &c = s.join(1, {0.5, 64, 0.5}), &d = s.join(2, {0.5, 64, 1.5}), &e = s.join(3, {30, 64, 0});
    server::Player& p = *c.player;
    const auto act = [&](Client& who, int8_t what, int32_t boat = -1) { s.vehicles.handle_action(*who.player, {what, boat, 2, 64, 0.5, 30, 0}); };
    act(c, Action::PLACE);  // nothing in hand
    CHECK(s.level.made.empty() && c.take<net::InventorySyncS2C>().size() == 1);
    p.inventory().set_slot(0, {s.items().DINGHY, 1, std::nullopt});
    p.inventory().set_slot(1, {s.items().DINGHY, 1, std::nullopt});
    s.level.land = false;
    act(c, Action::PLACE);
    s.level.land = true;
    s.vehicles.handle_action(p, {Action::PLACE, -1, 12, 64, 0.5, 30, 0});
    CHECK(s.level.made.empty() && p.inventory().count_of(s.items().DINGHY) == 2);
    act(c, Action::PLACE);
    CHECK(s.level.made.size() == 1 && p.inventory().count_of(s.items().DINGHY) == 1 && c.take<net::InventorySyncS2C>().size() == 3);
    if (s.level.made.size() != 1) return;
    const Ref boat = s.level.made[0];
    s.settle();
    s.entities.on_entity_spawned(*boat);
    const int32_t id = boat->s.network;

    vehicles::Boat& b = vehicles::boat_of(*boat);
    act(e, Action::BOARD, id);  // from too far off
    act(c, Action::BOARD, id + 7);
    CHECK(b.b.player[0] == -1);
    act(c, Action::BOARD, id);
    act(d, Action::BOARD, id);
    CHECK(b.b.player[0] == 1 && b.b.player[1] == 2 && p.seated_vehicle() == boat.get());

    // Only its rower moves it, and only as far as he is himself.
    s.vehicles.handle_move(*d.player, {id, 3, 64, 0.5, 90, 2, 1});
    s.vehicles.handle_move(p, {id, 9, 64, 0.5, 90, 2, 1});
    s.vehicles.handle_move(p, {id, std::numeric_limits<double>::quiet_NaN(), 64, 0.5, 90, 2, 1});
    CHECK(boat->s.x == 2);
    s.vehicles.handle_move(p, {id, 3, 64, 0.5, 90, 2, 1});
    CHECK(boat->s.x == 3 && boat->s.yaw == 90 && b.b.left == 1 && b.b.right == 0.5f);

    s.health.hurt(p, 1000, net::PlayerHealthS2C::SELF, s.level.now);  // the dead do not row
    CHECK(b.b.player[0] == -1 && b.b.left == 0);
    act(d, Action::DISMOUNT);
    CHECK(b.b.player[1] == -1 && d.player->seated_vehicle() == nullptr);
    act(d, Action::BOARD, id);

    // Three blows, not too fast, and it is a thing to carry again.
    s.level.drops.clear();
    for (int i = 0; i < 3; ++i) {
        CHECK(boat->alive() && s.level.drops.empty());
        b.b.since_hit = 1;
        act(d, Action::HIT, id);
        act(d, Action::HIT, id);  // the same moment: one
    }
    CHECK(!boat->alive() && s.level.drops.size() == 1 && s.level.drops[0].item == s.items().DINGHY && b.b.player[0] == -1);
}

}  // namespace

int main(int argc, char** argv) {
    if (argc < 3) return 2;
    const fakes::Game game(argv[1], argv[2]);
    blows(game);
    decoys(game);
    abilities(game);
    shearing(game);
    shots(game);
    orbs(game);
    creatures_on_players(game);
    players_on_players(game);
    told(game);
    death(game);
    stings(game);
    known(game);
    carried_off(game);
    falls(game);
    fishing(game);
    boats(game);
    return report();
}
