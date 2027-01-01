#include "game/terrain_model/service.hpp"

#include "game/java.hpp"
#include "game/json.hpp"
#include "game/terrain_model/text.hpp"

#include <algorithm>
#include <bit>
#include <thread>

using namespace std::chrono_literals;

namespace stonebreak::terrain {

namespace {

int64_t nanos() { return std::chrono::steady_clock::now().time_since_epoch().count(); }
constexpr int64_t kSecond = 1'000'000'000;

}  // namespace

void Release::done() {
    const std::lock_guard lock(mutex_);
    done_ = true;
    changed_.notify_all();
}
bool Release::is_done() const {
    const std::lock_guard lock(mutex_);
    return done_;
}
bool Release::wait_for(std::chrono::milliseconds most) const {
    std::unique_lock lock(mutex_);
    return changed_.wait_for(lock, most, [&] { return done_; });
}

std::string Service::Key::text() const {
    return "Key[seed=" + std::to_string(seed) + ", tileX=" + std::to_string(x) + ", tileZ=" + std::to_string(z) + ", lod=" + std::to_string(lod) +
           ", world=" + std::to_string(world) + "]";
}

Service::Service(std::unique_ptr<Maker> maker, const std::vector<std::string>& worlds, const files::Path& cache, int64_t cache_bytes, const std::string& export_key,
                 const Settings& settings)
    : maker_(std::move(maker)), settings_(settings), last_active_(nanos()) {
    const Json info = Json::parse_first(maker_->info());
    model_id_ = info["model_id"].null() ? "" : info["model_id"].as_text();
    for (size_t i = 0; i < worlds.size(); i++) {
        maker_->set_world(static_cast<int32_t>(i), worlds[i]);
        tile_size_.push_back(Json::parse(worlds[i])["tile_size"].as_int(256));
        namespaces_.push_back(tile_namespace(worlds[i], model_id_, export_key));
    }
    store_ = std::make_unique<TileStore>(cache, namespaces_, cache_bytes);
    lanes_ = std::max(1, maker_->lanes());
}

Service::~Service() = default;

std::shared_ptr<Maker> Service::maker() const {
    const std::lock_guard lock(mutex_);
    return maker_;
}

std::shared_ptr<Service> Service::start(std::unique_ptr<Maker> maker, const std::vector<std::string>& worlds, const files::Path& cache, int64_t cache_bytes,
                                        const std::string& export_key, const Settings& settings) {
    const std::shared_ptr<Service> s(new Service(std::move(maker), worlds, cache, cache_bytes, export_key, settings));
    s->lanes_running_ = s->lanes_;
    s->io_running_ = s->idle_running_ = true;
    // The threads keep the service, so that one that is stuck in the model does not lose it. close() is who ends them.
    for (int32_t lane = 0; lane < s->lanes_; lane++) std::thread([s, lane] { s->run_lane(lane); }).detach();
    std::thread([s] { s->run_io(); }).detach();
    std::thread([s] { s->run_idle(); }).detach();
    return s;
}

void Service::active() {
    last_active_ = nanos();
    idle_level_ = 0;
}

// ---- Asking --------------------------------------------------------------------------------------------------------------------------------------

void Service::submit(const TileRequest& r) {
    if (closed_) throw failed("native terrain pipeline is closed");
    if (r.world < 0 || static_cast<size_t>(r.world) >= tile_size_.size()) {
        r.ask->refuse(failed("unknown world " + std::to_string(r.world)));
        return;
    }
    io([this, r] { look_up(r); });
}

void Service::io(std::function<void()> work) {
    const std::lock_guard lock(io_mutex_);
    if (io_ends_) throw failed("native terrain pipeline is closed");
    io_work_.push_back(std::move(work));
    io_changed_.notify_one();
}

void Service::run_io() {
    while (true) {
        std::function<void()> work;
        {
            std::unique_lock lock(io_mutex_);
            io_changed_.wait(lock, [&] { return io_ends_ || !io_work_.empty(); });
            if (io_work_.empty()) break;
            work = std::move(io_work_.front());
            io_work_.pop_front();
        }
        try {
            work();
        } catch (const std::exception& e) {
            log::warn(std::string("native terrain: ") + e.what());
        }
    }
    const std::lock_guard lock(ends_mutex_);
    io_running_ = false;
    ended_.notify_all();
}

void Service::look_up(const TileRequest& r) {
    if (r.ask->done()) return;
    const Key key{r.seed, r.x, r.z, r.lod, r.world};
    std::shared_ptr<const TileData> hit;
    try {
        hit = store_->get(key.world, key.seed, key.x, key.z, key.lod, PLANES);
    } catch (const std::exception& e) {
        log::warn("tile cache read failed for tile (" + std::to_string(r.x) + "," + std::to_string(r.z) + ") lod " + std::to_string(r.lod) + " seed " +
                  std::to_string(r.seed) + " world " + std::to_string(r.world) + ": " + e.what());
    }
    if (hit != nullptr) {
        hits_++;
        served_++;
        count(key, true);
        r.ask->answer(TileRef(Tile::of(hit, key.x, key.z, tile_size_[static_cast<size_t>(key.world)])));
        return;
    }
    {
        const std::lock_guard lock(mutex_);
        std::shared_ptr<Job>& job = jobs_[key];
        if (job == nullptr) {
            job = std::make_shared<Job>(Job{key, r.priority, ++order_, {r}});
            queue_.insert(job);
        } else {
            job->waiting.push_back(r);
            if (!job->started && r.priority < job->priority && queue_.erase(job) > 0) {  // the most urgent wish counts
                job->priority = r.priority;
                queue_.insert(job);
            }
        }
        work_.notify_all();
    }
    active();
}

// ---- Making --------------------------------------------------------------------------------------------------------------------------------------

bool Service::takes(int32_t lane) const {
    return !queue_.empty() && (lane != 0 || lanes_ < 2 || !settings_.express || (*queue_.begin())->priority <= SBG_PRIORITY_WORLD);
}

void Service::run_lane(int32_t lane) {
    while (!closed_) {
        std::shared_ptr<Job> job;
        {
            std::unique_lock lock(mutex_);
            if (!takes(lane)) {
                if (!closed_) work_.wait_for(lock, 1s);
                continue;
            }
            job = *queue_.begin();
            queue_.erase(queue_.begin());
            std::erase_if(job->waiting, [](const TileRequest& r) { return r.ask->done(); });
            if (job->waiting.empty()) {
                jobs_.erase(job->key);
                continue;
            }
            job->started = true;
        }
        const Key k = job->key;
        const int64_t began = nanos();
        building_++;
        active();
        std::shared_ptr<const TileData> data;
        TileRef tile;
        std::string trouble;
        try {
            data = maker_->tile(lane, k.world, k.seed, k.x, k.z, k.lod);
            building_--;
            const int64_t ms = (nanos() - began) / 1'000'000;
            made_++;
            made_ms_ += ms;
            tile = TileRef(Tile::of(data, k.x, k.z, tile_size_[static_cast<size_t>(k.world)]));
            log::debug("native tile " + k.text() + " built in " + std::to_string(ms) + " ms (lane " + std::to_string(lane) + ")");
        } catch (const std::exception& e) {
            if (data == nullptr) building_--;
            trouble = e.what();
        }
        std::vector<TileRequest> waiting;
        {
            const std::lock_guard lock(mutex_);
            jobs_.erase(k);
            waiting.swap(job->waiting);
        }
        if (tile) {
            for (const TileRequest& r : waiting) {
                served_++;
                count(k, false);
                r.ask->answer(tile);
            }
            try {
                io([this, k, data] { store_->put(k.world, k.seed, k.x, k.z, k.lod, *data); });
            } catch (const TileError&) {
                // closed while it was made
            }
        } else {
            failed_++;
            log::warn("native tile " + k.text() + " failed: " + trouble);
            for (const TileRequest& r : waiting) r.ask->refuse(failed("native terrain: " + trouble));
        }
        active();
    }
    const std::lock_guard lock(ends_mutex_);
    lanes_running_--;
    ended_.notify_all();
}

// ---- Being idle ----------------------------------------------------------------------------------------------------------------------------------

void Service::run_idle() {
    std::unique_lock lock(ends_mutex_);
    while (!ended_.wait_for(lock, 1s, [&] { return idle_ends_; })) {
        lock.unlock();
        look_if_idle();
        lock.lock();
    }
    idle_running_ = false;
    ended_.notify_all();
}

void Service::look_if_idle() {
    const std::shared_ptr<Maker> maker = this->maker();
    if (maker == nullptr) return;
    if (settings_.log_seconds > 0 && nanos() - last_log_ >= settings_.log_seconds * kSecond) {
        last_log_ = nanos();
        log::info("[terrain-mem] " + memory_summary(maker->stats()) + " generated=" + std::to_string(made_) + " served=" + std::to_string(served_) +
                  " byLod(served/disk/distinct)=" + by_lod());
    }
    if (closed_ || building_ > 0) return;
    {
        const std::lock_guard lock(mutex_);
        if (!jobs_.empty()) return;
    }
    const int64_t idle = nanos() - last_active_;
    try {
        if (idle_level_ < 2 && settings_.release_seconds > 0 && idle >= settings_.release_seconds * kSecond) {
            maker->release();
            idle_level_ = 2;
            log::info("native terrain idle for " + std::to_string(settings_.release_seconds) + " s: window caches released");
        } else if (idle_level_ < 1 && settings_.trim_seconds > 0 && idle >= settings_.trim_seconds * kSecond) {
            maker->trim();
            idle_level_ = 1;
        }
    } catch (const std::exception& e) {
        log::warn(std::string("native terrain idle trim failed: ") + e.what());
        idle_level_ = 2;  // not again every second
    }
}

// ---- What it says of itself ----------------------------------------------------------------------------------------------------------------------

void Service::count(const Key& k, bool from_disk) {
    const auto i = static_cast<size_t>(std::min(7, std::countr_zero(static_cast<uint32_t>(std::max(1, k.lod)))));
    const std::lock_guard lock(lods_mutex_);
    lods_[i].served++;
    if (from_disk) lods_[i].from_disk++;
    if (settings_.log_seconds > 0) lods_[i].tiles.insert({k.x, k.z, k.world});
}

std::string Service::by_lod() const {
    const std::lock_guard lock(lods_mutex_);
    std::string out;
    for (size_t i = 0; i < lods_.size(); i++) {
        if (lods_[i].served == 0) continue;
        if (!out.empty()) out += ' ';
        out += std::to_string(1 << i) + ":" + std::to_string(lods_[i].served) + "/" + std::to_string(lods_[i].from_disk) + "/" + std::to_string(lods_[i].tiles.size());
    }
    return out;
}

std::string memory_summary(const std::string& stats) {
    std::string out;
    for (const std::string_view k : {"host_cache_bytes", "host_evictions", "pool_host_live", "pool_host_cached", "pool_live", "pool_cached", "releases"}) {
        const std::string what = "\"" + std::string(k) + "\":";
        size_t at = stats.find(what);
        while (at != std::string::npos && (at + what.size() >= stats.size() || stats[at + what.size()] < '0' || stats[at + what.size()] > '9')) at = stats.find(what, at + 1);
        if (at == std::string::npos) continue;
        const size_t from = at + what.size();
        const int64_t v = parse_long(std::string_view(stats).substr(from, stats.find_first_not_of("0123456789", from) - from)).value_or(0);
        const bool number = k == "host_evictions" || k == "releases";
        if (!out.empty()) out += ' ';
        out += std::string(k == "host_cache_bytes" ? "host_cache" : k) + "=" + std::to_string(number ? v : v >> 20) + (number ? "" : "M");
    }
    return out;
}

std::string Service::status() const {
    const std::shared_ptr<Maker> maker = this->maker();
    size_t depth = 0;
    {
        const std::lock_guard lock(mutex_);
        depth = jobs_.size();
    }
    std::string names;
    for (const std::string& n : namespaces_) names += (names.empty() ? "" : ", ") + json_text(n);
    return "{\"backend\":\"native\",\"model_id\":" + json_text(model_id_) + ",\"lanes\":" + std::to_string(lanes_) + ",\"express_lane\":" +
           (settings_.express && lanes_ > 1 ? "true" : "false") + ",\"queue\":" + std::to_string(depth) + ",\"served\":" + std::to_string(served_) +
           ",\"cache_hits\":" + std::to_string(hits_) + ",\"generated\":" + std::to_string(made_) + ",\"failed\":" + std::to_string(failed_) +
           ",\"gen_ms\":" + std::to_string(made_ms_) + ",\"cache\":" + store_->stats() + ",\"native\":" + (maker == nullptr ? "{}" : maker->stats()) + ",\"cache_namespaces\":[" + names + "]}";
}

// ---- The end -------------------------------------------------------------------------------------------------------------------------------------

void Service::close() {
    closed_ = true;
    {
        std::unique_lock lock(ends_mutex_);
        idle_ends_ = true;
        ended_.notify_all();
        ended_.wait_for(lock, 30s, [&] { return !idle_running_; });  // what it gives back must be done before the model goes
    }
    {
        const std::lock_guard lock(mutex_);
        work_.notify_all();
    }
    {
        std::unique_lock lock(ends_mutex_);
        ended_.wait_for(lock, 30s, [&] { return lanes_running_ == 0; });
    }
    {
        const std::lock_guard lock(io_mutex_);
        io_ends_ = true;  // after what it still has to do
        io_changed_.notify_all();
    }
    bool stuck = false;
    {
        std::unique_lock lock(ends_mutex_);
        ended_.wait_for(lock, 10s, [&] { return !io_running_; });
        stuck = lanes_running_ > 0;
    }
    std::vector<TileRequest> left;
    {
        const std::lock_guard lock(mutex_);
        for (const auto& [key, job] : jobs_) left.insert(left.end(), job->waiting.begin(), job->waiting.end());
    }
    for (const TileRequest& r : left) r.ask->refuse(failed("native terrain pipeline stopped"));
    const auto free = [](Service& s) {
        std::shared_ptr<Maker> last;
        {
            const std::lock_guard lock(s.mutex_);
            last.swap(s.maker_);
        }
        last.reset();
        s.released_->done();
    };
    if (!stuck) {
        free(*this);
        return;
    }
    // To free the model under a tile that is being made would end the process, and not to free it at all would keep gigabytes of a second one's memory.
    log::warn("native terrain: a tile build is still running 30 s after close; freeing the pipeline when it ends");
    std::thread([s = shared_from_this(), free] {
        {
            std::unique_lock lock(s->ends_mutex_);
            s->ended_.wait(lock, [&] { return s->lanes_running_ == 0; });
        }
        free(*s);
        log::info("native terrain: the late build ended; pipeline freed");
    }).detach();
}

}  // namespace stonebreak::terrain
