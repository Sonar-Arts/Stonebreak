// The world a server owns, with everything in it: its cells and the stream that loads them, who lives in it, what its blocks hold, its clock and weather,
// and when it is saved. It knows nothing of connections: what has to be told goes to a listener.
//
// THREADS. One thread opens, ticks and closes it. What is said for any thread is.
#pragma once

#include "game/containers/containers.hpp"
#include "game/handle.hpp"
#include "game/generation/terrain.hpp"
#include "game/living/entities.hpp"
#include "game/minds/noise.hpp"
#include "game/minds/roster.hpp"
#include "game/saves/records.hpp"
#include "game/server/rules.hpp"
#include "game/server/saving.hpp"
#include "game/things/thing.hpp"
#include "game/weather/clock.hpp"
#include "game/weather/weather.hpp"
#include "game/world/world.hpp"

#include <array>
#include <atomic>
#include <cstdint>
#include <filesystem>
#include <functional>
#include <memory>
#include <mutex>
#include <optional>
#include <string>
#include <vector>

namespace stonebreak::server {

// What a level tells. On the thread that ticks it, in the middle of things: a listener takes note and does not change the level.
class LevelListener {
public:
    virtual ~LevelListener() = default;
    // What the simulation did by itself (SBG_HAPPENED_*): blocks, water, layers of snow, states.
    virtual void happened(int32_t what, const Pos& at, int32_t value) = 0;
    // A cell's state is another one, by what it holds, by its facing or by its animation: those who see it have to hear.
    virtual void state_changed(const Pos& at) = 0;
    virtual void cube(int32_t what, const CubePos& at) = 0;  // SBG_CUBE_*, SBG_COLUMN_*
    virtual void joined(living::Entity& e) = 0;
    virtual void left(living::Entity& e) = 0;
    virtual void sound(int32_t type, const std::string& event, const Vec3d& at) = 0;  // an entity's, by its type and the name of the sound
    // A player's harm: what he dealt to one, and whether that one died of it. Crit and saved as it was rolled; what lasts has neither.
    virtual void credit(int32_t player, living::Entity& e, float dealt, bool killed, int32_t source, bool crit, bool saved) = 0;
    // A drop lies near players: how many of `count` somebody took.
    virtual int32_t take(living::Entity& drop, int32_t count) = 0;
};

// What Level::open throws when somebody set LevelOptions::stop.
class Stopped : public Error {
public:
    Stopped() : Error("opening the world was stopped") {}
};

struct LevelOptions {
    std::filesystem::path folder;     // of this world; it is made when it is not there
    std::string name;
    int64_t seed = 0;                 // of a new one
    std::optional<int64_t> chance;    // the seed of everything left to chance; none: another one each time
    std::function<int64_t()> nanos;   // the clock of play
    int32_t build_threads = 0;        // 0: as many as are good here
    std::function<void(const std::string& step, double part)> progress;
    const std::atomic<bool>* stop = nullptr;  // true: give up opening
};

// The numbers (sbg_entity_desc.who) of the entities a level makes itself begin here. Rules number theirs from below, so that no two are the same.
inline constexpr int64_t kFirstWho = int64_t{1} << 48;

class Level {
public:
    // Opens the world of a folder or makes a new one, finds where players begin and loads the land there. Throws Error, and closes what it had opened.
    static std::unique_ptr<Level> open(sbg_content& content, const LevelOptions& options, const Rules& rules);
    virtual ~Level() = default;

    virtual void listen(LevelListener* listener) = 0;  // before the first tick

    virtual sbg_content& handle() = 0;
    virtual const Content& content() const = 0;
    virtual World& world() = 0;
    virtual living::Place& place() = 0;
    virtual living::Entities& entities() = 0;
    virtual Containers& containers() = 0;
    virtual const Smelter& smelter() const = 0;
    virtual generation::Terrain& terrain() = 0;
    virtual WorldClock& clock() = 0;
    virtual Weather& weather() = 0;
    virtual cp_world* physics() = 0;         // with its doors and torches as they are now
    virtual bool column_ready(int64_t cx, int64_t cz) const = 0;  // every cube of its land is there; since it was opened, not since somebody listens
    virtual Saving& saving() = 0;
    virtual int64_t nanos() const = 0;       // the clock of play

    virtual int64_t seed() const = 0;
    virtual Vec3d spawn() const = 0;              // where players begin and come back to life
    virtual void set_spawn(const Vec3d& at) = 0;  // for scenes: where land is loaded while nobody is there; spawn() stays
    virtual saves::WorldRecord record() const = 0;                                          // any thread
    virtual void change(const std::function<void(saves::WorldRecord&)>& what) = 0;          // any thread; saved with the next save
    virtual const std::optional<saves::PlayerRecord>& host_record() const = 0;              // player.json: the host's
    virtual const std::optional<std::string>& notice() const = 0;                           // why something saved could not be taken as it is

    // Who the creatures know of, and where land is loaded: the same in each tick until it is said anew.
    virtual void set_roster(std::shared_ptr<minds::Roster> roster) = 0;
    struct Anchor {  // a player who counts for what comes by itself
        Vec3d at;
        int32_t view;
        bool alive;
        int32_t player;
    };
    virtual void set_anchors(std::function<std::vector<Anchor>()> anchors) = 0;
    virtual void set_centers(std::vector<cv_center> centers) = 0;
    static cv_center center(const Vec3d& at, int32_t across, int32_t up);

    // ---- Who and what comes into it. Each is added, and joins at the next tick.
    virtual living::Ref drop(const Vec3d& at, const ItemStack& stack, const std::optional<Vec3f>& way) = 0;  // a block or an item, with the way it jumps by itself
    virtual void drop_toward(const Vec3d& at, const ItemStack& stack, const double* near) = 0;                // out of a block somebody broke
    // What a player threw away, all in one, from `at` with the speed `way`. Nobody picks it up for a while. Null: there is no such item.
    virtual living::Ref toss(const Vec3d& at, const Vec3f& way, const ItemStack& stack) = 0;
    virtual void break_block(const Vec3d& at, int32_t block, const Text& state, const ItemStack* tool, int32_t snow, const double* near) = 0;  // what it leaves
    virtual living::Ref arrow(const Vec3d& at, const Vec3f& way, int32_t player) = 0;
    virtual living::Ref fire_bolt(const Vec3d& at, const Vec3f& way, int32_t player, const std::vector<float>& params) = 0;
    virtual living::Ref bobber(const Vec3d& at, const Vec3f& way, int32_t player) = 0;
    virtual living::Ref dinghy(const Vec3d& at, float yaw) = 0;
    virtual living::Ref spawn_creature(int32_t type, const Vec3d& at) = 0;  // null: nobody knows how

    virtual void tick(float seconds) = 0;
    virtual void hold_stream() = 0;  // keeps the land as it is loaded now, for good: for recordings
    // Waits until the land of these places is there, and nothing else is. Everybody who was there leaves with it at the next tick, and who was saved with
    // it comes then. Throws Error when it does not settle; `seconds` for a try, of which there are five.
    virtual void load_land(const std::vector<cv_center>& centers, int32_t seconds) = 0;
    // Saves, and lets go of everything: then the world is empty, and nobody is told anything any more. Throws Error when another thread is still in the
    // middle of a tick after 20 seconds; the world stays as it is then, and the level may not be destroyed.
    virtual void close() = 0;
};

}  // namespace stonebreak::server
