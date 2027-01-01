// When clients hear of a furnace, and how the holders of a world are walked. What furnaces, fires, chests and racks do is held to the old Java
// (ContainersParityTest).
#include "check.hpp"

#include "game/containers/containers.hpp"

#include <memory>
#include <string>
#include <vector>

using namespace stonebreak;

namespace {

std::string state(const char* lit, const char* ingredient, int burn, int cook) {
    return std::string("furnace:state=") + lit + ";ing=" + ingredient + ";fuel=coal:1;out=air:0;burn=" + std::to_string(burn) + ";burnTotal=100;cook=" + std::to_string(cook);
}

ProgressEcho told_once() {
    ProgressEcho echo;
    const std::string loaded = state("Lit", "ore:3", 100, 0);
    CHECK(echo.due(loaded));  // nobody has heard of it
    echo.sent(loaded);
    CHECK(!echo.due(loaded));
    return echo;
}

void progress_is_told_now_and_then() {
    ProgressEcho echo = told_once();
    for (int tick = 1; tick < ProgressEcho::kEvery; tick++) CHECK(!echo.due(state("Lit", "ore:3", 100 - tick, tick)));
    CHECK(echo.due(state("Lit", "ore:3", 100 - ProgressEcho::kEvery, ProgressEcho::kEvery)));
}

void contents_and_fire_are_told_at_once() {
    ProgressEcho echo = told_once();
    CHECK(echo.due(state("Lit", "ore:2", 99, 0)));
    echo.sent(state("Lit", "ore:2", 99, 0));
    CHECK(echo.due(state("Unlit", "ore:2", 0, 0)));
}

void progress_that_stops_is_told() {
    ProgressEcho echo = told_once();
    const std::string stalled = state("Lit", "ore:3", 99, 1);
    CHECK(!echo.due(stalled));
    CHECK(echo.due(stalled));  // it did not move for a tick
    echo.sent(stalled);
    CHECK(!echo.due(stalled));  // and only once
}

struct Thing {
    Pos pos;
};

void holders_are_walked_in_order_while_they_change() {
    int64_t version = 0;
    HolderMap<Thing> map(version);
    const auto put = [&](int64_t x, int64_t y, int64_t z) { return map.add(std::make_shared<Thing>(Thing{{x, y, z}})); };
    const auto first = put(5, 1, 0);
    CHECK(version == 1);
    CHECK(put(5, 1, 0) == first && version == 1);  // there is one
    put(-3, 1, 0);
    put(0, 0, 9);
    put(0, 1, -1);
    std::vector<Pos> seen;
    for (auto t = map.first(); t; t = map.after(t->pos)) {
        seen.push_back(t->pos);
        if (t->pos == Pos{0, 1, -1}) {
            map.take({-3, 1, 0});  // ahead of the walk: not seen
            put(9, 1, 0);          // and this one is
            put(0, 0, 0);          // behind it
        }
    }
    CHECK((seen == std::vector<Pos>{{0, 0, 9}, {0, 1, -1}, {5, 1, 0}, {9, 1, 0}}));
}

void the_holders_of_a_cube() {
    int64_t version = 0;
    HolderMap<Thing> map(version);
    for (const Pos& p : {Pos{0, 0, 0}, Pos{31, 31, 31}, Pos{32, 0, 0}, Pos{-1, 0, 0}, Pos{0, -1, 0}, Pos{0, 32, 0}, Pos{5, 7, 40}}) map.add(std::make_shared<Thing>(Thing{p}));
    CHECK(map.in({0, 0, 0}).size() == 2 && map.in({-1, 0, 0}).size() == 1 && map.in({0, -1, 0}).size() == 1 && map.in({4, 0, 0}).empty());
    map.remove({0, 0, 0});
    CHECK(map.in({0, 0, 0}).empty() && map.all().size() == 5 && version == 9);
}

}  // namespace

int main() {
    progress_is_told_now_and_then();
    contents_and_fire_are_told_at_once();
    progress_that_stops_is_told();
    holders_are_walked_in_order_while_they_change();
    the_holders_of_a_cube();
    return report();
}
