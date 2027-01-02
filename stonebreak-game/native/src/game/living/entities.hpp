// All entities of a world: who is in it, in the order they came, and the tick that goes through them.
//
// Handles, the order, what comes and goes, and the questions about places are the engine's (cenda/entity.h); bodies are told to it before each question.
#pragma once

#include "game/living/entity.hpp"

#include <functional>
#include <memory>
#include <mutex>
#include <unordered_map>
#include <vector>

namespace stonebreak::living {

class Entities {
public:
    Entities(const Place& place, const sbg_entities_host& host);
    ~Entities();
    Entities(const Entities&) = delete;
    Entities& operator=(const Entities&) = delete;

    void add(Entity& e);
    void remove(Entity& e);
    int32_t state(const Entity& e) const;

    const Place& place() const { return place_; }
    int32_t me = -1;  // the player of this machine, on a client
    void tick(float seconds);
    void end();
    bool awake(const Entity& e) const;

    int64_t version() const;
    std::vector<Ref> all(bool coming) const;
    std::shared_ptr<const std::vector<Ref>> live() const;  // all of them, as they are now; without copying
    Ref named(int64_t who) const;

    std::vector<Ref> find(int32_t type, bool creatures, const Vec3d* near, double within);
    Ref nearest(int32_t type, const Vec3d& p);
    struct Crossing {
        Entity* entity;
        float at;
    };
    void aim() const { asked(host_.aimed(host_.user)); }  // before their models' boxes are asked for
    // Nearest first; who came first when two are as near. Called with each while nobody can leave.
    void cross(const double from[3], const double direction[3], float most, float margin, const std::function<void(const Crossing&)>& found);

    // ---- With their cubes (cubes.cpp)
    void clear_cube(const CubePos& c);
    void cube(int32_t what, Cube* cube, const CubePos& c);
    std::vector<Ref> of_cube(const CubePos& c);
    // A record that cannot even be read stays as it is, like one whose host does not know what it is. Otherwise it takes its cube's others with it.
    bool keep_unreadable = false;

private:
    using List = std::vector<Ref>;

    void let_go(const Entity& e) const;
    List come();
    List go();
    void refresh();
    void tell_bodies(bool with_models);
    Entity* by_handle(ce_handle h) const;
    List named(const std::vector<ce_handle>& handles) const;
    void push_apart(const List& all);
    void move(Entity& e, int32_t lived, float seconds);

    void installed(Cube& cube, const CubePos& c);
    void saving(Cube& cube, const CubePos& c);
    void column_ready(const CubePos& c);
    void index();
    // The records of a cube that nobody here can make anything of: written back as they are, in their places among the others.
    struct Unknown {
        size_t place;
        std::string text;
    };
    std::unordered_map<CubePos, std::vector<Unknown>, PositionHash> unknown_;

    const Place& place_;
    const sbg_entities_host host_;
    struct Free {
        void operator()(ce_world* w) const { ce_world_destroy(w); }
    };
    std::unique_ptr<ce_world, Free> world_;

    // Adding and asking is for any thread. Never held while a host is told of something but `aimed` and `let_go`.
    mutable std::recursive_mutex mutex_;
    std::vector<Ref> by_slot_;
    std::shared_ptr<const List> live_ = std::make_shared<List>();
    int64_t version_ = 0;
    std::vector<ce_body> bodies_;

    std::unordered_map<CubePos, List, PositionHash> by_cube_;
    bool by_cube_stale_ = true;
};

// The same question of creatures in no list: `found` gets their places in `all`.
void cross(const std::vector<const Entity*>& all, const double from[3], const double direction[3], float most, float margin,
           const std::function<void(size_t, float)>& found);

}  // namespace stonebreak::living

struct sbg_entities : stonebreak::living::Entities {
    using Entities::Entities;
};
