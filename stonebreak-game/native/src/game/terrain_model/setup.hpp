// Gets the terrain model ready while the game starts, so that the first world does not wait for a download or a compiler: the card, the CUDA
// compiler, the model's files, then the model is opened once and its kernels are compiled, and it is closed again.
//
// It does that only when something has changed since the last time, by what is in the files and not by their times or places: the stamp beside
// the compiled kernels has a fingerprint of them. Whoever deletes the kernels makes it start over.
#pragma once

#include "game/terrain_model/launcher.hpp"
#include "game/terrain_model/properties.hpp"

#include <array>
#include <condition_variable>
#include <fstream>
#include <thread>

namespace stonebreak::terrain {

struct Fingerprint {
    std::string value;
    std::map<std::string, std::string> parts;    // what it was made of: role -> SHA-256 or text
    std::map<std::string, std::string> records;  // role -> path|size|time|SHA-256, so that the next start need not read the files again

    // Files that are none or not there count as "missing". Throws Error.
    static Fingerprint of(const std::map<std::string, std::optional<files::Path>>& files, const std::map<std::string, std::string>& facts, const properties::Map& stamp);
    std::string changed_from(const properties::Map& stamp) const;  // for the log
    static properties::Map read(const files::Path& stamp);
    void write(const files::Path& stamp) const;
};

// Throws Error when `progress` says that nobody waits any longer.
using Progress = std::function<bool(double fraction)>;

class Setup {
public:
    Setup(const Machine& machine, const Places& places, const Models& models, const Nvrtc& nvrtc, const Launcher& launcher)
        : machine_(machine), places_(places), models_(models), nvrtc_(nvrtc), launcher_(launcher) {}
    ~Setup();

    void start();
    void retry();
    void wait(const Progress& progress);  // throws TileError when the model cannot be used. At once when it was never started
    bool shows() const;

    struct Step {
        int32_t status = SBG_STEP_PENDING;
        std::string detail;
        double fraction = -1;
    };
    struct Snapshot {
        int32_t outcome;
        bool work_needed;
        int64_t elapsed_ms;
        std::string activity;
        std::optional<std::string> message;
        std::array<Step, SBG_STEPS> steps;
    };
    Snapshot snapshot() const;
    static const char* title(int32_t step);

private:
    void launch(std::unique_lock<std::mutex>& lock);
    void reset();
    void run();
    void steps(std::ofstream& log);
    void warm_up(std::ofstream& log);
    std::optional<std::vector<std::string>> cards(std::ofstream& log) const;
    Fingerprint fingerprint(const files::Path& nvrtc, const std::vector<std::string>& cards, const properties::Map& stamp) const;
    void set(int32_t step, int32_t status, const std::string& detail, double fraction = -1);
    void activity(const std::string& text);
    void unavailable(const std::string& detail, const std::string& why);
    void finish(int32_t outcome, const std::optional<std::string>& why);
    files::Path marker() const { return places_.project() / ".setup-unavailable"; }
    files::Path stamp() const { return places_.kernels() / ".stonebreak-setup"; }

    const Machine& machine_;
    const Places& places_;
    const Models& models_;
    const Nvrtc& nvrtc_;
    const Launcher& launcher_;

    mutable std::mutex mutex_;
    std::condition_variable changed_;
    std::thread thread_;
    std::array<Step, SBG_STEPS> steps_;
    int32_t outcome_ = SBG_SETUP_NOT_STARTED;
    std::string activity_;
    std::optional<std::string> message_;
    bool work_needed_ = false;
    bool known_unavailable_ = false;  // it was said at an earlier start already
    std::optional<std::chrono::steady_clock::time_point> began_, ended_;
};

}  // namespace stonebreak::terrain
