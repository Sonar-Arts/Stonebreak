// Who comes by itself, when, where and how many, and who goes again. The creatures are the host's: it says which there are, and makes and removes
// them when it is told to.
#pragma once

#include "game/generation/land.hpp"
#include "game/world/positions.hpp"

#include <cstdint>
#include <optional>
#include <unordered_map>
#include <utility>
#include <vector>

namespace stonebreak::generation {

// The host's dice. A double is two of the numbers java.util.Random makes one of.
class Chance {
public:
    explicit Chance(const sbg_random& random) : r_(random) {}
    int32_t number(int32_t bound) { return r_.next_int(r_.user, bound); }
    float part() { return r_.next_float(r_.user); }
    double fine_part() {
        const int64_t high = int64_t{number(1 << 26)} << 27;
        return static_cast<double>(high + number(1 << 27)) * 0x1.0p-53;
    }

private:
    const sbg_random& r_;
};

using Player = sbg_spawn_player;
using Creature = sbg_creature;
inline Spot place_of(const Player& p) { return {p.x, p.y, p.z}; }
inline Spot place_of(const Creature& c) { return {c.x, c.y, c.z}; }

// What a tick has to do with.
struct Spawning {
    const Content& content;
    const Land& land;
    const sbg_spawn_host& host;
    Chance chance;

    std::vector<Player> players() const;  // the dead too
    std::vector<Creature> creatures() const;
    bool night() const { return host.night(host.user) != 0; }
    void remove(size_t creature) const { host.remove(host.user, static_cast<int32_t>(creature)); }
    int32_t place(int32_t kind, int32_t look, const Spot& at) const { return host.place(host.user, kind, look, at[0], at[1], at[2]); }
};

bool can_spawn(const Content& content, const Land& land, const sbg_spawn_host& host, int32_t kind, const Spot& at);

// Seconds of a player in the Shade without a break, lap after lap. Who leaves it, dies or goes begins again.
class ShadeClock {
public:
    explicit ShadeClock(float lap) : lap_(lap) {}
    // Those who came round.
    std::vector<Player> run(const std::vector<Player>& players, float seconds, const Land& land);
    float at(int32_t player) const;

private:
    float lap_;
    std::unordered_map<int32_t, float> seconds_;
};

// A time that comes round. What is over is lost.
class Timer {
public:
    explicit Timer(float every) : every_(every) {}
    bool run(float seconds) {
        now_ += seconds;
        if (now_ < every_) return false;
        last_ = std::exchange(now_, 0.0f);
        return true;
    }
    float last() const { return last_; }

private:
    float every_;
    float now_ = 0;
    float last_ = 0;  // how long it was
};

// One kind of night creature.
struct NightRule {
    int32_t kind;
    int32_t fewest;  // that come together
    int32_t most;
    int32_t limit;   // of them at one time
    float away;      // from the player they come for, at least
    float apart;     // from the next of their kind; 0: no matter
};

class Spawner {
public:
    void tick(Spawning& s, float seconds);
    // How many animals the players' land may have.
    int32_t most(const Land& land, const std::vector<Player>& players);

private:
    void animals_come(Spawning& s);
    void animals_go(const Spawning& s);
    void night(Spawning& s, float seconds);
    void night_group(Spawning& s, const NightRule& rule, const Player& player);
    void fish(Spawning& s, float seconds);
    void school(Spawning& s, const Player& player);
    float weight(const Land& land, int64_t cx, int64_t cz);

    Timer animals_{10.0f};
    Timer animals_leave_{1.0f};
    Timer bands_{20.0f};
    Timer night_leave_{1.0f};
    Timer clock_{1.0f};
    Timer schools_{5.0f};
    Timer fish_leave_{1.0f};
    ShadeClock vestiges_{90.0f};
    // Of columns of cubes: the generator takes its time over a biome, all land in view is asked about every second, and it never changes.
    std::unordered_map<CubePos, float, PositionHash> weights_;
};

int32_t animal_limit(int32_t area);  // for so many 16 x 16 blocks of land

void animals_begin(const Content& content, const Land& land, const sbg_spawn_host& host, int64_t seed, int64_t cx, int64_t cz);

}  // namespace stonebreak::generation

struct sbg_spawner : stonebreak::generation::Spawner {};
