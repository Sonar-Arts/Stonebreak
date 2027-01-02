#include "game/server/level_saving.hpp"

#include "game/error.hpp"

#include "mason/host/utf8.hpp"

#include <atomic>
#include <chrono>
#include <exception>
#include <utility>

namespace stonebreak::server {

namespace {

using std::chrono::seconds;
using std::chrono::steady_clock;

constexpr int32_t kParts = SBG_SAVE_WORLD | SBG_SAVE_CUBES;

std::shared_future<void> done() {
    std::promise<void> p;
    p.set_value();
    return p.get_future().share();
}

template <class T>
std::future<T> refused(const char* why) {
    std::promise<T> p;
    p.set_exception(std::make_exception_ptr(Error(why)));
    return p.get_future();
}

constexpr const char* kOver = "the world is closed";

}  // namespace

// A save on its way: done when both halves of it are written.
struct LevelSaving::Job {
    saves::WorldRecord world;
    std::optional<saves::PlayerRecord> player;
    std::promise<void> promise;
    std::shared_future<void> future = promise.get_future().share();
    std::atomic<int32_t> left{2};
    std::mutex mutex;
    std::exception_ptr failed;

    void fail(std::exception_ptr why) {
        const std::lock_guard lock(mutex);
        if (!failed) failed = std::move(why);
    }
    void end() {
        if (failed) {
            promise.set_exception(failed);
        } else {
            promise.set_value();
        }
    }
    // One half: what it throws fails the save, and the other half goes on.
    template <class Body>
    void half(const char* name, const Body& body) {
        try {
            body();
        } catch (const std::exception& e) {
            log::error(std::string("[SAVE] ") + name + " save failed: " + e.what());
            fail(std::current_exception());
        }
        if (left.fetch_sub(1) == 1) end();
    }
};

LevelSaving::LevelSaving(ToSave what) : what_(std::move(what)), points_(0), record_(std::move(what_.record)) {
    if (!what_.wall) {
        what_.wall = [] { return static_cast<int64_t>(std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::system_clock::now().time_since_epoch()).count()); };
    }
    points_.played(wall_now());  // it counts from now
}

void LevelSaving::set_owner(OnTick owner) {
    const std::lock_guard lock(mutex_);
    owner_ = std::move(owner);
}

void LevelSaving::set_host(std::function<std::optional<saves::PlayerRecord>()> host) {
    const std::lock_guard lock(mutex_);
    host_ = std::move(host);
}

saves::WorldRecord LevelSaving::record() const {
    const std::lock_guard lock(mutex_);
    return record_;
}

void LevelSaving::change(const std::function<void(saves::WorldRecord&)>& what) {
    const std::lock_guard lock(mutex_);
    what(record_);
}

// The time counts as played the moment it is in the record: two saves at once do not count it twice, and a failed one loses nothing.
saves::WorldRecord LevelSaving::counted() {
    const std::lock_guard lock(mutex_);
    record_.played_ms += points_.played(wall_now());
    record_.last_played = saves::LocalTime::now();
    what_.now(record_);
    return record_;
}

bool LevelSaving::on_tick(std::function<void()> work) {
    OnTick owner;
    {
        const std::lock_guard lock(mutex_);
        if (!owner_) {
            if (!std::exchange(warned_, true)) {
                log::warn("[SAVE] Nobody ticks this world yet: saves write its cubes without what the game keeps with them (they get that when they leave, and at the end)");
            }
            return false;
        }
        owner = owner_;
    }
    owner([door = door_, work = std::move(work)] {
        const std::lock_guard in(door->mutex);
        if (door->open) work();
    });
    return true;
}

std::optional<saves::PlayerRecord> LevelSaving::host() const {
    std::function<std::optional<saves::PlayerRecord>()> ask;
    {
        const std::lock_guard lock(mutex_);
        ask = host_;
    }
    return ask ? ask() : std::nullopt;
}

// A failure leaves what the cubes had from before.
void LevelSaving::flush_cubes() const {
    try {
        what_.flush();
    } catch (const std::exception& e) {
        log::error(std::string("[SAVE] What the game keeps with its cubes could not be written down: ") + e.what());
    }
}

// ---- All of it ------------------------------------------------------------------------------------------------------------------------------

std::shared_future<void> LevelSaving::save_all() { return save(false); }

