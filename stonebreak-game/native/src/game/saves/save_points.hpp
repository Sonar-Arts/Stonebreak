// When an open world is saved, and which parts of it. Whoever has the threads asks.
#pragma once

#include <cstdint>
#include <mutex>

namespace stonebreak::saves {

class SavePoints {
public:
    explicit SavePoints(int64_t now) : counted_(now) {}

    // The parts of those that are there that this save writes; 0 for none. Throws Error when everything is asked for and there is no world.
    int32_t begin(int32_t kind, int32_t there);
    void auto_end();
    bool auto_runs() const;

    int64_t played(int64_t now);

    void suspend();
    void resume(int64_t now);
    bool suspended() const;
    bool close();  // true the first time
    bool closed() const;

private:
    mutable std::mutex mutex_;
    int64_t counted_;  // up to when the time played is in the record
    bool suspended_ = false;
    bool closed_ = false;
    bool auto_runs_ = false;
};

}  // namespace stonebreak::saves
