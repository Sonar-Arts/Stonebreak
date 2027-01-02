// Blocks that move: doors, torches, fires, chests. To bodies and rays they are the boxes of their models as they stand now, which are no part of any
// cell's shape: boxes of their own in the physics.
#pragma once

#include "game/engine.hpp"
#include "game/shapes.hpp"
#include "game/world/world.hpp"

#include <map>
#include <set>

namespace stonebreak::server {

class ModelBoxes {
public:
    ModelBoxes(const World& world, Shapes& shapes) : world_(world), shapes_(shapes) {}

    // What the world tells of its cells and cubes.
    void block(const Pos& p, int32_t before, int32_t now);
    void state(const Pos& p);
    void installed(const CubePos& c);
    void gone(const CubePos& c);

    // Brings the boxes up to date. Cheap when nothing changed.
    void sync(cp_world* physics);
    void forget() { boxes_.clear(); }  // the physics is gone

private:
    bool moves(int32_t block) const { return (world_.rules(block) & SBG_HAS_CLIPS) != 0; }
    Box box(const Pos& p, int32_t block, const Text& raw) const;  // where its model is in the world

    struct Known {
        int32_t id;
        int32_t block;
        Text state;
    };

    const World& world_;
    Shapes& shapes_;
    std::set<Pos> positions_;
    std::map<Pos, Known> boxes_;
    bool changed_ = true;
    int32_t since_all_ = 0;  // every so often all are looked at, whatever was told
};

}  // namespace stonebreak::server
