// What a player may do how often, and how far he may move between two reports. Times are nanoseconds of the clock of play, given by the caller.
#pragma once

#include <cstdint>

namespace stonebreak::server {

// So many at once, filled again all the time. It begins full.
class TokenBucket {
public:
    TokenBucket(double capacity, double per_second) : capacity_(capacity), per_nano_(per_second / 1'000'000'000.0), tokens_(capacity) {}

    bool try_take(double amount, int64_t now);  // all of it or nothing
    bool try_take(int64_t now) { return try_take(1.0, now); }
    double available(int64_t now);
    void fill(int64_t now);

private:
    double capacity_, per_nano_, tokens_;
    int64_t last_ = 0;
    bool started_ = false;
};

// Across the ground and upward each spend a distance that fills again faster than anybody can move honestly: a sprint, a launch, a step through the
// shadows all fit in what may be used at once. Falling is never refused. The host, and everybody while cheats are on, is not asked.
class MovementGuard {
public:
    static constexpr double SPEED_BLOCKS_PER_SECOND = 40.0;
    static constexpr double BURST_BLOCKS = 32.0;
    static constexpr double CLIMB_BLOCKS_PER_SECOND = 80.0;
    static constexpr double CLIMB_BURST_BLOCKS = 64.0;
    static constexpr float FIRST_REPORT_SLACK = 64.0f;  // from where he was saved, along the ground
    static constexpr int64_t CORRECTION_INTERVAL_NANOS = 500'000'000;

    // A move that is refused costs nothing.
    bool allow_move(double from_x, double from_y, double from_z, double to_x, double to_y, double to_z, int64_t now);
    // Whether he is to be told now: reports that were on the way do not each need an answer.
    bool should_correct(int64_t now);
    void reset(int64_t now);  // the server moved him
    int32_t refusals() const { return refusals_; }

    static double horizontal_distance(double from_x, double from_z, double to_x, double to_z);

private:
    TokenBucket budget_{BURST_BLOCKS, SPEED_BLOCKS_PER_SECOND};
    TokenBucket climb_{CLIMB_BURST_BLOCKS, CLIMB_BLOCKS_PER_SECOND};
    int64_t last_correction_ = 0;
    bool corrected_ = false;
    int32_t refusals_ = 0;
};

}  // namespace stonebreak::server
