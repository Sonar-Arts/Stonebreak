// The pipeline while it runs: what is on disk is read from there, the rest waits in a queue for the lanes that make tiles on the GPU.
#pragma once

#include "game/terrain_model/maker.hpp"
#include "game/terrain_model/tile_store.hpp"

#include <array>
#include <chrono>
#include <deque>
#include <set>
#include <unordered_map>

namespace stonebreak::terrain {

struct TileRequest {
    int64_t seed;
    int32_t x, z, lod;
    int32_t priority;  // lower goes first
    int32_t world;
    std::shared_ptr<TileAsk> ask;  // one that is done before its tile is begun is dropped
};

// Until when somebody else still uses the GPU.
class Release {
public:
    void done();
    bool is_done() const;
    bool wait_for(std::chrono::milliseconds most) const;

private:
    mutable std::mutex mutex_;
    mutable std::condition_variable changed_;
    bool done_ = false;
};

class Service : public std::enable_shared_from_this<Service> {
public:
    struct Settings {
        // With several lanes the first makes only what a world is waiting for, so that such a tile never stands behind the far terrain's.
        bool express = true;
        int64_t trim_seconds = 5;       // idle that long: unused memory goes back; 0 never
        int64_t release_seconds = 120;  // and then what it has worked out too, which takes time to make again
        int64_t log_seconds = 0;
    };

    // `worlds` in the order of their numbers, each as the model reads it. Throws Error.
    static std::shared_ptr<Service> start(std::unique_ptr<Maker> maker, const std::vector<std::string>& worlds, const files::Path& cache, int64_t cache_bytes,
                                          const std::string& export_key, const Settings& settings);
    ~Service();

    const std::vector<std::string>& namespaces() const { return namespaces_; }
    const std::string& model_id() const { return model_id_; }
    void submit(const TileRequest& r);  // throws TileError when it is closed
    std::string status() const;         // JSON

    // Waits for the tiles being made, half a minute at most; if one takes longer the model is freed when it is done, which `released` tells.
    void close();
    std::shared_ptr<const Release> released() const { return released_; }

    void look_if_idle();  // once a second by itself

private:
    struct Key {
        int64_t seed;
        int32_t x, z, lod, world;
        auto operator<=>(const Key&) const = default;
        std::string text() const;
    };
    struct Job {
        Key key;
        int32_t priority;
        int64_t order;
        std::vector<TileRequest> waiting;
        bool started = false;
    };
    struct Sooner {
        bool operator()(const std::shared_ptr<Job>& a, const std::shared_ptr<Job>& b) const {
            return a->priority != b->priority ? a->priority < b->priority : a->order < b->order;
        }
    };

    Service(std::unique_ptr<Maker> maker, const std::vector<std::string>& worlds, const files::Path& cache, int64_t cache_bytes, const std::string& export_key,
            const Settings& settings);
    void io(std::function<void()> work);
    void run_io();
    void run_lane(int32_t lane);
    void run_idle();
    bool takes(int32_t lane) const;
    void look_up(const TileRequest& r);
    void active();
    void count(const Key& k, bool from_disk);
    std::string by_lod() const;

    std::shared_ptr<Maker> maker() const;  // none any more after close
    std::shared_ptr<Maker> maker_;
    std::vector<int32_t> tile_size_;
    std::string model_id_;
    std::vector<std::string> namespaces_;
    std::unique_ptr<TileStore> store_;
    const Settings settings_;
    int32_t lanes_ = 1;
    const std::shared_ptr<Release> released_ = std::make_shared<Release>();

    mutable std::mutex mutex_;  // of the jobs
    std::condition_variable work_;
    std::set<std::shared_ptr<Job>, Sooner> queue_;
    std::map<Key, std::shared_ptr<Job>> jobs_;
    int64_t order_ = 0;
    std::atomic<bool> closed_{false};

    std::mutex io_mutex_;
    std::condition_variable io_changed_;
    std::deque<std::function<void()>> io_work_;
    bool io_ends_ = false;

    // Threads that are not done yet.
    std::mutex ends_mutex_;
    std::condition_variable ended_;
    int32_t lanes_running_ = 0;
    bool io_running_ = false, idle_running_ = false;
    bool idle_ends_ = false;

    std::atomic<int64_t> served_{0}, hits_{0}, made_{0}, failed_{0}, made_ms_{0};
    std::atomic<int64_t> last_active_;
    std::atomic<int32_t> building_{0};
    std::atomic<int32_t> idle_level_{0};  // 1: trimmed, 2: released
    int64_t last_log_ = 0;
    mutable std::mutex lods_mutex_;
    struct Lod {
        int64_t served = 0, from_disk = 0;
        std::set<std::array<int32_t, 3>> tiles;  // only when it is logged
    };
    std::array<Lod, 8> lods_;
};

std::string memory_summary(const std::string& stats);

}  // namespace stonebreak::terrain
