// When the pipeline runs, and with which model. Any seed is served by the one that runs; worlds and previews share it. One that cannot start stays
// down: what is asked of it fails at once instead of trying again each time.
#pragma once

#include "game/terrain_model/setup.hpp"
#include "game/terrain_model/tile_cache.hpp"

namespace stonebreak::terrain {

// Of a status: the "vram" object. Nothing when there is none.
std::optional<sbg_vram> read_vram(std::string_view status);

// The last reading of the pipeline's GPU memory: at most one question a second, and none shown that is older than five.
class VramWatch {
public:
    std::optional<sbg_vram> latest(int64_t now_ms, const std::function<std::optional<std::string>()>& status);

private:
    std::mutex mutex_;
    int64_t asked_ = INT64_MIN / 2;
    int64_t read_ = 0;
    std::optional<sbg_vram> last_;
};

class Pipe {
public:
    Pipe(const Machine& machine, const Places& places, const Models& models, const Nvrtc& nvrtc);
    ~Pipe();

    Setup& setup() { return setup_; }
    const Launcher& launcher() const { return launcher_; }

    void start(const Progress& progress);  // throws TileError
    void stop();
    bool is_shut_down() const { return shut_down_; }

    // Never wait: one thread acts on the last wish.
    void prestart(const std::optional<ModelRef>& world);
    void prestart_forget();

    Models::Choice use(const ModelRef& world);
    void use_default() { select(std::nullopt); }
    std::string model_path() const;
    std::string label() const;

    std::optional<std::string> tile_namespace(int32_t world) const;
    std::string status() const;  // throws TileError
    std::optional<sbg_vram> vram(int64_t now_ms);

    void request(const TileRequest& r);
    TileFetch fetch(int32_t world);  // for a cache
    // Milliseconds to wait before asking again, 0 for no longer.
    int64_t wait_more(int64_t quiet_ms, int64_t waited_ms, int64_t most_ms) const;

private:
    struct Wish {
        bool forget;
        std::optional<ModelRef> world;
    };
    std::unique_lock<std::mutex> settled() const;  // the lock, when nobody is starting it
    void start(const Progress& progress, bool claim);
    void begin(std::unique_lock<std::mutex>& lock);
    std::shared_ptr<Service> open(const std::string& model);
    void stop(bool only_prestarted);
    void select(const std::optional<std::string>& model);
    void wish(Wish w);
    void run_wishes();
    void act(const Wish& w);

    const Machine& machine_;
    const Places& places_;
    const Models& models_;
    Launcher launcher_;
    Setup setup_;
    VramWatch vram_;

    mutable std::mutex mutex_;
    mutable std::condition_variable settled_;
    bool starting_ = false;
    std::shared_ptr<Service> service_;
    std::shared_ptr<const Release> last_;  // of the one before
    std::optional<std::string> world_model_, running_model_;
    std::vector<std::string> namespaces_;
    bool wanted_ = false;
    std::atomic<bool> shut_down_{false};
    std::optional<std::chrono::steady_clock::time_point> prestarted_;  // while nobody has claimed it
    std::atomic<int64_t> last_urgent_;

    std::mutex wishes_mutex_;
    std::condition_variable wished_;
    std::optional<Wish> wish_;
    bool ends_ = false;
    std::thread wishes_;
};

}  // namespace stonebreak::terrain
