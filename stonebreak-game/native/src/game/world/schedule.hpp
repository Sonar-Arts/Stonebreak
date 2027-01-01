// Cells that wait for their turn: the one that is due first goes first, and of equals the one that came first.
#pragma once

#include "game/world/positions.hpp"

#include <atomic>
#include <cstdint>
#include <optional>
#include <set>
#include <unordered_map>

namespace stonebreak {

class Schedule {
public:
    // A cell that waits already keeps its turn, unless this one is earlier. Earlier turns stay in the queue until they come up and count for nothing.
    void add(const Pos& p, int64_t due) {
        const auto known = due_.find(p);
        if (known != due_.end() && known->second <= due) return;
        due_.insert_or_assign(p, due);
        queue_.insert({due, next_++, p});
        count_ = static_cast<int32_t>(due_.size());
    }

    // The next one that is due by `now`.
    std::optional<Pos> take(int64_t now) {
        while (!queue_.empty() && queue_.begin()->due <= now) {
            const Entry e = *queue_.begin();
            queue_.erase(queue_.begin());
            const auto known = due_.find(e.at);
            if (known == due_.end() || known->second != e.due) continue;
            due_.erase(known);
            count_ = static_cast<int32_t>(due_.size());
            return e.at;
        }
        return std::nullopt;
    }

    void forget(const CubePos& cube) {
        std::erase_if(queue_, [&](const Entry& e) { return e.at.cube() == cube; });
        std::erase_if(due_, [&](const auto& e) { return e.first.cube() == cube; });
        count_ = static_cast<int32_t>(due_.size());
    }

    int32_t size() const { return count_; }  // from any thread

private:
    struct Entry {
        int64_t due;
        int64_t number;
        Pos at;
        bool operator<(const Entry& o) const { return due != o.due ? due < o.due : number < o.number; }
    };
    std::set<Entry> queue_;
    std::unordered_map<Pos, int64_t, PositionHash> due_;
    int64_t next_ = 0;
    std::atomic<int32_t> count_ = 0;
};

// Cubes that are looked through once after they came, as many in a tick as its time allows, but one at least.
class CubeScans {
public:
    void add(const CubePos& c) {
        if (seen_.has(c)) return;
        seen_.put(c, {});
        waiting_.put(c, {});
    }
    void forget(const CubePos& c) {
        seen_.erase(c);
        waiting_.erase(c);
    }
    template <class Clock, class Scan>
    void run(int64_t budget, const Clock& nanos, const Scan& scan) {
        if (waiting_.empty()) return;
        const int64_t until = nanos() + budget;
        while (!waiting_.empty()) {
            scan(waiting_.take_first().first);
            if (nanos() >= until) break;
        }
    }

private:
    LinkedSet<CubePos> seen_;
    LinkedSet<CubePos> waiting_;
};

}  // namespace stonebreak
