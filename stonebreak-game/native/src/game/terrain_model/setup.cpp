#include "game/terrain_model/setup.hpp"

#include "game/java.hpp"
#include "game/terrain_model/digest.hpp"
#include "game/terrain_model/text.hpp"

#include <algorithm>
#include <cstdio>
#include <ctime>

using namespace std::chrono_literals;

namespace stonebreak::terrain {

namespace {

// A step that cannot be done; its text is for the player.
class StepFailure : public Error {
public:
    StepFailure(int32_t which, const std::string& why) : Error(why), step(which) {}
    const int32_t step;
};

constexpr const char* kOutcomes[] = {"NOT_STARTED", "RUNNING", "READY", "UNAVAILABLE", "FAILED"};

std::string local_time() {
    const auto now = std::chrono::system_clock::now();
    const std::time_t seconds = std::chrono::system_clock::to_time_t(now);
    std::tm local{};
#if defined(_WIN32)
    localtime_s(&local, &seconds);
#else
    localtime_r(&seconds, &local);
#endif
    char text[64], micros[16];
    std::strftime(text, sizeof text, "%Y-%m-%dT%H:%M:%S", &local);
    std::snprintf(micros, sizeof micros, ".%06d", static_cast<int>(std::chrono::duration_cast<std::chrono::microseconds>(now.time_since_epoch()).count() % 1'000'000));
    return std::string(text) + micros;
}

}  // namespace

// ---- Fingerprint ---------------------------------------------------------------------------------------------------------------------------------

Fingerprint Fingerprint::of(const std::map<std::string, std::optional<files::Path>>& all, const std::map<std::string, std::string>& facts, const properties::Map& stamp) {
    Fingerprint f;
    f.parts = facts;
    for (const auto& [role, file] : all) {
        if (!file || !files::is_file(*file)) {
            f.parts[role] = "missing";
            continue;
        }
        const files::Path p = files::normal(*file);
        const std::string id = files::text(p) + "|" + std::to_string(files::size(p)) + "|" + std::to_string(files::modified_ms(p)) + "|";
        const auto noted = stamp.find("file." + role);
        const std::string sha = noted != stamp.end() && noted->second.starts_with(id) ? noted->second.substr(id.size()) : sha256_of_file(p);
        f.parts[role] = sha;
        f.records[role] = id + sha;
    }
    std::string text;
    for (const auto& [role, part] : f.parts) text += role + "=" + part + "\n";
    f.value = sha256(text);
    return f;
}

std::string Fingerprint::changed_from(const properties::Map& stamp) const {
    std::string out;
    for (const auto& [role, part] : parts) {
        const auto was = stamp.find("part." + role);
        if (was == stamp.end() || was->second != part) out += (out.empty() ? "" : ", ") + role;
    }
    return !out.empty() ? out : stamp.empty() ? "no earlier setup" : "nothing (forced)";
}

properties::Map Fingerprint::read(const files::Path& stamp) {
    const std::optional<std::string> text = files::read(stamp);
    return text ? properties::parse(*text) : properties::Map();
}

void Fingerprint::write(const files::Path& stamp) const {
    properties::Map map = {{"fingerprint", value}};
    for (const auto& [role, part] : parts) map["part." + role] = part;
    for (const auto& [role, record] : records) map["file." + role] = record;
    try {
        files::make_folders(stamp.parent_path());
        files::write(stamp, properties::format(map, std::string(MODEL_NAME) + " setup (written by the game; delete to redo it)"));
    } catch (const Error& e) {
        log::warn(std::string("could not write the setup stamp; setup will run again next launch: ") + e.what());
    }
}

// ---- What others see -----------------------------------------------------------------------------------------------------------------------------

const char* Setup::title(int32_t step) {
    constexpr const char* titles[SBG_STEPS] = {"Checking graphics card", "Getting the CUDA compiler", "Checking the model files", "Checking the model on the GPU",
                                               "Compiling GPU kernels"};
    return step >= 0 && step < SBG_STEPS ? titles[step] : nullptr;
}

Setup::~Setup() {
    if (thread_.joinable()) thread_.join();
}

void Setup::start() {
    const bool off = machine_.is("stonebreak.modelSetup", "off");
    {
        std::unique_lock lock(mutex_);
        if (outcome_ != SBG_SETUP_NOT_STARTED) return;
        if (!off) {
            launch(lock);
            return;
        }
    }
    log::info("Model setup disabled (-Dstonebreak.modelSetup=off)");
}

void Setup::retry() {
    const files::Path marker = this->marker();
    std::unique_lock lock(mutex_);
    if (outcome_ == SBG_SETUP_RUNNING) return;
    std::error_code ignored;
    std::filesystem::remove(marker, ignored);
    reset();
    launch(lock);
}

void Setup::launch(std::unique_lock<std::mutex>&) {
    outcome_ = SBG_SETUP_RUNNING;
    began_ = std::chrono::steady_clock::now();
    ended_.reset();
    if (thread_.joinable()) thread_.join();  // that of a setup that is over, which takes no lock any more
    thread_ = std::thread([this] { run(); });
}

void Setup::reset() {
    steps_ = {};
    activity_.clear();
    message_.reset();
}

Setup::Snapshot Setup::snapshot() const {
    const std::lock_guard lock(mutex_);
    int64_t ms = 0;
    if (began_) ms = std::chrono::duration_cast<std::chrono::milliseconds>(ended_.value_or(std::chrono::steady_clock::now()) - *began_).count();
    return {outcome_, work_needed_, ms, activity_, message_, steps_};
}

// While it works and when it failed; that there is no model here only the first time; and for a moment after it had something to do.
bool Setup::shows() const {
    const std::lock_guard lock(mutex_);
    switch (outcome_) {
        case SBG_SETUP_RUNNING: case SBG_SETUP_FAILED: return true;
        case SBG_SETUP_UNAVAILABLE: return !known_unavailable_;
        case SBG_SETUP_READY: return work_needed_;
        default: return false;
    }
}

void Setup::wait(const Progress& progress) {
    std::unique_lock lock(mutex_);
    double say = 0.0;
    while (outcome_ == SBG_SETUP_RUNNING) {
        lock.unlock();
        if (!progress(say)) throw failed(std::string("interrupted while ") + MODEL_NAME + " was being set up");
        say = -1.0;
        lock.lock();
        changed_.wait_for(lock, 500ms, [&] { return outcome_ != SBG_SETUP_RUNNING; });
    }
    const int32_t outcome = outcome_;
    const std::string why = message_.value_or("null");
    lock.unlock();
    if (outcome == SBG_SETUP_UNAVAILABLE) throw failed(std::string(MODEL_NAME) + " is unavailable: " + why);
    if (outcome == SBG_SETUP_FAILED) {
        throw failed(std::string(MODEL_NAME) + " setup failed: " + why + " (see " + files::text(places_.logs() / "setup.log") +
                     "; retry from the setup screen or restart the game)");
    }
}

void Setup::set(int32_t step, int32_t status, const std::string& detail, double fraction) {
    const std::lock_guard lock(mutex_);
    steps_[static_cast<size_t>(step)] = {status, detail, fraction};
}

void Setup::activity(const std::string& text) {
    const std::lock_guard lock(mutex_);
    activity_ = text;
}

void Setup::finish(int32_t outcome, const std::optional<std::string>& why) {
    log::info(std::string("Model setup: ") + kOutcomes[outcome] + (why ? " (" + *why + ")" : ""));
    const std::lock_guard lock(mutex_);
    outcome_ = outcome;
    message_ = why;
    ended_ = std::chrono::steady_clock::now();
    changed_.notify_all();
}

// ---- The steps -----------------------------------------------------------------------------------------------------------------------------------

void Setup::run() {
    std::ofstream log;
    try {
        const files::Path file = places_.logs() / "setup.log";
        files::make_folders(file.parent_path());
        log.open(file, std::ios::binary | std::ios::app);
        if (!log) throw Error(files::text(file) + ": cannot be written");
    } catch (const std::exception& e) {
        log::error(std::string("model setup: ") + e.what());  // and it stays "running", as it always did
        return;
    }
    log << "=== " << MODEL_NAME << " setup, " << local_time() << " ===\n";
    try {
        steps(log);
    } catch (const StepFailure& e) {
        log << "FAILED: " << e.what() << "\n";
        log.flush();
        set(e.step, SBG_STEP_FAILED, e.what());
        finish(SBG_SETUP_FAILED, e.what());
    } catch (const std::exception& e) {
        log::warn(std::string("model setup crashed: ") + e.what());
        log << e.what() << "\n";
        log.flush();
        int32_t step = SBG_STEP_GPU;
        {
            const std::lock_guard lock(mutex_);
            for (int32_t i = SBG_STEPS; i-- > 0;) {
                if (steps_[static_cast<size_t>(i)].status == SBG_STEP_RUNNING) step = i;
            }
        }
        set(step, SBG_STEP_FAILED, e.what());
        finish(SBG_SETUP_FAILED, e.what());
    }
}

void Setup::steps(std::ofstream& log) {
    const bool force = machine_.is("stonebreak.modelSetup.force", "true");
    const bool known = files::exists(marker());
    {
        const std::lock_guard lock(mutex_);
        known_unavailable_ = known;
    }
    const auto needed = [&](bool work) {
        const std::lock_guard lock(mutex_);
        work_needed_ = work;
    };
    // Before looking whether anything has changed: a model that is installed cannot be used on a machine that is too small either.
    const Verdict& machine = machine_.verdict();
    if (!machine.enough) {
        log << "system: " << machine.specs.text() << "\n";
        needed(false);
        unavailable("Below system requirements", disabled_text(machine));
        return;
    }
    const std::optional<std::vector<std::string>> cards = this->cards(log);
    if (!cards) {
        needed(true);
        unavailable("No NVIDIA GPU found", "no NVIDIA graphics card found (the terrain model needs one); standard terrain still works");
        return;
    }

    const properties::Map was = Fingerprint::read(stamp());
    const std::optional<files::Path> here = nvrtc_.installed();
    std::optional<Fingerprint> now;
    if (here) now = fingerprint(*here, *cards, was);
    const auto noted = was.find("fingerprint");
    const bool same = !force && now && files::is_folder(places_.kernels()) && noted != was.end() && noted->second == now->value;
    needed(!same);
    if (same) {
        for (int32_t step = 0; step < SBG_STEPS; step++) set(step, SBG_STEP_SKIPPED, "up to date");
        finish(SBG_SETUP_READY, std::nullopt);
        return;
    }
    log << (now ? "changed since the last setup: " + now->changed_from(was) : std::string("no CUDA compiler yet")) << "\n";

    std::string names;
    for (const std::string& c : *cards) names += (names.empty() ? "" : ", ") + c;
    set(SBG_STEP_GPU, SBG_STEP_DONE, cards->size() == 1 ? names : std::to_string(cards->size()) + " GPUs: " + names);

    const auto described = [&](const files::Path& library) {
        return files::inside(library, places_.tools()) ? std::string("NVRTC ") + NVRTC_VERSION : "NVRTC (" + files::text(library) + ")";
    };
    files::Path nvrtc;
    if (here) {
        nvrtc = *here;
        set(SBG_STEP_NVRTC, SBG_STEP_SKIPPED, described(nvrtc));
    } else {
        set(SBG_STEP_NVRTC, SBG_STEP_RUNNING, "First time: downloads about 90 MB");
        try {
            nvrtc = nvrtc_.locate([&](const std::string& line) { log << line << "\n"; },
                                  [&](const std::string& text, double fraction) {
                                      const std::lock_guard lock(mutex_);
                                      steps_[SBG_STEP_NVRTC].detail = text;
                                      steps_[SBG_STEP_NVRTC].fraction = fraction;
                                      activity_ = text;
                                  });
        } catch (const TileError& e) {
            throw StepFailure(SBG_STEP_NVRTC, e.what());
        }
        set(SBG_STEP_NVRTC, SBG_STEP_DONE, described(nvrtc));
    }

    set(SBG_STEP_MODEL, SBG_STEP_RUNNING, "");
    const std::string model = models_.default_path();  // that of new worlds; another one is made ready when a world needs it
    if (const auto why = models_.problem(model)) throw StepFailure(SBG_STEP_MODEL, *why);
    set(SBG_STEP_MODEL, SBG_STEP_DONE, model);

    warm_up(log);
    fingerprint(nvrtc, *cards, was).write(stamp());
    log.flush();
    finish(SBG_SETUP_READY, std::nullopt);
}

void Setup::warm_up(std::ofstream& log) {
    using Clock = std::chrono::steady_clock;
    const auto seconds = [](Clock::time_point from) { return std::chrono::duration<double>(Clock::now() - from).count(); };
    set(SBG_STEP_VERIFY, SBG_STEP_RUNNING, "");
    activity("Loading the model");
    const auto began = Clock::now();
    Launcher::Opened opened;
    try {
        opened = launcher_.open();
    } catch (const TileError& e) {
        throw StepFailure(SBG_STEP_VERIFY, e.what());
    }
    const double open = seconds(began);
    log << "opened: " << opened.maker->info() << "\n";
    set(SBG_STEP_VERIFY, SBG_STEP_DONE, "cuda:" + std::to_string(opened.device));
    set(SBG_STEP_KERNELS, SBG_STEP_RUNNING, "");
    activity("Compiling GPU kernels");
    const auto then = Clock::now();
    try {
        opened.maker->set_lanes(1);  // one is enough to compile
        opened.maker->warm_up();
    } catch (const Error& e) {
        throw StepFailure(SBG_STEP_KERNELS, e.what());
    }
    const std::string took = fixed(seconds(then), 1);
    log << "warm-up " << took << " s (open " << fixed(open, 1) << " s)\n";
    set(SBG_STEP_KERNELS, SBG_STEP_DONE, "ready in " + took + " s");
}

void Setup::unavailable(const std::string& detail, const std::string& why) {
    set(SBG_STEP_GPU, SBG_STEP_FAILED, detail);
    for (int32_t step = SBG_STEP_GPU + 1; step < SBG_STEPS; step++) set(step, SBG_STEP_SKIPPED, "");
    try {
        files::write(marker(), why + "\n");
    } catch (const Error&) {
        // then the screen is shown at the next start too
    }
    finish(SBG_SETUP_UNAVAILABLE, why);
}

// "name (sm 8.9)" of every card, or nothing without a working nvidia-smi.
std::optional<std::vector<std::string>> Setup::cards(std::ofstream& log) const {
    if (machine_.is("stonebreak.modelSetup.skipGpuCheck", "true")) return std::vector<std::string>{"not checked"};
    std::string why;
    const auto lines = machine_.run({"nvidia-smi", "--query-gpu=name,compute_cap", "--format=csv,noheader"}, 10, why);
    if (!why.empty()) log << "nvidia-smi: " << why << "\n";
    if (!lines || lines->empty()) return std::nullopt;
    std::vector<std::string> out;
    for (const std::string& line : *lines) {
        const size_t comma = line.rfind(',');
        const std::string_view s = line;
        out.push_back(comma == std::string::npos ? std::string(java::strip(s))
                                                 : std::string(java::strip(s.substr(0, comma))) + " (sm " + std::string(java::strip(s.substr(comma + 1))) + ")");
    }
    return out;
}

Fingerprint Setup::fingerprint(const files::Path& nvrtc, const std::vector<std::string>& cards, const properties::Map& stamp) const {
    std::string gpus, device = "unknown";
    for (const std::string& c : cards) gpus += (gpus.empty() ? "" : ";") + c;
    try {
        device = "cuda:" + std::to_string(launcher_.device());
    } catch (const Error&) {
        // the world's start says what is wrong with it
    }
    return Fingerprint::of({{"terrain_lib", machine_.terrain_library()}, {"engine_lib", machine_.engine()}, {"nvrtc", nvrtc}, {"export_manifest", launcher_.exported() / "manifest.json"}},
                           {{"gpus", gpus}, {"device", device}}, stamp);
}

}  // namespace stonebreak::terrain
