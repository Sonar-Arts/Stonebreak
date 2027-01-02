// A client's side of the land it is sent (stonebreak/client.h says what it does).
#pragma once

#include "game/block_state.hpp"
#include "game/world/positions.hpp"
#include "game/world/world.hpp"
#include "stonebreak/client.h"

#include <cstdint>
#include <deque>
#include <limits>
#include <mutex>
#include <optional>
#include <span>
#include <string>
#include <string_view>
#include <unordered_map>
#include <vector>

namespace stonebreak::client {

class Land {
public:
    static constexpr int64_t REQUEST_RETRY_NANOS = 4'000'000'000;  // asked again when it is still missing
    static constexpr int32_t MAX_OUTSTANDING = 4096;               // asked for and not there yet
    static constexpr int64_t INSTALL_WAIT_NANOS = 2'000'000'000;   // changes wait no longer for the world to say that it has their cube
    static constexpr int32_t AUDIT_PERIOD_TICKS = 200;
    static constexpr int32_t AUDIT_CUBES = 16;
    static constexpr int32_t RECORD_SCAN_PERIOD_TICKS = 5;
    static constexpr int32_t MAX_PROCESSED = 1 << 20;
    static constexpr double INSTALL_NANOS_PER_TICK = 7'000'000;    // of a tick of 50 ms
    static constexpr float MOST_PER_TICK = 4096, LEAST_PER_TICK = 1;

    struct State {
        uint16_t cell;
        std::string text;
    };
    // A change of blocks as the server told it.
    struct Change {
        enum Kind { block, state, blocks, snow, water };
        Kind kind = block;
        Pos at;                       // the block, or the lowest one of the section
        int32_t number = 0;           // the block; for a state, what it answers
        Text text;
        std::vector<int32_t> packed;  // of a section
    };

    explicit Land(const sbg_client_land_host& host) : host_(host) {}

    void bind(World* world);
    void reset();

    void accept_column(int64_t cx, int64_t cz, std::vector<uint8_t> bytes);
    void accept_cube(const CubePos& c, std::vector<uint8_t> bytes, std::vector<State> states);
    void accept_names(int32_t first, const std::vector<std::string_view>& names);
    void change(World* world, Change change);

    void heard(int32_t what, const CubePos& c);

    void pump(int64_t budget);
    void tick(cv_stream* stream, std::span<const sbg_viewer> viewers);
    int32_t audit(const World& world, int32_t most);

    bool pending(const CubePos& c) const { return queued_.contains(c) || awaiting_.has(c); }
    sbg_client_land_values values() const;

private:
    struct Work {  // what waits to be put into the world: a column's record (y is 0) or a cube
        bool column;
        CubePos at;
        std::vector<uint8_t> bytes;
        std::vector<State> states;
    };

    int64_t nanos() const;
    float per_tick() const;
    bool send(const sbg_client_land_packet& packet) const;
    void send(int32_t kind, std::span<const CubePos> cubes, std::span<const int32_t> hashes = {}) const;

    void mirror_names();
    void install_column(const Work& w);
    void install_cube(const Work& w);
    void run_waiting(const CubePos& c);
    void run_overdue();
    void apply(World& world, const Change& change) const;

    void request_predicted();
    void request_records();
    void request_missing(cv_stream* stream, std::span<const sbg_viewer> viewers);
    std::vector<CubePos> unknown_columns(std::span<const sbg_viewer> viewers) const;
    void acknowledge();

    sbg_client_land_host host_;
    World* world_ = nullptr;

    std::deque<Work> queue_;
    std::unordered_map<CubePos, int32_t, PositionHash> queued_;  // cubes in the queue, and how often: one may come again before it went in
    LinkedMap<CubePos, int64_t> awaiting_;                       // cubes in the voxel world that the world has not told of yet, and since when
    std::unordered_map<CubePos, std::vector<Change>, PositionHash> waiting_;

    std::unordered_map<CubePos, int64_t, PositionHash> requested_;  // when it was asked for
    LinkedMap<CubePos, int64_t> records_wanted_;  // columns whose cubes came without a record, and when that was asked for; 0: not yet
    std::vector<CubePos> unloaded_;
    std::mutex predicted_mutex_;
    std::vector<CubePos> predicted_;  // the world made them for a player who builds into the air: the server's are asked for

    std::vector<std::string> names_;  // the server's, from number 1 on
    bool names_changed_ = false;

    int32_t processed_ = 0;
    int64_t processed_bytes_ = 0;
    double install_nanos_ = 50'000;  // what a cube costs
    float told_rate_ = std::numeric_limits<float>::quiet_NaN();
    int32_t audit_ticks_ = 0;
    size_t audit_next_ = 0;
    int32_t scan_ticks_ = 0;
    int64_t installed_ = 0;
    int64_t records_recovered_ = 0;
};

}  // namespace stonebreak::client

struct sbg_client_land : stonebreak::client::Land {
    using Land::Land;
};
