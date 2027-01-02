// The world of a server without Java: what it cannot make anything of is kept, when it is saved and by whom; and with `land`, a whole one: made, played in,
// closed in the middle of this and that, and opened again.
//   game_server_level_test <the engine's library> <the game's resources> [land <the generator's library>]
//   ... resave <the generator's library> <a world's folder> <ticks>: opens it, lets so many ticks go by and closes it, to be looked at by another game
#include "check.hpp"
#include "server_fakes.hpp"

#include "game/containers/containers.hpp"
#include "game/saves/files.hpp"
#include "game/saves/records.hpp"
#include "game/server/level.hpp"
#include "game/server/level_saving.hpp"
#include "stonebreak/generation.h"
#include "stonebreak/things.h"
#include "stonebreak/vehicles.h"

#include <algorithm>
#include <atomic>
#include <chrono>
#include <cstring>
#include <filesystem>
#include <functional>
#include <future>
#include <map>
#include <memory>
#include <set>
#include <string>
#include <thread>
#include <vector>

using namespace stonebreak;
namespace fs = std::filesystem;

namespace {

constexpr auto kTick = static_cast<float>(1.0 / 20);

// A folder that goes again.
struct Folder {
    fs::path path = fs::temp_directory_path() / ("sbg-level-" + std::to_string(std::chrono::steady_clock::now().time_since_epoch().count()));
    Folder() { fs::create_directories(path); }
    Folder(const Folder&) = delete;
    Folder& operator=(const Folder&) = delete;
    ~Folder() {
        std::error_code error;
        fs::remove_all(path, error);
    }
};

// ---- What nobody knows ----------------------------------------------------------------------------------------------------------------------

std::string creature(const std::string& type, double x, double y, double z, const std::string& more = "") {
    const std::string kept = type == "GOBLIN" ? "\"loadout\": \"Dagger;;x\"" : "\"aiState\": \"GRAZING\", \"textureVariant\": \"Angus\", \"canBeMilked\": true, \"milkRegenTimer\": 1.5";
    return "{\n  \"entityType\": \"" + type + "\",\n  \"position\": {\"x\": " + std::to_string(x) + ", \"y\": " + std::to_string(y) + ", \"z\": " + std::to_string(z) +
           "},\n  \"velocity\": {\"x\": 0.0, \"y\": 0.0, \"z\": 0.0},\n  \"rotation\": {\"x\": 0.0, \"y\": 90.0, \"z\": 0.0},\n  \"health\": 7.5,\n  \"maxHealth\": 10.0,\n  \"age\": 3.25,\n"
           "  \"alive\": true,\n  \"customData\": {" + kept + "}" + more + "\n}";
}

std::string section_of(const World& world, const CubePos& c, const char* name = "entities") {
    std::string out;
    const World::CubeRef cube = world.cube(c);
    return cube != nullptr && cube->section(name, out) ? out : "<none>";
}

void unknown_ones(fakes::Game& game) {
    fakes::Level level(game);
    World& world = level.world();
    living::Entities& all = level.entities();
    all.keep_unreadable = true;
    CHECK(world.set({5, 64, 5}, world.blocks().STONE));
    const CubePos at{0, 2, 0};
    const World::CubeRef cube = world.cube(at);
    // In no order and no form that this game would write: it has to stay as it is.
    const std::vector<std::string> four = {creature("COW", 4.5, 70, 4.5), creature("GOBLIN", 8.5, 70, 8.5, ",\n  \"scriptData\": \"wits=AQID\""), creature("WOLF", 1, 70, 1), "rubbish"};
    const std::string before = *saves::join_entities(four);
    const std::string_view bytes = before;
    cube->set_section("entities", &bytes);

    const auto saved = [&] {
        all.cube(SBG_CUBE_SAVING, cube.get(), at);
        return section_of(world, at);
    };
    const auto leave = [&] {
        all.cube(SBG_CUBE_SAVING, cube.get(), at);
        all.cube(SBG_CUBE_PENDING, cube.get(), at);
    };
    all.cube(SBG_CUBE_INSTALLED, cube.get(), at);
    CHECK(all.all(true).empty() && saved() == before && saved() == before);
    leave();
    all.cube(SBG_CUBE_STAYS, cube.get(), at);  // it was to go and did not
    CHECK(saved() == before);
    leave();
    all.cube(SBG_CUBE_GONE, nullptr, at);
    CHECK(saved() == "<none>");  // nobody remembers them once the cube is away
    cube->set_section("entities", &bytes);
    all.cube(SBG_CUBE_INSTALLED, cube.get(), at);

    // Somebody else comes and goes: they keep their places.
    sbg_entity_host host{};
    sbg_entity_desc d{};
    d.host = &host;
    d.place = static_cast<sbg_place*>(&level.place());
    d.who = 1;
    d.x = d.z = 6.5;
    d.y = 70;
    d.type = SBG_DINGHY;
    sbg_entity* const boat = sbg_boat_create(&d, 0);
    all.add(*boat);
    std::string now = saved();
    const auto five = saves::split_entities(now);
    CHECK(five.size() == 5 && std::equal(four.begin(), four.end(), five.begin()) && five[4].find("DINGHY") != std::string::npos);
    all.remove(*boat);
    CHECK(saved() == before);
    sbg_entity_drop(boat);

    // A host that only says that it does not come back gets what it always got.
    all.keep_unreadable = false;
    cube->set_section("entities", &bytes);
    all.cube(SBG_CUBE_INSTALLED, cube.get(), at);
    CHECK(section_of(world, at) == "<none>" && saved() == "<none>");

    // No animals: the column is not marked, and is asked about again.
    all.cube(SBG_COLUMN_READY, nullptr, {0, 0, 0});
    CHECK(section_of(world, at, "entities.gen") == "<none>");
}

// A camp of an old world in its fire's own state, and the others in sections of their own.
void camps(fakes::Game& game) {
    fakes::Level level(game);
    World& world = level.world();
    const Pos fire{3, 64, 3};
    CHECK(world.set(fire, world.blocks().CAMPFIRE));
    const std::string state = "campfire:state=Lit;camp=v2|3|Gruk,Snik";
    world.set_state(fire, std::string_view(state));
    const CubePos at = fire.cube();
    const World::CubeRef cube = world.cube(at);
    const std::string_view camp("\1\0goblins\xFF", 10), nest("\2nest\0", 6);
    cube->set_section("goblin.camps", &camp);
    cube->set_section("vulture.nests", &nest);

    sbg_containers_host nobody{};
    Containers containers(game.content(), &world, nullptr, nobody);
    containers.installed(*cube);
    containers.tick(kTick);
    containers.flush(*cube);
    CHECK(world.own_state(fire) == state);
    containers.leaving(*cube);
    containers.freeze();
    CHECK(world.own_state(fire) == state && section_of(world, at, "goblin.camps") == camp && section_of(world, at, "vulture.nests") == nest);

    // Who knows camps gets it, and then the fire has it no more.
    static std::string heard;
    sbg_containers_host knows{};
    knows.camp = [](void*, int32_t, int32_t, int32_t, const char* old) { heard = old == nullptr ? "out" : old; };
    Containers others(game.content(), &world, nullptr, knows);
    others.installed(*cube);
    others.flush(*cube);
    CHECK(heard == "v2|3|Gruk,Snik" && world.own_state(fire) == "campfire:state=Lit");
}

// ---- When it is saved -----------------------------------------------------------------------------------------------------------------------

struct Saved {
    Folder folder;
    std::atomic<int32_t> flushed{0}, committed{0}, frozen{0};
    std::atomic<bool> disk_waits{false};
    int64_t wall = 1000;
    server::LevelSaving saving;