// `here`: this thread is the one that ticks, or that one has ended.
std::shared_future<void> LevelSaving::save(bool here) {
    if (points_.begin(SBG_SAVE_ALL, kParts) == 0) return done();
    const int64_t began = wall_now();
    auto job = std::make_shared<Job>();
    job->world = counted();
    const auto rest = [this, job, began](bool ticks) {
        try {
            job->player = host();
        } catch (const std::exception& e) {
            log::error(std::string("[SAVE] The host's player could not be read, nothing is saved: ") + e.what());
            job->fail(std::current_exception());
            job->end();
            return;
        }
        if (ticks) flush_cubes();
        write(job);
        log::debug("[SAVE] Everything is on its way to the disk after " + std::to_string(wall_now() - began) + "ms");
    };
    if (here) {
        rest(true);
    } else if (!on_tick([rest] { rest(true); })) {
        rest(false);
    }
    return job->future;
}

std::shared_future<void> LevelSaving::write(const std::shared_ptr<Job>& job) {
    const auto give = [&](const char* lane, std::function<void()> half) {
        if (workers_.run(lane, std::move(half))) return;
        job->half(lane, [] { throw Error(kOver); });
    };
    give("world", [this, job] {
        job->half("Metadata", [&] {
            what_.files.write(job->world);
            if (job->player) what_.files.write(*job->player);
        });
    });
    give("cubes", [this, job] { job->half("Cube", what_.commit); });
    return job->future;
}

void LevelSaving::flush(const std::string& why) {
    if (points_.begin(SBG_SAVE_FLUSH, kParts) == 0) {
        log::info("[SAVE] Flush skipped (" + why + "): writes are suspended");
        return;
    }
    const std::shared_future<void> all = save_all();
    if (all.wait_for(seconds(SBG_FLUSH_SECONDS)) != std::future_status::ready) {
        log::error("[SAVE] Flush failed (" + why + "): it takes longer than " + std::to_string(SBG_FLUSH_SECONDS) + "s");
        return;
    }
    try {
        all.get();
        log::info("[SAVE] Flush completed (" + why + ")");
    } catch (const std::exception& e) {
        log::error("[SAVE] Flush failed (" + why + "): " + e.what());
    }
}

// ---- By itself ------------------------------------------------------------------------------------------------------------------------------

// What the thread that ticks is asked for, and who waits for it.
struct LevelSaving::Ask {
    std::optional<saves::PlayerRecord> player;
    std::exception_ptr failed;
    bool answered = false;  // with the mutex of the autosave
    bool late = false;      // nobody waits any more
};

void LevelSaving::start_auto() {
    const std::lock_guard lock(auto_mutex_);
    if (auto_ends_ || auto_.joinable()) return;
    auto_ = std::thread([this] { run_auto(); });
    log::info("[SAVE] Auto-save started - interval: " + std::to_string(SBG_AUTOSAVE_SECONDS) + "s");
}

void LevelSaving::run_auto() {
    auto next = steady_clock::now();
    for (;;) {
        next += seconds(SBG_AUTOSAVE_SECONDS);
        {
            std::unique_lock lock(auto_mutex_);
            if (auto_wakes_.wait_until(lock, next, [&] { return auto_ends_; })) return;
        }
        try {
            save_auto();
        } catch (const std::exception& e) {
            log::error(std::string("[AUTO-SAVE] Failed before writing: ") + e.what());
        }
    }
}

void LevelSaving::save_auto() {
    if (points_.begin(SBG_SAVE_AUTO, kParts) == 0) return;
    const struct End {
        saves::SavePoints& points;
        ~End() { points.auto_end(); }
    } end{points_};
    const int64_t began = wall_now();

    const auto ask = std::make_shared<Ask>();
    const bool asked = on_tick([this, ask] {
        {
            const std::lock_guard lock(auto_mutex_);
            if (ask->late) return;
        }
        std::optional<saves::PlayerRecord> player;
        std::exception_ptr failed;
        try {
            player = host();
        } catch (const std::exception&) {
            failed = std::current_exception();
        }
        if (!failed) flush_cubes();
        {
            const std::lock_guard lock(auto_mutex_);
            ask->player = std::move(player);
            ask->failed = failed;
            ask->answered = true;
        }
        auto_wakes_.notify_all();
    });
    auto job = std::make_shared<Job>();
    if (asked) {
        std::unique_lock lock(auto_mutex_);
        auto_wakes_.wait_for(lock, seconds(SBG_SNAPSHOT_SECONDS), [&] { return ask->answered || auto_ends_; });
        ask->late = true;
        if (ask->failed) std::rethrow_exception(ask->failed);
        if (!ask->answered && auto_ends_) return;  // the last save has it all
        if (!ask->answered) {
            log::error("[AUTO-SAVE] The thread that ticks did not answer within " + std::to_string(SBG_SNAPSHOT_SECONDS) + "s: the rest is saved without its part");
        }
        job->player = std::move(ask->player);
    }
    job->world = counted();
    try {
        write(job).get();
    } catch (const std::exception&) {
        return;  // it has been said
    }
    const int64_t took = wall_now() - began;
    log::info("[AUTO-SAVE] Completed in " + std::to_string(took) + "ms");
    if (took > SBG_SLOW_SAVE_MS) log::warn("[AUTO-SAVE] WARNING: Save took " + std::to_string(took) + "ms");
}

