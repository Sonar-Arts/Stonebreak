// The world's parts that need neither the engine nor a file: what is saved of a cube, the names of states, chance, and the order things wait in.
// How water, leaves and plants behave is compared with the Java they came from (WorldSystemsParityTest) and in the tests of blocks/ and world/.
#include "check.hpp"

#include "game/world/cube.hpp"
#include "game/world/random.hpp"
#include "game/world/schedule.hpp"
#include "game/world/states.hpp"
#include "game/world/ticks.hpp"
#include "game/error.hpp"

#include <filesystem>
#include <string>
#include <vector>

using namespace stonebreak;

namespace {

void cubes() {
    Cube c({1, 2, 3});
    CHECK(c.bytes(1 << 20).empty());
    const std::string chest = "chest:grid=I:1001:3", torch = "torch:state=Side;facing=EAST";
    c.set_text(700, &torch);
    c.set_text(3, &chest);
    const std::string_view animals("\0\1\2", 3), nothing;
    c.set_section("entities", &animals);
    c.set_section("camp", &nothing);
    CHECK(c.dirty());
    const std::string bytes = c.bytes(1 << 20);
    CHECK(!c.dirty());
    // Big-endian, the states first and by cell, then the sections by name.
    std::string expect("SBC1\0\3\0\6states\0\0\0\x3f\0\0\0\2\0\3\0\0\0\x13", 28);
    expect += chest + std::string("\x02\xbc\0\0\0\x1c", 6) + torch + std::string("\0\4camp\0\0\0\0\0\10entities\0\0\0\3\0\1\2", 27);
    CHECK(bytes == expect);

    Cube back({1, 2, 3});
    back.read(bytes);
    std::string got;
    CHECK(!back.dirty() && back.text(3, got) && got == chest && back.text(700, got) && got == torch && !back.text(4, got));
    CHECK(back.section("entities", got) && got == animals && back.section("camp", got) && got.empty() && !back.section("camps", got));
    CHECK(back.bytes(1 << 20) == bytes);
    back.set_section("entities", &animals);
    back.set_text(3, &chest);
    CHECK(!back.dirty());  // the same again
    back.set_text(3, nullptr);
    CHECK(back.dirty() && !back.has_text(3));
    CHECK(!back.bytes(10).empty() && back.dirty());  // no room: not written down

    for (size_t n = 0; n < bytes.size(); n++) {  // cut short anywhere, nothing of it counts
        back.read(std::string_view(bytes).substr(0, n));
        CHECK(back.bytes(1 << 20).empty());
    }
    back.read("not a cube at all");
    CHECK(back.texts().empty());
}

void names() {
    std::vector<std::string> heard;
    StateNames s([](void* user, int32_t number, const char* name) { static_cast<std::vector<std::string>*>(user)->push_back(std::to_string(number) + name); }, &heard);
    CHECK(s.count() == SBG_STATES_FIXED && heard.empty());
    CHECK(s.number(std::nullopt) == 0 && s.number("  ") == 0 && s.find("lit") == 0);
    CHECK(s.number("Lit") == 27 && s.number("Lit") == 27 && s.number("lit") == 28 && s.find("lit") == 28);
    CHECK(heard == (std::vector<std::string>{"27Lit", "28lit"}));
    CHECK(std::string(s.name(27)) == "Lit" && s.name(0) == nullptr && s.name(29) == nullptr && s.name(-1) == nullptr);

    const auto folder = std::filesystem::temp_directory_path() / "stonebreak-world-test";
    std::filesystem::remove_all(folder);
    s.save(folder / "block_states.txt");
    StateNames back(nullptr, nullptr);
    CHECK(back.load(folder / "block_states.txt") && back.count() == 28 && back.find("lit") == 28);
    CHECK(!back.load(folder / "missing.txt"));
    CHECK(throws<Error>([&] { back.replace({"x", "y"}); }));
    CHECK(back.count() == 28);  // as it was
    std::filesystem::remove_all(folder);
}

void chance() {
    // The numbers of WorldRandomTest, from java.util.Random.
    WorldRandom r(20'480);
    const int32_t first = r.stream("saplings").nextInt(1000);
    r.stream("kelp").nextInt(1000);
    const int32_t second = r.stream("saplings").nextInt(1000);
    r.restart();
    CHECK(r.stream("saplings").nextInt(1000) == first && r.stream("saplings").nextInt(1000) == second);
    CHECK(WorldRandom::stream_seed(1, "a") != WorldRandom::stream_seed(1, "b") && WorldRandom::stream_seed(1, "a") != WorldRandom::stream_seed(2, "a"));
}

void turns() {
    Schedule s;
    const Pos a{1, 1, 1}, b{-40, 1, 1}, c{3, 1, 1};
    s.add(b, 5);
    s.add(a, 5);
    s.add(c, 9);
    s.add(c, 2);   // earlier counts
    s.add(a, 7);   // later does not
    CHECK(s.size() == 3);
    CHECK(!s.take(1) && s.take(2) == c && !s.take(4) && s.take(5) == b && s.take(5) == a);
    CHECK(!s.take(100) && s.size() == 0);  // the turn c no longer has
    s.add(a, 1);
    s.add(b, 1);
    s.forget(b.cube());
    CHECK(s.size() == 1 && s.take(1) == a && !s.take(1));

    CubeScans scans;
    for (int64_t x = 0; x < 4; x++) scans.add({x, 0, 0});
    scans.add({1, 0, 0});
    scans.forget({2, 0, 0});
    std::vector<int64_t> seen;
    int64_t now = 0;
    const auto run = [&] { scans.run(10, [&] { return now; }, [&](const CubePos& p) { seen.push_back(p.x); now += 6; }); };
    run();
    CHECK(seen == (std::vector<int64_t>{0, 1}));  // then its time was up
    run();
    run();
    CHECK(seen == (std::vector<int64_t>{0, 1, 3}));
    scans.add({3, 0, 0});  // once for each time it is there
    run();
    CHECK(seen.size() == 3);

    LinkedMap<Pos, int32_t> m;
    m.put(c, 1);
    m.put(a, 2);
    m.put(c, 3);
    CHECK(m.begin()->first == c && m.begin()->second == 3 && m.size() == 2);
    m.erase(c);
    m.put(c, 4);
    CHECK(m.take_first().first == a && m.take_first().second == 4 && m.empty());

    CHECK(Pos::in({-1, 2, -3}, Pos{-5, 70, -90}.cell()) == (Pos{-5, 70, -90}));
    CHECK((CubePos{9, 0, 0} < CubePos{0, 0, 1}) && (CubePos{9, 0, 9} < CubePos{0, 1, 0}));

    Ticks t;
    CHECK(t.take(0.04f) == 0 && t.take(0.02f) == 1 && t.take(1.0f) == 2 && t.take(0) == 2 && Ticks().take(-1) == 0);
}

}  // namespace

int main() {
    cubes();
    names();
    chance();
    turns();
    return report();
}