    static saves::WorldRecord world() {
        saves::WorldRecord w;
        w.name = "saved";
        w.created = w.last_played = saves::LocalTime::now();
        return w;
    }
    Saved()
        : saving({.files = saves::WorldFiles(folder.path),
                  .record = world(),
                  .now = [](saves::WorldRecord& w) { w.ticks = 77; },
                  .flush = [this] { ++flushed; },
                  .commit =
                      [this] {
                          while (disk_waits) std::this_thread::sleep_for(std::chrono::milliseconds(1));
                          ++committed;
                      },
                  .freeze = [this] { ++frozen; },
                  .wall = [this] { return wall; }}) {}
    saves::Opened read() const { return saves::WorldFiles(folder.path).open(saves::LocalTime::now()); }
};

void saving() {
    {
        Saved s;
        s.wall += 500;
        s.saving.save_all().get();  // nobody ticks: what is in the cubes is not touched
        CHECK(s.flushed == 0 && s.committed == 1 && s.read().world->played_ms == 500 && s.read().world->ticks == 77);
        s.saving.change([](saves::WorldRecord& w) { w.cheats = true; });
        std::vector<std::function<void()>> later;
        s.saving.set_owner([&](std::function<void()> work) { later.push_back(std::move(work)); });
        s.saving.set_host([] {
            saves::PlayerRecord p;
            p.level = 9;
            return std::optional(p);
        });
        s.wall += 250;
        const auto all = s.saving.save_all();
        CHECK(all.wait_for(std::chrono::milliseconds(20)) == std::future_status::timeout && later.size() == 1 && s.committed == 1);
        later[0]();
        all.get();
        const saves::Opened read = s.read();
        CHECK(s.flushed == 1 && s.committed == 2 && read.world->cheats && read.world->played_ms == 750 && read.player && read.player->level == 9);

        // One that is never done on that thread is done by the last one, and never afterwards.
        const auto lost = s.saving.save_all();
        s.saving.close();
        CHECK(s.frozen == 1 && s.flushed == 2 && s.committed == 3);
        later[1]();
        CHECK(s.flushed == 2 && s.committed == 3);
        later.clear();
        CHECK(throws<std::future_error>([&] { lost.get(); }));
        CHECK(throws<Error>([&] { s.saving.load_player("Ann").get(); }));
    }
    {
        Saved s;
        s.saving.suspend();
        s.saving.save_all().get();
        s.saving.save_player("Ann", "{}").get();
        s.saving.flush("a test");
        CHECK(throws<Error>([&] { s.saving.set_player_aside("Ann").get(); }));
        s.saving.close();
        CHECK(s.committed == 0 && s.frozen == 0 && fs::is_empty(s.folder.path));
    }
    {
        // What is read of a player comes after all that was being written of him, and the last one counts.
        Saved s;
        for (int32_t i = 0; i < 40; ++i) s.saving.save_player("Zoë", "{\"n\": " + std::to_string(i) + "}");
        CHECK(s.saving.load_player("Zoë").get() == "{\"n\": 39}");
        CHECK(s.saving.set_player_aside("Zoë").get().filename().string().ends_with(".corrupt"));
        CHECK(!s.saving.load_player("Zoë").get() && !s.saving.load_player("zoë").get());
    }
    {
        // Closing while the disk is slow waits for it.
        Saved s;
        s.saving.set_owner([](const std::function<void()>& work) { work(); });
        s.disk_waits = true;
        const auto first = s.saving.save_all(), second = s.saving.save_all();
        std::thread soon([&] {
            std::this_thread::sleep_for(std::chrono::milliseconds(50));
            s.disk_waits = false;
        });
        s.saving.start_auto();
        s.saving.close();
        soon.join();
        CHECK(s.committed == 3 && first.wait_for(std::chrono::seconds(0)) == std::future_status::ready && second.wait_for(std::chrono::seconds(0)) == std::future_status::ready);
    }
}

// ---- A whole one ----------------------------------------------------------------------------------------------------------------------------

struct Heard : fakes::Listener {
    std::vector<std::string> all;
    int32_t cubes = 0;
    int32_t takes = 0;
    void state_changed(const Pos&) override { all.push_back("state"); }
    void cube(int32_t, const CubePos&) override { ++cubes; }
    void joined(living::Entity& e) override { all.push_back("joined " + std::to_string(e.s.type)); }
    void left(living::Entity& e) override { all.push_back("left " + std::to_string(e.s.type)); }
    int32_t take(living::Entity&, int32_t count) override { return std::min(count, std::exchange(takes, 0)); }
    int64_t count(const std::string& what) const { return std::count(all.begin(), all.end(), what); }
};

struct Opened {
    int64_t now = 1'000'000'000;
    server::Rules rules;
    std::unique_ptr<server::Level> level;
    Heard heard;

