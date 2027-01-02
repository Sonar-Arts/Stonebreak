// The saving of a level (saving.hpp), with what only the level itself asks of it.
//
// A save has two halves. What the game keeps with its cubes is put into them on the thread that ticks; the files are written by others. Files of one
// kind are written one after the other, so an older save never ends up over a newer one.
#pragma once

#include "game/saves/save_points.hpp"
#include "game/server/saving.hpp"
#include "game/server/workers.hpp"

#include <condition_variable>
#include <memory>
#include <mutex>
#include <thread>

namespace stonebreak::server {

// What the saving takes from its level.
struct ToSave {
    saves::WorldFiles files;
    saves::WorldRecord record;
    std::function<void(saves::WorldRecord&)> now;  // writes the time of day and the weather into it; any thread
    std::function<void()> flush;                   // what the game keeps with its cubes goes into them; the thread that ticks
    std::function<void()> commit;                  // changed cubes go to the disk; any thread, one at a time
    std::function<void()> freeze;                  // the camps too, for good
    std::function<int64_t()> wall = {};            // milliseconds, for the time played; none: the real ones
};

class LevelSaving final : public Saving {
public:
    explicit LevelSaving(ToSave what);
    ~LevelSaving() override { close(); }
    LevelSaving(const LevelSaving&) = delete;
    LevelSaving& operator=(const LevelSaving&) = delete;

    void set_owner(OnTick owner) override;
    void set_host(std::function<std::optional<saves::PlayerRecord>()> host) override;

    std::shared_future<void> save_all() override;
    void flush(const std::string& why) override;
    void start_auto() override;
    void suspend() override { points_.suspend(); }
    void resume() override { points_.resume(wall_now()); }

    std::shared_future<void> save_player(const std::string& name, std::string json) override;
    std::future<std::optional<std::string>> load_player(const std::string& name) override;
    std::future<std::filesystem::path> set_player_aside(const std::string& name) override;
    const std::optional<std::string>& failed_last() const override { return failed_last_; }

    // Any thread. The time played grows in here, so nobody else has a record of his own.
    saves::WorldRecord record() const;
    void change(const std::function<void(saves::WorldRecord&)>& what);

    // The last save, by the thread that calls. Waits for the disk; nothing of it runs afterwards.
    void close();

private:
    struct Job;
    struct Ask;
    // What was handed to the thread that ticks may be done only as long as this is here.
    struct Door {
        std::recursive_mutex mutex;
        bool open = true;
    };

    int64_t wall_now() const { return what_.wall(); }
    bool on_tick(std::function<void()> work);  // false: there is no such thread yet
    saves::WorldRecord counted();
    std::optional<saves::PlayerRecord> host() const;
    void flush_cubes() const;
    std::shared_future<void> save(bool here);
    std::shared_future<void> write(const std::shared_ptr<Job>& job);
    void run_auto();
    void save_auto();

    ToSave what_;
    saves::SavePoints points_;
    mutable std::mutex mutex_;  // of what is below, up to the door
    saves::WorldRecord record_;
    OnTick owner_;
    std::function<std::optional<saves::PlayerRecord>()> host_;
    bool warned_ = false;
    std::shared_ptr<Door> door_ = std::make_shared<Door>();

    std::mutex auto_mutex_;
    std::condition_variable auto_wakes_;
    bool auto_ends_ = false;
    std::thread auto_;
    std::optional<std::string> failed_last_;

    Workers workers_{4};
};

}  // namespace stonebreak::server
