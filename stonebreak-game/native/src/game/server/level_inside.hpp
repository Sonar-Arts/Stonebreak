// What a Level is. level.cpp: how one is opened, ticked and closed; level_land.cpp: the stream, and where players begin; level_hosts.cpp: what the
// world, its entities and its containers ask and tell; level_things.cpp: who and what comes into it.
//
// WHAT A HOST FUNCTION THROWS does not go into the code that called it, which may be in the middle of something. In the stream it is logged and the
// next event comes; otherwise the step that led to it fails once it is over (after()).
#pragma once

#include "game/engine.hpp"
#include "game/generation/land.hpp"
#include "game/generation/spawner.hpp"
#include "game/server/contact.hpp"
#include "game/server/level.hpp"
#include "game/server/level_saving.hpp"
#include "game/server/model_boxes.hpp"
#include "game/server/rain.hpp"
#include "game/world/bodies.hpp"

#include <exception>
#include <unordered_map>
#include <unordered_set>
#include <utility>

namespace stonebreak::server {

class Inside final : public Level {
public:
    Inside(sbg_content& content, const LevelOptions& options, const Rules& rules);
    ~Inside() override;
    Inside(const Inside&) = delete;
    Inside& operator=(const Inside&) = delete;

    void begin();  // all of Level::open

    void listen(LevelListener* listener) override { listener_ = listener; }
    sbg_content& handle() override { return handle_; }
    const Content& content() const override { return handle_.content; }
    World& world() override { return *world_; }
    living::Place& place() override { return *place_; }
    living::Entities& entities() override { return *entities_; }
    Containers& containers() override { return *containers_; }
    const Smelter& smelter() const override { return *smelter_; }
    generation::Terrain& terrain() override { return *terrain_; }
    WorldClock& clock() override { return *clock_; }
    Weather& weather() override { return *weather_; }
    cp_world* physics() override;
    bool column_ready(int64_t cx, int64_t cz) const override { return ready_.contains({cx, 0, cz}); }
    Saving& saving() override { return *saving_; }
    int64_t nanos() const override { return options_.nanos(); }

    int64_t seed() const override { return seed_; }
    Vec3d spawn() const override { return spawn_; }
    void set_spawn(const Vec3d& at) override { idle_ = at; }
    saves::WorldRecord record() const override { return saving_->record(); }
    void change(const std::function<void(saves::WorldRecord&)>& what) override { saving_->change(what); }
    const std::optional<saves::PlayerRecord>& host_record() const override { return host_record_; }
    const std::optional<std::string>& notice() const override { return notice_; }

    void set_roster(std::shared_ptr<minds::Roster> roster) override { place_->watch(std::move(roster)); }
    void set_anchors(std::function<std::vector<Anchor>()> anchors) override { anchors_ = std::move(anchors); }
    void set_centers(std::vector<cv_center> centers) override;

    living::Ref drop(const Vec3d& at, const ItemStack& stack, const std::optional<Vec3f>& way) override;
    void drop_toward(const Vec3d& at, const ItemStack& stack, const double* near) override;
    living::Ref toss(const Vec3d& at, const Vec3f& way, const ItemStack& stack) override;
    void break_block(const Vec3d& at, int32_t block, const Text& state, const ItemStack* tool, int32_t snow, const double* near) override;
    living::Ref arrow(const Vec3d& at, const Vec3f& way, int32_t player) override;
    living::Ref fire_bolt(const Vec3d& at, const Vec3f& way, int32_t player, const std::vector<float>& params) override;
    living::Ref bobber(const Vec3d& at, const Vec3f& way, int32_t player) override;
    living::Ref dinghy(const Vec3d& at, float yaw) override;
    living::Ref spawn_creature(int32_t type, const Vec3d& at) override;

    void tick(float seconds) override;
    void hold_stream() override;
    void load_land(const std::vector<cv_center>& centers, int32_t seconds) override;
    void close() override;

private:
    // ---- level.cpp
    class Turn;  // of whoever ticks, writes down or closes the world: the others wait
    void open_world(const saves::WorldRecord& record);
    void report(const char* step, double part) const;
    void may_go_on() const;  // throws Stopped
    void tick_world(float seconds);
    void after();  // throws what a host function failed with meanwhile
    void flush_cubes();
    void freeze_camps();
    void commit();
    void save_states();
    void close_world();

