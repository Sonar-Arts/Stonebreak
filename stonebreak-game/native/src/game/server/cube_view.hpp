// What one player's client has of the land: the cubes it asked for, those it holds and at which revision, and how much is on its way to it.
#pragma once

#include "game/world/positions.hpp"

#include <algorithm>
#include <cmath>
#include <cstdint>
#include <limits>
#include <optional>
#include <unordered_map>
#include <vector>

namespace stonebreak::server {

class PlayerCubeView {
public:
    // A cube the client holds: how new it is, and the tick it went out.
    struct Sent {
        int64_t revision;
        int32_t tick;
    };
    struct SentColumn {
        int32_t version;
        int32_t tick;
    };

    static constexpr size_t MAX_REQUESTED = 8192;  // more are left out; the client asks again

    // Cubes asked for, nearest first, and the tick each was asked for.
    LinkedMap<CubePos, int32_t> requested;
    // Only changed by mark_sent, forget and drop_sent, which count them by column as well. In the order they were sent.
    LinkedMap<CubePos, Sent> sent;
    std::unordered_map<CubePos, SentColumn, PositionHash> sent_columns;  // y is 0
    LinkedSet<CubePos> resend;          // to send again, the oldest first
    LinkedSet<CubePos> column_resend;   // held columns whose record is another one now

    // The held cubes as they were when the sweep over their revisions began, and how far it is.
    std::vector<CubePos> sweep;
    size_t sweep_index = 0;

    int32_t state_names_sent = 0;  // numbers 1 to this have been told

    // How long the first view took, for the log.
    struct Join {
        bool begun = false, complete = false, told = false;
        int64_t start_nanos = 0;
        int32_t cubes = 0;
        int32_t view_distance = 0;
        int64_t longest_tick = 0, longest_step = 0;
    } join;

    void queue_resend(const CubePos& c) { resend.put(c, {}); }
    std::optional<CubePos> poll_resend() {
        if (resend.empty()) return std::nullopt;
        return resend.take_first().first;
    }

    // One that is asked for already keeps its tick. False: there is no room.
    bool add_request(const CubePos& c, int32_t tick) {
        if (requested.has(c)) return true;
        if (requested.size() >= MAX_REQUESTED) return false;
        requested.put(c, tick);
        return true;
    }

    void forget(const CubePos& c) {
        drop_sent(c);
        requested.erase(c);
        resend.erase(c);
    }
    void mark_sent(const CubePos& c, int64_t revision, int32_t tick, int32_t bytes) {
        if (!sent.has(c)) held_in_column_[{c.x, 0, c.z}]++;
        sent.put(c, {revision, tick});
        requested.erase(c);
        quota_ -= 1;
        in_flight_cubes_++;
        in_flight_bytes_ += bytes;
        cubes_sent_++;
    }
    void drop_sent(const CubePos& c) {
        if (!sent.erase(c)) return;
        const auto held = held_in_column_.find({c.x, 0, c.z});
        if (held != held_in_column_.end() && --held->second == 0) held_in_column_.erase(held);
    }
    bool holds(const CubePos& c) const { return sent.has(c); }
    bool holds_in_column(int64_t cx, int64_t cz) const { return held_in_column_.contains({cx, 0, cz}); }

    // ---- How fast: cubes per tick as the client says, and a window of what it has not confirmed.
    float rate() const { return rate_; }  // NaN: it has not said yet
    float quota() const { return quota_; }
    void set_quota(float quota) { quota_ = quota; }
    int32_t in_flight_cubes() const { return in_flight_cubes_; }
    int64_t in_flight_bytes() const { return in_flight_bytes_; }
    int64_t cubes_sent_total() const { return cubes_sent_; }

    void on_ack(int32_t cubes, int32_t kib, float desired_per_tick) {
        in_flight_cubes_ = static_cast<int32_t>(std::max<int64_t>(0, int64_t{in_flight_cubes_} - cubes));
        in_flight_bytes_ = in_flight_cubes_ == 0 ? 0 : std::max<int64_t>(0, in_flight_bytes_ - int64_t{kib} * 1024);
        rate_ = desired_per_tick;
        ticks_since_ack_ = 0;
    }
    // Asked once a tick. True: for `limit` ticks nothing was confirmed, and the window is open again. A lost ack must not stop the land for good.
    bool ack_overdue(int32_t limit) {
        if (in_flight_cubes_ == 0) {
            ticks_since_ack_ = 0;
            return false;
        }
        if (++ticks_since_ack_ < limit) return false;
        in_flight_cubes_ = 0;
        in_flight_bytes_ = 0;
        ticks_since_ack_ = 0;
        return true;
    }

private:
    std::unordered_map<CubePos, int32_t, PositionHash> held_in_column_;
    float rate_ = std::numeric_limits<float>::quiet_NaN();
    float quota_ = 0;
    int32_t in_flight_cubes_ = 0;
    int64_t in_flight_bytes_ = 0;
    int32_t ticks_since_ack_ = 0;
    int64_t cubes_sent_ = 0;
};

}  // namespace stonebreak::server