    Opened(const fakes::Game& game, const fs::path& folder, const std::atomic<bool>* stop = nullptr, const std::function<void(const std::string&, double)>& progress = {},
           const server::Rules& with = {})
        : rules(with) {
        server::LevelOptions o;
        o.folder = folder;
        o.name = "land";
        o.seed = 12;
        o.chance = 478;
        o.nanos = [this] { return now; };
        o.build_threads = 4;
        o.stop = stop;
        o.progress = progress;
        level = server::Level::open(game.handle(), o, rules);
        level->listen(&heard);
        level->saving().set_owner([](const std::function<void()>& work) { work(); });
    }
    void ticks(int32_t n) {
        for (int32_t i = 0; i < n; ++i) {
            now += 50'000'000;
            level->tick(kTick);
        }
    }
};

struct Entity {
    int32_t type;
    Vec3d at;
    int32_t item, count;
    float left;
    bool operator==(const Entity&) const = default;
};
std::vector<Entity> lying(server::Level& level) {
    std::vector<Entity> out;
    for (const living::Ref& e : level.entities().all(true)) {
        if (e->s.type != SBG_BLOCK_DROP && e->s.type != SBG_ITEM_DROP && e->s.type != SBG_DINGHY) continue;  // what flies is not saved
        if (level.entities().state(*e) == SBG_ENTITY_LEAVING) continue;  // it went with its cube, and came back with it as another one
        const sbg_drop_state* const drop = sbg_drop_values(static_cast<sbg_entity*>(e.get()));
        out.push_back({e->s.type, e->at(), drop == nullptr ? 0 : drop->item, drop == nullptr ? 0 : drop->count, drop == nullptr ? 0 : drop->left});
    }
    std::sort(out.begin(), out.end(), [](const Entity& a, const Entity& b) { return std::tie(a.type, a.item, a.at.x) < std::tie(b.type, b.item, b.at.x); });
    return out;
}

// Every loaded cube: its blocks, its layers and its states. By names, as another world may give the states other numbers.
std::map<CubePos, std::string> cubes(server::Level& level) {
    std::map<CubePos, std::string> out;
    World& w = level.world();
    for (const World::CubeRef& c : w.cubes()) {
        std::vector<uint16_t> ids(CV_CUBE_CELLS), at(CV_CUBE_CELLS), value(CV_CUBE_CELLS);
        cv_cube_read_ids(w.voxels(), c->pos.x, c->pos.y, c->pos.z, ids.data());
        std::string text(reinterpret_cast<const char*>(ids.data()), ids.size() * 2);
        for (const int32_t layer : {SBG_LAYER_WATER, SBG_LAYER_SNOW}) {
            const auto n = static_cast<size_t>(cv_layer_scan(w.voxels(), layer, c->pos.x, c->pos.y, c->pos.z, at.data(), value.data(), CV_CUBE_CELLS));
            text.append(reinterpret_cast<const char*>(at.data()), n * 2).append(reinterpret_cast<const char*>(value.data()), n * 2);
        }
        w.each_state(*c, [&](const Pos& p, const std::string& s) { text += std::to_string(p.cell()) + s; });
        out.emplace(c->pos, std::move(text));
    }
    return out;
}

Pos ground(server::Level& level, int64_t x, int64_t z) {
    int64_t y = 0;
    cv_top_y(level.world().voxels(), x, z, &y);
    return {x, y, z};
}

Vec3d over(const Pos& p) { return {static_cast<double>(p.x) + 0.5, static_cast<double>(p.y) + 0.5, static_cast<double>(p.z) + 0.5}; }

void played(const fakes::Game& game) {
    Folder folder;
    std::map<CubePos, std::string> before;
    std::vector<Entity> who;
    Vec3d spawn;
    Pos chest, fire, door;
    std::string creatures;
    {
        Opened o(game, folder.path);
        server::Level& level = *o.level;
        World& world = level.world();
        const BlockNumbers& b = world.blocks();
        spawn = level.spawn();
        // It has its records from the start: a server that falls over in the first half minute would leave cubes that no world belongs to.
        CHECK(fs::exists(folder.path / "world.json") && fs::exists(folder.path / "metadata.json"));
        CHECK(level.seed() == 12 && level.record().explicit_spawn && !level.host_record() && !level.notice());
        const auto sx = static_cast<int64_t>(std::floor(spawn.x)), sz = static_cast<int64_t>(std::floor(spawn.z));
        CHECK(level.column_ready(sx >> 5, sz >> 5) && world.block({sx, static_cast<int64_t>(spawn.y) - 1, sz}) != b.AIR);
        CHECK(level.entities().all(true).empty());  // nobody knows animals, and none was made
        CHECK(!level.spawn_creature(SBG_COW, spawn));

        chest = ground(level, sx + 3, sz);
        fire = ground(level, sx + 3, sz + 4);
        door = ground(level, sx + 6, sz);
        CHECK(world.set(chest, b.CHEST) && world.set(fire, b.CAMPFIRE));
        level.containers().placed(SBG_CHEST, chest);
        const auto grid = std::dynamic_pointer_cast<Grid>(level.containers().need(SBG_CHEST, chest));
        CHECK(grid != nullptr);
        if (grid) {
            const sbg_stack stones{b.STONE, 17, nullptr};
            CHECK(sbg_holder_set(grid.get(), 4, &stones) == SBG_OK);
        }
        level.containers().persist(SBG_CHEST, chest);
        CHECK(o.heard.count("state") >= 1);
        world.set_state(fire, std::string_view("campfire:state=Lit;camp=old"));

        // A door is a wall to who stands in front of it, and none once it is open. It is no part of its cell's shape.
        CHECK(world.set(door, b.OAK_DOOR, false, "door:state=Closed;facing=NORTH", nullptr) != SBG_SET_FAILED);
        const auto stands_in_the_way = [&] {
            const Vec3d p = over(door);
            const cp_aabb all = {p.x - 0.1, p.y - 0.5, p.z - 0.5, p.x + 0.1, p.y + 0.5, p.z - 0.3};
            return cp_overlaps(level.physics(), &all, SBG_BODY_PANEL) == 1;
        };
        CHECK(stands_in_the_way());
        world.set_state(door, std::string_view("door:state=Open;facing=NORTH"));
        CHECK(!stands_in_the_way());
        world.set(door, b.AIR);
        CHECK(!stands_in_the_way());

        CHECK(level.drop(over(ground(level, sx - 3, sz)), {b.STONE, 5, std::nullopt}, std::nullopt));
        CHECK(level.toss(over(ground(level, sx - 6, sz)), {0.5f, 1, 0}, {game.content().items.STICK, 3, std::nullopt}));
        level.break_block(over(ground(level, sx - 9, sz)), b.GRASS, std::nullopt, nullptr, 0, nullptr);
        CHECK(level.dinghy(over(ground(level, sx, sz + 9)), 30));
        CHECK(level.arrow({spawn.x, spawn.y + 20, spawn.z}, {1, 0, 0}, 3)->s.owner == 3);
        CHECK(level.bobber({spawn.x, spawn.y + 3, spawn.z}, {1, 0, 0}, 3) && level.fire_bolt({spawn.x, spawn.y + 20, spawn.z}, {0, 0, 1}, 3, {}));
        o.ticks(60);
        CHECK(o.heard.count("joined 17") == 1 && o.heard.count("joined 11") == 1 && o.heard.cubes > 0);
        CHECK(level.clock().ticks() > SBG_NOON);

        // Somebody takes two of the five.
        o.heard.takes = 2;
        o.ticks(1);
        const auto lie = lying(level);
        CHECK(std::any_of(lie.begin(), lie.end(), [](const Entity& e) { return e.type == SBG_BLOCK_DROP && e.count == 3; }) || o.heard.takes == 0);

        creatures = *saves::join_entities({creature("SHEEP", 3, 70, 3), creature("GOBLIN", 5, 70, 5, ",\n  \"scriptData\": \"wits=AQID\"")});
        const CubePos here = Pos{sx, static_cast<int64_t>(spawn.y), sz}.cube();
        const World::CubeRef cube = world.cube(here);
        CHECK(cube != nullptr && section_of(world, here, "entities.gen") == "<none>");
        const std::string_view camp("\1camp\0\3", 7), nest("\1nest\0\4", 7);
        cube->set_section("goblin.camps", &camp);
        cube->set_section("vulture.nests", &nest);

        level.saving().save_all().get();
        o.ticks(1);
        level.load_land({server::Level::center(spawn, 64, 64)}, 15);  // all of it, with the trees that reach in from outside
        before = cubes(level);
        who = lying(level);
        level.close();
        CHECK(throws<Error>([&] { level.tick(kTick); }));
        level.close();
        const size_t told = o.heard.all.size();
        world.set(chest, b.STONE);
        CHECK(world.block(chest) == b.AIR && o.heard.all.size() == told);  // an empty world, of which nobody hears
    }
    {
        Opened o(game, folder.path);
        World& world = o.level->world();
        CHECK(o.level->spawn() == spawn && o.level->record().seed == 12 && o.level->clock().ticks() > SBG_NOON);
        o.level->load_land({server::Level::center(spawn, 64, 64)}, 15);
        const std::vector<Entity> now = lying(*o.level);
        CHECK(who.size() >= 4 && now == who);
        const auto there = cubes(*o.level);
        CHECK(there.size() > 50 && there == before);
        const auto grid = std::dynamic_pointer_cast<Grid>(o.level->containers().find(SBG_CHEST, chest));
        CHECK(grid != nullptr && grid->stacks()[4].item == world.blocks().STONE && grid->stacks()[4].count == 17);
        CHECK(world.own_state(fire) == "campfire:state=Lit;camp=old");

        const CubePos here = Pos{static_cast<int64_t>(std::floor(spawn.x)), static_cast<int64_t>(spawn.y), static_cast<int64_t>(std::floor(spawn.z))}.cube();
        CHECK(section_of(world, here, "goblin.camps") == std::string_view("\1camp\0\3", 7) && section_of(world, here, "vulture.nests") == std::string_view("\1nest\0\4", 7));
        CHECK(section_of(world, here, "entities.gen") == "<none>");

        // All of the land goes and comes back: what was put into a cube is there again, with what nobody knows.
        for (const living::Ref& e : o.level->entities().all(true)) o.level->entities().remove(*e);
        o.ticks(1);
        const World::CubeRef cube = world.cube(here);
        const std::string_view bytes = creatures;
        cube->set_section("entities", &bytes);
        o.level->entities().cube(SBG_CUBE_INSTALLED, cube.get(), here);
        world.reload(here);
        CHECK(section_of(world, here) == creatures && o.level->entities().all(true).empty());
        const std::vector<cv_center> center = {server::Level::center(spawn, 64, 64)};
        o.level->load_land({}, 15);
        CHECK(world.cubes().empty());
        o.level->load_land(center, 15);
        CHECK(!world.cubes().empty() && section_of(world, here) == creatures);
        o.level->hold_stream();
        const size_t held = world.cubes().size();
        o.level->set_centers({});
        o.ticks(20);
        CHECK(world.cubes().size() == held && section_of(world, here) == creatures);
        o.level->drop(spawn, {world.blocks().DIRT, 1, std::nullopt}, std::nullopt);
        o.level->close();
    }
    {
        Opened o(game, folder.path);
        const CubePos here = Pos{static_cast<int64_t>(std::floor(spawn.x)), static_cast<int64_t>(spawn.y), static_cast<int64_t>(std::floor(spawn.z))}.cube();
        const std::string now = section_of(o.level->world(), here);
        const auto texts = saves::split_entities(now), old = saves::split_entities(creatures);
        CHECK(texts.size() == 3 && texts[0] == old[0] && texts[1] == old[1] && lying(*o.level).size() == 1);
    }
}

// Rules that know sheep: then animals come to new land, by the numbers Java's server has, and what they refuse or fail at is kept.
void with_rules(const fakes::Game& game) {
    struct Sheep {
        server::Level* level = nullptr;
        sbg_entity_host host{};
        int64_t next = 1;
        std::vector<sbg_entity*> made;
        int32_t restored = 0;
        sbg_entity* make(int32_t type, const double at[3]) {
            sbg_entity_desc d{};
            d.host = &host;
            d.place = static_cast<sbg_place*>(&level->place());
            d.who = next++;
            d.chance = level->world().random().next_entity_seed();
            d.x = at[0];
            d.y = at[1];
            d.z = at[2];
            d.type = type;
            d.as = SBG_AS_CREATURE;
            made.push_back(sbg_entity_create(&d));
            return made.back();
        }
    } sheep;
    sheep.host.keep = [](void*, int64_t, sbg_kept* to) {
        sbg_kept_text(to, "textureVariant", "default");
        sbg_kept_text(to, "aiState", "IDLE");
        return int32_t{SBG_OK};
    };
    sheep.host.update = [](void*, int64_t, float) { return int32_t{SBG_LIVED}; };
    sbg_rules_host h{};
    h.user = &sheep;
    h.restore = [](void* u, const sbg_saved_entity* saved, sbg_entity** made) -> int32_t {
        auto& s = *static_cast<Sheep*>(u);
        if (saved->type == SBG_CHICKEN) return SBG_NO;
        if (saved->type == SBG_GOBLIN) return SBG_ERROR;
        if (saved->type != SBG_SHEEP || s.level == nullptr) return SBG_NONE;
        *made = s.make(SBG_SHEEP, saved->position);
        s.restored++;
        return SBG_YES;
    };
    h.spawn = [](void* u, int32_t type, int32_t, const double at[3], int64_t* who) -> int32_t {
        auto& s = *static_cast<Sheep*>(u);
        if (type != SBG_SHEEP || s.level == nullptr) return SBG_NO;
        sbg_entity* const e = s.make(type, at);
        s.level->entities().add(*e);
        *who = e->who();
        return SBG_YES;
    };
    Folder folder;
    {
        Opened o(game, folder.path, nullptr, {}, server::Rules(h));
        sheep.level = o.level.get();
        const Vec3d spawn = o.level->spawn();
        const auto one = o.level->spawn_creature(SBG_SHEEP, spawn);
        CHECK(one && one->s.type == SBG_SHEEP && !o.level->spawn_creature(SBG_COW, spawn));
        const CubePos here = Pos{static_cast<int64_t>(std::floor(spawn.x)), static_cast<int64_t>(spawn.y), static_cast<int64_t>(std::floor(spawn.z))}.cube();
        CHECK(section_of(o.level->world(), here, "entities.gen") != "<none>");  // it had its animals
        o.ticks(25);  // long enough for the rain to look at it
        const std::string three = *saves::join_entities({creature("CHICKEN", spawn.x, spawn.y, spawn.z), creature("GOBLIN", spawn.x, spawn.y, spawn.z), creature("SHEEP", spawn.x, spawn.y, spawn.z)});
        const std::string_view bytes = three;
        o.level->world().cube(here)->set_section("entities", &bytes);
        o.level->entities().cube(SBG_CUBE_INSTALLED, o.level->world().cube(here).get(), here);
        CHECK(sheep.restored == 1);
        o.level->close();
    }
    for (sbg_entity* e : sheep.made) sbg_entity_drop(e);
    sheep.made.clear();
    sheep.level = nullptr;
    {
        Opened o(game, folder.path);  // and without them again: nobody is lost
        const Vec3d spawn = o.level->spawn();
        const CubePos here = Pos{static_cast<int64_t>(std::floor(spawn.x)), static_cast<int64_t>(spawn.y), static_cast<int64_t>(std::floor(spawn.z))}.cube();
        const std::string now = section_of(o.level->world(), here);
        CHECK(now.find("GOBLIN") != std::string::npos && now.find("SHEEP") != std::string::npos && now.find("CHICKEN") == std::string::npos);
    }
}

// In every state, and from another thread.
void ends(const fakes::Game& game) {
    for (const char* const where : {"at once", "spawn", "terrain"}) {
        Folder folder;
        std::atomic<bool> stop{std::string_view(where) == "at once"};
        CHECK(throws<server::Stopped>([&] {
            const Opened o(game, folder.path, &stop, [&](const std::string& step, double part) {
                if (step == where && part > 0.1) stop = true;
                if (step == where && step == "spawn") stop = true;
            });
        }));
        const bool begun = fs::exists(folder.path / "cubes");
        CHECK(begun == (std::string_view(where) != "at once"));
        // What there is of it can be opened again.
        if (std::string_view(where) == "terrain") {
            Opened o(game, folder.path);
            CHECK(o.level->record().explicit_spawn);
            // Closing while it is being saved, and while land is on its way.
            o.level->set_centers({server::Level::center({o.level->spawn().x + 600, 80, o.level->spawn().z}, 128, 128)});
            o.ticks(3);
            std::vector<std::shared_future<void>> all;
            for (int32_t i = 0; i < 5; ++i) all.push_back(o.level->saving().save_all());
            o.level.reset();
            for (const auto& one : all) CHECK(one.wait_for(std::chrono::seconds(0)) == std::future_status::ready);
        }
    }
    {
        // A world of the terrain model, and one that is broken, are not opened, and nothing of them is touched.
        Folder folder;
        saves::WorldRecord w = Saved::world();
        w.generator = SBG_TERRAIN_MODEL;
        saves::WorldFiles(folder.path).write(w);
        const std::string before = saves::read_file(folder.path / "metadata.json");
        CHECK(throws<Error>([&] { const Opened o(game, folder.path); }));
        CHECK(saves::read_file(folder.path / "metadata.json") == before && !fs::exists(folder.path / "cubes"));
        fs::create_directories(folder.path / "players");
        fs::remove(folder.path / "metadata.json");
        CHECK(throws<Error>([&] { const Opened o(game, folder.path); }));
    }
    {
        // Saves on other threads while it is ticked.
        Folder folder;
        Opened o(game, folder.path);
        std::mutex mutex;
        std::vector<std::function<void()>> later;
        o.level->saving().set_owner([&](std::function<void()> work) {
            const std::lock_guard lock(mutex);
            later.push_back(std::move(work));
        });
        std::atomic<bool> over{false};
        std::thread other([&] {
            std::shared_future<void> last;
            while (!over) {
                // The next one once that is done: else a slow machine only saves.
                if (!last.valid() || last.wait_for(std::chrono::seconds(0)) == std::future_status::ready) last = o.level->saving().save_all();
                o.level->change([](saves::WorldRecord& r) { r.pvp = !r.pvp; });
                static_cast<void>(o.level->record());
                o.level->saving().save_player("Ann", "{}");
                std::this_thread::sleep_for(std::chrono::milliseconds(3));
            }
        });
        for (int32_t i = 0; i < 60; ++i) {
            o.ticks(1);
            const Pos p = ground(*o.level, static_cast<int64_t>(o.level->spawn().x) + i % 9, static_cast<int64_t>(o.level->spawn().z));
            o.level->world().set(p, o.level->world().blocks().DIRT);
            std::vector<std::function<void()>> some;
            {
                const std::lock_guard lock(mutex);
                some.swap(later);
            }
            for (const auto& work : some) work();
        }
        over = true;
        other.join();
        o.level->close();
        for (const auto& work : later) work();
    }
}

void resave(const fakes::Game& game, const fs::path& folder, int32_t ticks) {
    Opened o(game, folder);
    o.level->load_land({server::Level::center(o.level->spawn(), 96, 96)}, 15);
    if (ticks > 0) o.level->set_centers({server::Level::center(o.level->spawn(), 96, 96)});
    o.ticks(ticks);
    o.level->saving().save_all().get();
    std::printf("%zu cubes, %zu entities\n", o.level->world().cubes().size(), lying(*o.level).size());
    o.level->close();
}

}  // namespace

int main(int argc, char** argv) {
    const fakes::Game game(argv[1], argv[2]);
    if (argc > 4) {
#if defined(_WIN32)
        const HMODULE library = LoadLibraryExW(fs::path(argv[4]).make_preferred().c_str(), nullptr, LOAD_WITH_ALTERED_SEARCH_PATH);
        const void* function = library == nullptr ? nullptr : reinterpret_cast<const void*>(GetProcAddress(library, "sbw_last_error"));
#else
        void* library = dlopen(argv[4], RTLD_NOW | RTLD_LOCAL);
        const void* function = library == nullptr ? nullptr : dlsym(library, "sbw_last_error");
#endif
        if (function == nullptr || sbg_worldgen(function) != SBG_OK) fakes::give_up("the generator");
        if (argc > 6) {
            resave(game, argv[5], std::atoi(argv[6]));
            return 0;
        }
        played(game);
        with_rules(game);
        ends(game);
    } else {
        unknown_ones(const_cast<fakes::Game&>(game));
        camps(const_cast<fakes::Game&>(game));
        saving();
    }
    return report();
}