    // ---- level_land.cpp
    void apply_centers();
    void stream(const cv_budget& budget);
    template <class Done, class Tell>
    void stream_until(const Vec3d& center, const Done& done, const Tell& tell);
    void load_around(const Vec3d& at);
    double drawn(int64_t x, int64_t z) const;  // the part of the land around there that is loaded
    bool settles(const std::vector<cv_center>& centers, int32_t seconds);
    sbg_land land();
    Vec3d find_spawn();
    Vec3d chosen_spawn(const std::array<double, 3>& at);
    Vec3d on_surface(const Vec3d& at);

    // ---- level_hosts.cpp
    static sbg_world_host world_host(Inside* self);
    static sbg_place_host place_host(Inside* self);
    static sbg_entities_host entities_host(Inside* self);
    static sbg_entity_host entity_host(Inside* self);
    static sbg_thing_host thing_host(Inside* self);
    static sbg_containers_host containers_host(Inside* self);
    static sbg_spawn_host spawn_host(Inside* self);
    template <class Body>
    void said(const Body& body) noexcept;
    template <class Body>
    int32_t asked(const Body& body) noexcept;
    void on_cube(int32_t what, const CubePos& c);
    void tell(const std::function<void(LevelListener&)>& what) const;
    void heard(const std::function<void(LevelListener&)>& what) const;
    cp_world* bare_physics();  // made when it is first needed; null once closed
    living::Entity* entity(int64_t who) const;
    int32_t restore(const sbg_saved_entity& saved, sbg_entity** made);
    int32_t first_animals(int64_t cx, int64_t cz);
    void spawn_tick(float seconds);
    struct Sky {
        int64_t ticks = -1;
        float light = 1;
        float fog = 0;
    };
    const Sky& sky();

    // ---- level_things.cpp
    using Maker = std::function<sbg_entity*(const sbg_entity_desc&)>;
    living::Ref make(int32_t type, const Vec3d& at, const Maker& maker);
    living::Ref make_drop(int32_t type, const Vec3d& at, const ItemStack& stack);
    void add_drop(int32_t type, const Vec3d& at, const ItemStack& stack, const Vec3f& way);
    void let_go(int64_t who);
    bool ready_for(const Vec3d& at) const;
    living::Ref creature(int32_t type, int32_t look, const Vec3d& at);
    sbg_random dice(const char* stream);

    sbg_content& handle_;
    const LevelOptions options_;
    const Rules& rules_;
    const std::filesystem::path cubes_;  // the folder of the cubes and the names of their states
    LevelListener* listener_ = nullptr;
    std::function<std::vector<Anchor>()> anchors_;

    int64_t seed_ = 0;
    Vec3d spawn_;
    Vec3d idle_;  // where land is loaded while nobody is there
    std::optional<saves::PlayerRecord> host_record_;
    std::optional<std::string> notice_;

    std::recursive_timed_mutex turn_;
    std::exception_ptr failed_;
    bool streaming_ = false;
    int32_t steps_ = 0;  // steps of ours that are under way
    bool closed_ = false;

    // Those further down use those further up.
    const sbg_entity_host entity_host_;
    const sbg_thing_host thing_host_;
    std::unique_ptr<sbg_states> states_;
    std::unique_ptr<generation::Terrain> terrain_;
    cv_world* voxels_ = nullptr;
    cv_store* store_ = nullptr;
    cv_stream* stream_ = nullptr;
    std::unique_ptr<sbg_world> world_;
    std::unique_ptr<sbg_bodies> bodies_;
    cp_world* physics_ = nullptr;
    std::unique_ptr<ModelBoxes> boxes_;
    std::shared_ptr<Smelter> smelter_;
    std::unique_ptr<Containers> containers_;
    std::unique_ptr<sbg_place> place_;
    std::mutex made_mutex_;
    std::unordered_map<int64_t, living::Entity*> made_;  // by this level: its maker's hold on each
    std::unique_ptr<sbg_entities> entities_;
    std::unordered_map<int64_t, living::Ref> there_;     // those that joined and have not left
    int64_t next_who_ = kFirstWho;
    generation::Spawner spawner_;
    Contact contact_;
    std::unique_ptr<WorldClock> clock_;
    std::unique_ptr<Weather> weather_;
    std::unique_ptr<Rain> rain_;
    Sky sky_;

    std::unordered_set<CubePos, PositionHash> ready_;  // columns; y 0
    std::vector<cv_center> centers_;
    std::optional<std::vector<cv_center>> applied_;
    bool held_ = false;

    std::mutex commit_;
    std::unique_ptr<LevelSaving> saving_;  // goes first
};

// The smallest and largest that every budget of the stream has: none.
inline constexpr cv_budget kUnlimited{};
inline constexpr cv_budget kPerTick{48, 96, int64_t{16} << 20, 64, {}};

}  // namespace stonebreak::server
