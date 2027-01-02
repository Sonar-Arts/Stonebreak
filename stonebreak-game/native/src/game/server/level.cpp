// How a level is opened, ticked, written down and closed.
#include "game/server/level_inside.hpp"

#include "game/java.hpp"
#include "game/saves/files.hpp"
#include "game/world/looks.hpp"

#include <algorithm>
#include <chrono>
#include <cmath>
#include <limits>
#include <random>
#include <string>
#include <thread>

namespace stonebreak::server {

namespace {

constexpr const char* kStates = "block_states.txt";
constexpr auto kPatience = std::chrono::seconds(20);

int64_t any_seed() {
    std::random_device device;
    return static_cast<int64_t>(uint64_t{device()} << 32 | device());
}

int32_t build_threads(int32_t asked) { return asked > 0 ? asked : std::max(1, static_cast<int32_t>(std::thread::hardware_concurrency()) / 2); }

saves::WorldRecord new_world(const LevelOptions& options) {
    saves::WorldRecord w;
    w.seed = options.seed;
    w.name = options.name;
    w.created = w.last_played = saves::LocalTime::now();
    w.height_curve = SBG_CURRENT_CURVE;
    w.features = SBG_CURRENT_FEATURES;
    w.standard_shape = SBG_CURRENT_SHAPE;
    return w;
}

std::optional<std::string> both(const std::optional<std::string>& a, const std::optional<std::string>& b) { return !a ? b : !b ? a : std::optional(*a + " " + *b); }

void worked(int32_t result, const char* what) {
    if (result < 0) log::error(std::string(what) + ": " + cv_last_error());
}

}  // namespace

// ---- Whose turn it is -----------------------------------------------------------------------------------------------------------------------

// One thread ticks, writes down and closes a level, so nobody waits. But when that one hangs, another may save and close, and the world may not be
// walked or freed under a tick.
class Inside::Turn {
public:
    explicit Turn(Inside& level) : level_(level), mine_(level.turn_.try_lock_for(kPatience)) {}
    Turn(const Turn&) = delete;
    Turn& operator=(const Turn&) = delete;
    ~Turn() {
        if (mine_) level_.turn_.unlock();
    }
    explicit operator bool() const { return mine_; }

private:
    Inside& level_;
    const bool mine_;
};

// ---- Opening --------------------------------------------------------------------------------------------------------------------------------

std::unique_ptr<Level> Level::open(sbg_content& content, const LevelOptions& options, const Rules& rules) {
    auto level = std::make_unique<Inside>(content, options, rules);
    level->begin();  // what it throws closes what there is by then
    return level;
}

Inside::Inside(sbg_content& content, const LevelOptions& options, const Rules& rules)
    : handle_(content), options_(options), rules_(rules), cubes_(options.folder / "cubes"), entity_host_(entity_host(this)), thing_host_(thing_host(this)) {
    if (!options_.nanos) throw Error("a level needs a clock");
    if (options_.name.empty()) throw Error("World name cannot be null or empty");
}

void Inside::report(const char* step, double part) const {
    if (options_.progress) options_.progress(step, part);
}

void Inside::may_go_on() const {
    if (options_.stop != nullptr && options_.stop->load()) throw Stopped();
}

void Inside::begin() {
    may_go_on();
    const saves::WorldFiles files(options_.folder);
    std::error_code error;
    std::filesystem::create_directories(options_.folder, error);
    if (error) throw Error("Failed to create world directory: " + error.message());
    saves::Opened found = files.open(saves::LocalTime::now());
    may_go_on();
    // It is there and cannot be opened safely: as a new one its first save would replace it. Every file is where it was.
    if (found.outcome != SBG_OPENED && found.outcome != SBG_NO_WORLD) {
        throw Error("World '" + options_.name + "' was not opened: " + found.error.value_or("it cannot be read"));
    }
    const bool existing = found.outcome == SBG_OPENED && found.world.has_value();
    const saves::WorldRecord record = existing ? *found.world : new_world(options_);
    if (record.generator == SBG_TERRAIN_MODEL) {
        throw Error("World '" + options_.name + "' was not opened: its land comes from the Daedalus terrain model, which this server does not have");
    }
    seed_ = record.seed;
    idle_ = {record.spawn[0], record.spawn[1], record.spawn[2]};
    if (existing) {
        host_record_ = std::move(found.player);
        notice_ = both(found.world_notice, found.player_notice);
    }

    if (!existing) files.begin(record);
    open_world(record);
    saving_ = std::make_unique<LevelSaving>(ToSave{
        .files = files,
        .record = record,
        .now =
            [this](saves::WorldRecord& w) {
                w.ticks = clock_->ticks();
                const Weather::Now now = weather_->now();
                w.weather_seconds = java::to_long(now.seconds);
                w.weather = now.mode;
                w.zones = now.zones;
            },
        .flush = [this] { flush_cubes(); },
        .commit = [this] { commit(); },
        .freeze = [this] { freeze_camps(); },
    });

    // Where new players appear, and where everybody comes back to life. Never where somebody was when the world was saved.
    spawn_ = record.explicit_spawn ? chosen_spawn(record.spawn) : find_spawn();
    idle_ = {static_cast<double>(static_cast<float>(spawn_.x)), static_cast<double>(static_cast<float>(spawn_.y)), static_cast<double>(static_cast<float>(spawn_.z))};
    if (!record.explicit_spawn) {
        saving_->change([&](saves::WorldRecord& w) {
            w.spawn = {spawn_.x, spawn_.y, spawn_.z};
            w.explicit_spawn = true;
        });
    }
    may_go_on();
    saving_->start_auto();
    log::info("Booted '" + options_.name + "' (seed=" + std::to_string(seed_) + ", " + (existing ? "loaded" : "new") + "), spawn=(" + java::to_string(spawn_.x) + ", " +
              java::to_string(spawn_.y) + ", " + java::to_string(spawn_.z) + ")");
}

// Everything that a cube meets when it comes has to be there before the first one does: else what was saved with it is lost.
void Inside::open_world(const saves::WorldRecord& record) {
    states_ = std::make_unique<sbg_states>(nullptr, nullptr);
    try {
        states_->load(cubes_ / kStates);
    } catch (const std::exception& e) {
        log::error("The block-state table of " + saves::utf8_of(cubes_) + " is unreadable; starting fresh: " + e.what());
    }

    sbg_terrain_desc t{};
    t.seed = seed_;
    t.type = record.generator;
    t.scale = record.terrain_scale;
    t.layout = record.climate;
    t.curve = record.height_curve;
    t.features = record.features;
    t.shape = record.standard_shape;
    t.states = states_.get();
    terrain_ = std::make_unique<generation::Terrain>(handle_.host, handle_.content, t);
    const cv_generator* const generator = terrain_->exact().table();

    cv_world_desc w{};
    w.min_y = SBG_MIN_Y;
    w.max_y = SBG_MAX_Y;
    w.air_id = static_cast<uint16_t>(content().blocks.AIR);
    voxels_ = cv_world_create_with_generator(&w, generator);
    if (voxels_ == nullptr) throw Error(std::string("cv_world_create_with_generator: ") + cv_last_error());
    const sbg_looks looks{1, 0, nullptr, nullptr};  // nobody sees it here
    define_voxels(content(), voxels_, looks);
    store_ = cv_store_open(saves::utf8_of(cubes_).c_str());
    if (store_ == nullptr) throw Error(std::string("cv_store_open: ") + cv_last_error());
    cv_stream_desc s{};
    s.store = store_;
    s.generator = generator;
    s.worker_threads = build_threads(options_.build_threads);
    s.mesh_flags = CV_STREAM_NO_MESH;
    stream_ = cv_stream_create(voxels_, &s);
    if (stream_ == nullptr) throw Error(std::string("cv_stream_create: ") + cv_last_error());

    sbg_world_desc d{};
    d.content = &handle_;
    d.states = states_.get();
    d.voxels = voxels_;
    d.min_y = SBG_MIN_Y;
    d.max_y = SBG_MAX_Y;
    d.chance = options_.chance.value_or(any_seed());
    d.mode = SBG_WORLD_SERVER;
    d.host = world_host(this);
    world_ = std::make_unique<sbg_world>(d);
    boxes_ = std::make_unique<ModelBoxes>(*world_, handle_.shapes);
    bodies_ = std::make_unique<sbg_bodies>(handle_, world_.get());
    smelter_ = std::make_shared<Smelter>(content());
    smelter_->load();
    containers_ = std::make_unique<Containers>(content(), world_.get(), smelter_, containers_host(this));
    containers_->attach();
    clock_ = std::make_unique<WorldClock>(record.ticks);
    weather_ = std::make_unique<Weather>(static_cast<double>(record.weather_seconds), record.weather, record.zones, std::numeric_limits<double>::quiet_NaN());
    place_ = std::make_unique<sbg_place>(world_.get(), 0, place_host(this));
    entities_ = std::make_unique<sbg_entities>(*place_, entities_host(this));
    entities_->keep_unreadable = true;
    rain_ = std::make_unique<Rain>(*world_, *terrain_, *weather_, seed_);
}

// ---- A tick ---------------------------------------------------------------------------------------------------------------------------------

void Inside::after() {
    if (failed_) std::rethrow_exception(std::exchange(failed_, nullptr));
}

void Inside::tick(float seconds) {
    const Turn turn(*this);
    if (!turn) throw Error("the world is still in another tick");
    if (closed_) throw Error("the world is closed");
    const struct Step {
        int32_t& steps;
        explicit Step(int32_t& s) : steps(s) { ++steps; }
        ~Step() { --steps; }
    } step(steps_);
    tick_world(seconds);
    entities_->tick(seconds);
    after();
    spawn_tick(seconds);
    clock_->advance(seconds);
    weather_->advance(seconds);
    rain_->tick(*entities_, seconds);
}

void Inside::tick_world(float seconds) {
    apply_centers();
    stream(kPerTick);
    world_->tick(seconds);
    after();
    contact_.tick(*world_, *entities_, seconds);
    containers_->tick(seconds);
    after();
}

// ---- Writing down ---------------------------------------------------------------------------------------------------------------------------

void Inside::flush_cubes() {
    const Turn turn(*this);
    if (!turn) throw Error("the world is still ticking: what the game keeps with its cubes is not saved this time");
    if (world_->closed()) return;
    world_->flush(false);
}

void Inside::freeze_camps() {
    const Turn turn(*this);
    if (!turn) throw Error("the world is still ticking");
    containers_->freeze();
}

void Inside::save_states() {
    try {
        states_->save(cubes_ / kStates);
    } catch (const std::exception& e) {
        log::error("Could not save the block-state table to " + saves::utf8_of(cubes_) + ": " + e.what());
    }
}

void Inside::commit() {
    const std::lock_guard lock(commit_);
    if (stream_ == nullptr) return;
    save_states();  // cubes speak of its numbers, so it comes first
    const int32_t result = cv_stream_save_all(stream_);
    save_states();  // the thread that ticks may have named a state, and put it into a cube, meanwhile
    if (result < 0) throw Error(std::string("cv_stream_save_all: ") + cv_last_error());
}

// ---- The end --------------------------------------------------------------------------------------------------------------------------------

void Inside::close() {
    if (closed_) return;
    if (saving_) saving_->close();
    const Turn turn(*this);
    if (!turn) throw Error("The world is still ticking after 20 s: it is left as it is");
    if (rain_) rain_->close();
    if (entities_) entities_->end();
    closed_ = true;
    close_world();
    listener_ = nullptr;
    anchors_ = nullptr;
}

// The other way round than it was opened. Nothing may be skipped because something before it failed.
void Inside::close_world() {
    if (place_) {
        place_->end_paths();
        place_->watch(nullptr);
    }
    if (world_) world_->set_physics(nullptr);
    if (physics_ != nullptr) cp_world_destroy(std::exchange(physics_, nullptr));
    if (boxes_) boxes_->forget();
    if (world_ && stream_ != nullptr) {
        try {
            world_->flush(true);  // only what was given to the cubes before: who would write down the rest may be gone, and would write nothing over it
        } catch (const std::exception& e) {
            log::error(std::string("The last changes of the cubes could not be written down: ") + e.what());
        }
    }
    {
        const std::lock_guard lock(commit_);
        if (stream_ != nullptr) {
            save_states();
            worked(cv_stream_destroy(std::exchange(stream_, nullptr)), "cv_stream_destroy");
        }
    }
    if (store_ != nullptr) worked(cv_store_close(std::exchange(store_, nullptr)), "cv_store_close");
    ready_.clear();
    if (containers_) containers_->close();
    if (world_) world_->close();
    if (voxels_ != nullptr) cv_world_destroy(std::exchange(voxels_, nullptr));
    if (terrain_) terrain_->close();
}

Inside::~Inside() {
    try {
        close();
    } catch (const std::exception& e) {
        log::error(std::string("Closing the world: ") + e.what());
        const std::lock_guard wait(turn_);  // better late than under a tick
        try {
            close();
        } catch (const std::exception& again) {
            log::error(std::string("Closing the world: ") + again.what());
        }
    }
    there_.clear();
    std::unordered_map<int64_t, living::Entity*> made;
    {
        const std::lock_guard lock(made_mutex_);
        made.swap(made_);
    }
    for (const auto& [who, e] : made) e->let_go();
}

}  // namespace stonebreak::server
