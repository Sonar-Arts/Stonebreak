// Plants that grow, and tilled ground that dries. Timers only run while the cube is loaded. They are saved in a section of the cube, every second and
// at every save: u32 n | n x (u16 cell | i32 ticks), big-endian. They are not in the block's state, where each second would be a new state.
#pragma once

#include "game/block_state.hpp"
#include "game/world/positions.hpp"
#include "game/world/ticks.hpp"
#include "stonebreak/world.h"

#include <atomic>
#include <cstdint>
#include <string>
#include <string_view>
#include <vector>

namespace stonebreak {

class Cube;
class World;

// Saplings, each of which becomes its tree after 5 to 10 minutes. One without room tries again every 10 seconds.
class Saplings {
public:
    Saplings(World& world, std::string_view section) : world_(world), section_(section) {}

    void tick(float seconds) { advance(ticks_.take(seconds)); }
    void advance(int32_t ticks);
    int32_t growing() const { return static_cast<int32_t>(left_.size()); }
    int32_t left(const Pos& p) const;

    void changed(const Pos& p, int32_t before, int32_t now);
    void installed(const Cube& c);
    void save(const CubePos& c);
    void gone(const CubePos& c);

private:
    void step();
    void persist(const CubePos& c);
    bool grow(const Pos& p);

    World& world_;
    std::string section_;
    Ticks ticks_;
    LinkedMap<Pos, int32_t> left_;
    int64_t now_ = 0;
};

bool is_sapling(const Content& content, int32_t block);

// Kelp grows a block at a time, in 45 to 90 seconds, until only the highest cell of water is free above it. The top block alone has a timer, and only
// while there is water to grow into: wild kelp, which comes full-grown, costs nothing until something cuts it.
class Kelp {
public:
    explicit Kelp(World& world) : world_(world) {}

    void tick(float seconds) { advance(ticks_.take(seconds)); }
    void advance(int32_t ticks);
    int32_t growing() const { return static_cast<int32_t>(left_.size()); }
    int32_t left(const Pos& p) const;

    void changed(const Pos& p, int32_t before, int32_t now);
    void installed(const Cube& c);
    void save(const CubePos& c);
    void gone(const CubePos& c);

private:
    void step();
    void grow(const Pos& tip);
    bool can_grow(const Pos& p) const;
    void forget(const Pos& p);
    void persist(const CubePos& c);

    World& world_;
    Ticks ticks_;
    LinkedMap<Pos, int32_t> left_;
    int64_t now_ = 0;
};

// Plants of one block that go through stages, each with a look of its own. The stage is the block's state; the time left in it is not.
class StagedPlants {
public:
    StagedPlants(World& world, std::string_view section, int32_t what) : world_(world), section_(section), what_(what) {}
    virtual ~StagedPlants() = default;

    void tick(float seconds) { advance(ticks_.take(seconds)); }
    void advance(int32_t ticks);
    int32_t growing() const { return static_cast<int32_t>(growing_.size()); }
    int32_t left(const Pos& p) const;

    void changed(const Pos& p, int32_t before, int32_t now);
    // Begins to look after the plants of a cube that are not looked after yet. One without a saved timer, as a wild bush, gets a new one.
    void resume(const Cube& c);
    void save(const CubePos& c);
    void gone(const CubePos& c);

protected:
    static constexpr int32_t kWaits = -1;  // a stage that does not end by itself

    virtual int32_t plant() const = 0;
    virtual int32_t stage_of(const std::string& state) const = 0;  // negative: none
    virtual std::string state_of(int32_t stage) const = 0;
    virtual int32_t ticks_of(int32_t stage, float roll) const = 0;
    virtual bool faster(const Pos&) const { return false; }  // twice as fast, for now

    void restart(const Pos& p, int32_t stage);

    World& world_;

private:
    struct Growing {
        int32_t stage;
        int32_t left;
    };
    void step();
    void enter(const Pos& p, int32_t stage);
    float roll();

    std::string section_;
    int32_t what_;
    Ticks ticks_;
    LinkedMap<Pos, Growing> growing_;
    int64_t now_ = 0;
};

// 2 to 4 minutes for each stage of growing, 2 to 3 for each of bearing. A ripe one waits to be picked and then bears again.
class Bushes final : public StagedPlants {
public:
    static constexpr std::string_view kSection = "blueberries";
    explicit Bushes(World& world) : StagedPlants(world, kSection, SBG_HAPPENED_BUSH) {}
    bool pick(const Pos& p);
    static int32_t ticks(int32_t stage, float roll);

protected:
    int32_t plant() const override;
    int32_t stage_of(const std::string& state) const override;
    std::string state_of(int32_t stage) const override;
    int32_t ticks_of(int32_t stage, float roll) const override { return ticks(stage, roll); }
};

// 1 to 2 minutes a stage, half that on wet ground.
class Wheat final : public StagedPlants {
public:
    explicit Wheat(World& world) : StagedPlants(world, "wheat", SBG_HAPPENED_WHEAT) {}

protected:
    int32_t plant() const override;
    int32_t stage_of(const std::string& state) const override;
    std::string state_of(int32_t stage) const override;
    int32_t ticks_of(int32_t stage, float roll) const override;
    bool faster(const Pos& p) const override;
};

// Tilled ground takes up water from a source up to 7 blocks away, on its level or one higher, the sooner the nearer, and dries when there is none.
// Each block is looked at once in two seconds, a part of them every tick.
class Soil {
public:
    explicit Soil(World& world) : world_(world) {}

    void tick(float seconds) { advance(ticks_.take(seconds)); }
    void advance(int32_t ticks);
    int32_t looked_after() const { return static_cast<int32_t>(soil_.size()); }

    void changed(const Pos& p, int32_t before, int32_t now);
    void installed(const Cube& c);
    void gone(const CubePos& c);

private:
    int64_t update(const Pos& p, int64_t since);
    void set(const Pos& p, int32_t moisture);
    int32_t to_water(const Pos& p) const;

    World& world_;
    Ticks ticks_;
    LinkedMap<Pos, int64_t> soil_;  // when its step began; the one that waits longest for a look is first
    int64_t now_ = 0;
};

}  // namespace stonebreak
