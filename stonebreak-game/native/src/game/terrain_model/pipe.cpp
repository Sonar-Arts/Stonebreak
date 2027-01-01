#include "game/terrain_model/pipe.hpp"

#include "game/java.hpp"
#include "game/java_math.hpp"
#include "game/json.hpp"
#include "game/terrain_model/text.hpp"

#include <algorithm>
#include <cstring>

using namespace std::chrono_literals;

namespace stonebreak::terrain {

namespace {

int64_t nanos() { return std::chrono::steady_clock::now().time_since_epoch().count(); }

}  // namespace

// ---- GPU memory ----------------------------------------------------------------------------------------------------------------------------------

std::optional<sbg_vram> read_vram(std::string_view status) {
    Json all;
    try {
        all = Json::parse_first(status);
    } catch (const Error&) {
        return std::nullopt;
    }
    const Json& v = all["vram"];
    if (!v.is_object()) return std::nullopt;
    sbg_vram out{};
    const auto text = [&](const char* name, char* to, size_t cap) {
        const std::string s = v[name].null() ? "" : v[name].as_text();
        std::memcpy(to, s.data(), std::min(s.size(), cap - 1));
    };
    const auto number = [&](const char* name) -> int64_t {
        const Json& n = v[name];
        if (n.is_text()) {
            const std::string s(java::trim(n.as_text()));
            if (const auto whole = parse_long(s)) return *whole;
            const auto real = java::parse_double(s);
            return real ? java::to_long(*real) : -1;
        }
        if (n.null() || n.is_object() || n.is_array()) return -1;
        return parse_long(n.as_text()).value_or(java::to_long(n.as_double()));
    };
    text("device", out.device, sizeof out.device);
    text("gpu", out.gpu, sizeof out.gpu);
    out.process = number("process_bytes");
    out.allocated = number("allocated_bytes");
    out.reserved = number("reserved_bytes");
    out.peak = number("peak_bytes");
    out.device_used = number("device_used_bytes");
    out.device_total = number("device_total_bytes");
    return out;
}

std::optional<sbg_vram> VramWatch::latest(int64_t now_ms, const std::function<std::optional<std::string>()>& status) {
    bool ask = false;
    {
        const std::lock_guard lock(mutex_);
        ask = now_ms - asked_ >= 1000;
        if (ask) asked_ = now_ms;
    }
    if (ask) {
        const std::optional<std::string> s = status();
        const std::optional<sbg_vram> v = s ? read_vram(*s) : std::nullopt;
        const std::lock_guard lock(mutex_);
        last_ = v;
        read_ = now_ms;
    }
    const std::lock_guard lock(mutex_);
    return last_ && now_ms - read_ <= 5000 ? last_ : std::nullopt;
}

// ---- Starting and stopping -----------------------------------------------------------------------------------------------------------------------

Pipe::Pipe(const Machine& machine, const Places& places, const Models& models, const Nvrtc& nvrtc)
    : machine_(machine),
      places_(places),
      models_(models),
      launcher_(machine, places, models, nvrtc, [this] { return model_path(); }),
      setup_(machine, places, models, nvrtc, launcher_),
      last_urgent_(nanos()) {}

Pipe::~Pipe() {
    {
        const std::lock_guard lock(wishes_mutex_);
        ends_ = true;
        wished_.notify_all();
    }
    if (wishes_.joinable()) wishes_.join();
    stop();
}

std::string Pipe::model_path() const {
    {
        const std::lock_guard lock(mutex_);
        if (world_model_) return *world_model_;
    }
    return models_.default_path();
}

std::string Pipe::label() const { return std::string(MODEL_NAME) + " \xC2\xB7 " + files::text(files::path(model_path()).filename()); }

std::unique_lock<std::mutex> Pipe::settled() const {
    std::unique_lock lock(mutex_);
    settled_.wait(lock, [&] { return !starting_; });
    return lock;
}

void Pipe::start(const Progress& progress) { start(progress, true); }

void Pipe::start(const Progress& progress, bool claim) {
    if (const Verdict& v = machine_.verdict(); !v.enough) throw failed(disabled_text(v));
    setup_.wait(progress);  // rather than racing it for the card
    std::unique_lock lock = settled();
    if (claim) prestarted_.reset();
    else if (wanted_ && service_ != nullptr) return;  // somebody else's, who still uses it
    wanted_ = true;
    shut_down_ = false;
    if (service_ != nullptr) return;
    starting_ = true;
    lock.unlock();
    progress(0.0);
    lock.lock();
    begin(lock);
    if (!claim) prestarted_ = std::chrono::steady_clock::now();
    lock.unlock();
    progress(1.0);
}

// With the lock and `starting_`, and without either while it works.
void Pipe::begin(std::unique_lock<std::mutex>& lock) {
    lock.unlock();
    std::shared_ptr<Service> service;
    std::string model;
    std::exception_ptr trouble;
    try {
        model = model_path();
        service = open(model);
    } catch (...) {
        trouble = std::current_exception();
    }
    lock.lock();
    starting_ = false;
    settled_.notify_all();
    if (trouble) {
        wanted_ = false;
        std::rethrow_exception(trouble);
    }
    service_ = service;
    running_model_ = model;
    namespaces_ = service->namespaces();
}

std::shared_ptr<Service> Pipe::open(const std::string& model) {
    const files::Path logs = places_.logs();
    try {
        files::make_folders(logs);
    } catch (const Error&) {
        throw failed("could not create the terrain log directory " + files::text(logs));
    }
    models_.need(model);
    std::shared_ptr<const Release> last;
    {
        const std::lock_guard lock(mutex_);
        last = last_;
    }
    if (last != nullptr && !last->is_done()) {  // two at once would need twice the memory
        const int64_t seconds = machine_.number("stonebreak.terrain.releaseWaitSeconds", 60);
        log::info("waiting for the previous terrain pipeline to be freed before starting a new one");
        if (!last->wait_for(std::chrono::seconds(seconds))) {
            throw failed("the previous terrain pipeline is still shutting down (a tile build has not finished in " + std::to_string(seconds) +
                         " s); not opening a second one - try again shortly");
        }
    }
    std::shared_ptr<Service> service = launcher_.start();
    log::info(std::string("terrain: ") + MODEL_NAME + " in-process (native), model " + service->model_id());
    return service;
}

void Pipe::stop() { stop(false); }

void Pipe::stop(bool only_prestarted) {
    std::shared_ptr<Service> service;
    {
        const std::unique_lock lock = settled();
        if (only_prestarted && !prestarted_) return;
        prestarted_.reset();
        wanted_ = false;
        shut_down_ = true;
        service.swap(service_);
        running_model_.reset();
        if (service != nullptr) last_ = service->released();
    }
    if (service == nullptr) return;
    log::info("Stopping the native terrain pipeline");
    service->close();
}

// ---- Which model ---------------------------------------------------------------------------------------------------------------------------------

Models::Choice Pipe::use(const ModelRef& world) {
    Models::Choice c = models_.resolve(world);
    if (c.notice) log::warn(*c.notice);
    else log::info("terrain: world model " + c.path);
    select(c.path);
    return c;
}

void Pipe::select(const std::optional<std::string>& model) {
    const std::string path = model ? *model : models_.default_path();
    std::string from;
    {
        const std::unique_lock lock = settled();
        world_model_ = model;
        if (service_ != nullptr && running_model_ && *running_model_ != path) from = *running_model_;
    }
    if (from.empty()) return;
    log::info("terrain model changes from " + from + " to " + path + ": restarting the service");
    stop();  // the next start takes the new one
}

// ---- Ahead of a world ----------------------------------------------------------------------------------------------------------------------------

void Pipe::prestart(const std::optional<ModelRef>& world) {
    if (!machine_.is("stonebreak.tgmpipe.prestart", "off")) wish({false, world});
}

void Pipe::prestart_forget() { wish({true, std::nullopt}); }

void Pipe::wish(Wish w) {
    const std::lock_guard lock(wishes_mutex_);
    if (ends_) return;
    wish_ = std::move(w);
    if (!wishes_.joinable()) wishes_ = std::thread([this] { run_wishes(); });
    wished_.notify_all();
}

void Pipe::run_wishes() {
    std::unique_lock lock(wishes_mutex_);
    while (!ends_) {
        wished_.wait_for(lock, 15s, [&] { return ends_ || wish_; });
        if (ends_) return;
        const std::optional<Wish> w = std::exchange(wish_, std::nullopt);  // the last one; those before it are forgotten
        lock.unlock();
        try {
            if (w) {
                act(*w);
            } else {
                const int64_t most = machine_.number("stonebreak.tgmpipe.prestartIdleSeconds", 300);
                bool idle = false;
                {
                    const std::lock_guard its(mutex_);
                    idle = prestarted_ && std::chrono::steady_clock::now() - *prestarted_ > std::chrono::seconds(most);
                }
                if (idle) {
                    log::info("TGMPipe was prestarted but no world used it; stopping it");
                    stop(true);
                }
            }
        } catch (const std::exception& e) {
            log::info(std::string("TGMPipe prestart failed (the world start will try again): ") + e.what());
        }
        lock.lock();
    }
}

void Pipe::act(const Wish& w) {
    if (w.forget) {
        stop(true);
        return;
    }
    const int64_t began = nanos();
    const std::string now = model_path();
    std::optional<std::string> model;
    if (w.world) model = models_.resolve(*w.world).path;
    const bool replace = model && *model != now;
    {
        const std::unique_lock lock = settled();
        const bool up = wanted_ && service_ != nullptr;
        if (up && !prestarted_) return;  // a world's or the mapper's: never touched
        if (replace) world_model_ = model;  // what that world will choose anyway
        if (!replace && up) {
            prestarted_ = std::chrono::steady_clock::now();  // still looked at
            return;
        }
    }
    if (replace) stop(true);
    start([](double) { return true; }, false);
    log::info("TGMPipe prestarted in " + std::to_string((nanos() - began) / 1'000'000) + " ms");
}

// ---- What it gives -------------------------------------------------------------------------------------------------------------------------------

std::optional<std::string> Pipe::tile_namespace(int32_t world) const {
    const std::lock_guard lock(mutex_);
    return world >= 0 && static_cast<size_t>(world) < namespaces_.size() ? std::optional(namespaces_[static_cast<size_t>(world)]) : std::nullopt;
}

std::string Pipe::status() const {
    std::shared_ptr<Service> service;
    {
        const std::lock_guard lock(mutex_);  // while it starts there is none: a screen that asks does not wait for it
        service = service_;
    }
    if (service == nullptr) throw failed("the terrain pipeline is not running");
    return service->status();
}

std::optional<sbg_vram> Pipe::vram(int64_t now_ms) {
    return vram_.latest(now_ms, [&]() -> std::optional<std::string> {
        try {
            return status();
        } catch (const Error&) {
            return std::nullopt;
        }
    });
}

void Pipe::request(const TileRequest& r) {
    if (r.priority < SBG_PRIORITY_RELIEF) last_urgent_ = nanos();
    try {
        std::shared_ptr<Service> service;
        {
            const std::unique_lock lock = settled();
            if (!wanted_ || service_ == nullptr) throw failed("the terrain pipeline is not running");
            service = service_;
        }
        service->submit(r);
    } catch (const TileError& e) {
        r.ask->refuse(e);
    }
}

TileFetch Pipe::fetch(int32_t world) {
    return [this, world](const std::shared_ptr<TileAsk>& ask, int64_t seed, int32_t x, int32_t z, int32_t lod, int32_t priority) {
        request({seed, x, z, lod, priority, world, ask});
    };
}

int64_t Pipe::wait_more(int64_t quiet_ms, int64_t waited_ms, int64_t most_ms) const {
    if (waited_ms >= most_ms || nanos() - last_urgent_ >= quiet_ms * 1'000'000) return 0;
    return std::max<int64_t>(10, std::min<int64_t>(250, quiet_ms / 4));
}

}  // namespace stonebreak::terrain