// ---- The players, by name -------------------------------------------------------------------------------------------------------------------

namespace {

std::string lane_of(const std::string& name) { return "player " + name; }

}  // namespace

std::shared_future<void> LevelSaving::save_player(const std::string& name, std::string json) {
    if (points_.suspended() || json.empty()) return done();
    const auto promise = std::make_shared<std::promise<void>>();
    std::shared_future<void> future = promise->get_future().share();
    const bool taken = workers_.run(lane_of(name), [this, promise, name, json = std::move(json)] {
        try {
            what_.files.write_player(std::u16string_view(mason::host::to_utf16(name)), json);
            promise->set_value();
        } catch (const std::exception& e) {
            log::error("[SAVE] Failed to save player '" + name + "': " + e.what());
            promise->set_exception(std::current_exception());
        }
    });
    if (!taken) {
        log::error("[SAVE] Failed to save player '" + name + "': " + kOver);
        promise->set_exception(std::make_exception_ptr(Error(kOver)));
    }
    return future;
}

std::future<std::optional<std::string>> LevelSaving::load_player(const std::string& name) {
    const auto promise = std::make_shared<std::promise<std::optional<std::string>>>();
    std::future<std::optional<std::string>> future = promise->get_future();
    const bool taken = workers_.run(lane_of(name), [this, promise, name] {
        try {
            promise->set_value(what_.files.read_player(std::u16string_view(mason::host::to_utf16(name))));
        } catch (const std::exception& e) {
            log::error("[LOAD] Failed to load player '" + name + "': " + e.what());
            promise->set_exception(std::current_exception());
        }
    });
    return taken ? std::move(future) : refused<std::optional<std::string>>(kOver);
}

std::future<std::filesystem::path> LevelSaving::set_player_aside(const std::string& name) {
    if (points_.suspended()) return refused<std::filesystem::path>("writes are suspended");
    const auto promise = std::make_shared<std::promise<std::filesystem::path>>();
    std::future<std::filesystem::path> future = promise->get_future();
    const bool taken = workers_.run(lane_of(name), [this, promise, name] {
        try {
            promise->set_value(what_.files.set_player_aside(std::u16string_view(mason::host::to_utf16(name))));
        } catch (const std::exception&) {
            promise->set_exception(std::current_exception());
        }
    });
    return taken ? std::move(future) : refused<std::filesystem::path>(kOver);
}

// ---- The end --------------------------------------------------------------------------------------------------------------------------------

void LevelSaving::close() {
    if (!points_.close()) return;
    // An autosave that waits for the thread that ticks waits for this one here: it gives up. One that writes is waited for.
    {
        const std::lock_guard lock(auto_mutex_);
        auto_ends_ = true;
    }
    auto_wakes_.notify_all();
    if (auto_.joinable()) auto_.join();
    // What is still to be done on that thread is done now or never: the last save has it too.
    {
        const std::lock_guard in(door_->mutex);
        door_->open = false;
    }
    if (points_.suspended()) {
        log::info("[SAVE] Flush skipped (service close): writes are suspended");
    } else {
        try {
            what_.freeze();
        } catch (const std::exception& e) {
            log::error(std::string("[SAVE] The camps could not be written down before the last save: ") + e.what());
        }
        const std::shared_future<void> last = save(true);
        while (last.wait_for(seconds(SBG_FLUSH_SECONDS)) != std::future_status::ready) log::warn("[SAVE] The last save is still being written ...");
        try {
            last.get();
            log::info("[SAVE] Flush completed (service close)");
        } catch (const std::exception& e) {
            log::error(std::string("[SAVE] Flush failed (service close): ") + e.what());
            failed_last_ = e.what();
        }
    }
    workers_.finish();
    log::info("[SAVE] SaveService closed");
}

}  // namespace stonebreak::server
