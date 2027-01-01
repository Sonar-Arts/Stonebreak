#include "game/terrain_model/tile_cache.hpp"

#include "game/java_math.hpp"

#include <algorithm>
#include <bit>

namespace stonebreak::terrain {

namespace {

struct Deferral {
    int32_t priority;
    std::shared_ptr<Gate> until;
};
thread_local std::vector<Deferral> deferrals;

}  // namespace

Deferred::Deferred(int32_t priority, std::shared_ptr<Gate> until) { begin(priority, std::move(until)); }
Deferred::~Deferred() { end(); }
void Deferred::begin(int32_t priority, std::shared_ptr<Gate> until) { deferrals.push_back({priority, std::move(until)}); }
void Deferred::end() {
    if (!deferrals.empty()) deferrals.pop_back();
}

int32_t lod_priority(int64_t blocks) {
    return static_cast<int32_t>(std::min<int64_t>(SBG_PRIORITY_LOD_MAX, SBG_PRIORITY_LOD + std::max<int64_t>(0, blocks) / SBG_LOD_PRIORITY_BLOCKS));
}

TileCache::TileCache(TileFetch fetch, int64_t seed, int32_t lod, int32_t priority, int32_t size, int32_t keep)
    : fetch_(std::move(fetch)), seed_(seed), lod_(lod), priority_(priority), size_(size), keep_(keep) {
    if (lod < 1 || std::popcount(static_cast<uint32_t>(lod)) != 1) throw Error("lod must be a power of two, got " + std::to_string(lod));
    if (size < 1) throw Error("a tile needs a size");
}

TileRef TileCache::tile(int32_t x, int32_t z) { return ask(x, z)->wait(deferrals.empty() ? nullptr : deferrals.back().until.get()); }

std::shared_ptr<TileAsk> TileCache::ask(int32_t x, int32_t z) {
    const int32_t want = deferrals.empty() ? priority_ : std::max(priority_, deferrals.back().priority);
    const Key key{static_cast<int32_t>(java::long_div(x, size_)), static_cast<int32_t>(java::long_div(z, size_))};
    std::shared_ptr<TileAsk> ask;
    bool closed = false, fetch = false, again = false;
    {
        const std::lock_guard lock(mutex_);
        closed = closed_;
        if (const auto there = tiles_.find(key); there != tiles_.end()) {
            ask = there->second.ask;
            again = want < there->second.priority && !ask->done();
            if (again) there->second.priority = want;
        } else {
            ask = std::make_shared<TileAsk>();
            if (!closed) {
                if (const auto ghost = where_dropped_.find(key); most_ > 0 && ghost != where_dropped_.end()) {
                    dropped_.erase(ghost->second);
                    where_dropped_.erase(ghost);
                    if (keep_ < most_) keep_ = std::min(most_, keep_ + GROW_STEP);
                }
                tiles_.emplace(key, Pending{ask, want});
                fetch = true;
            }
        }
    }
    if (closed) {
        const auto refused = std::make_shared<TileAsk>();
        refused->refuse(cancelled("tile cache is closed"));
        return refused;
    }
    if (fetch) fetch_(ask, seed_, key.x, key.z, lod_, want);
    if (again) {
        // A request of its own, which the pipeline puts together with the one it has and moves forward. The first answer is everybody's.
        const auto urgent = std::make_shared<TileAsk>();
        urgent->then([ask](const TileAsk& u) {
            if (!u.failure()) ask->answer(u.tile());
        });
        fetch_(urgent, seed_, key.x, key.z, lod_, want);
    }
    ask->then([self = shared_from_this(), key](const TileAsk& a) { self->answered(key, a); });
    {
        const std::lock_guard lock(mutex_);
        closed = closed_;
    }
    if (closed) withdraw();  // meanwhile: nobody will want it
    return ask;
}

void TileCache::answered(Key key, const TileAsk& ask) {
    if (!ask.failure()) {
        touch(key);
        return;
    }
    const std::lock_guard lock(mutex_);
    if (const auto there = tiles_.find(key); there != tiles_.end() && there->second.ask.get() == &ask) tiles_.erase(there);
}

void TileCache::touch(Key key) {
    const std::lock_guard lock(mutex_);
    if (const auto at = where_used_.find(key); at != where_used_.end()) {
        used_.splice(used_.end(), used_, at->second);
    } else {
        where_used_.emplace(key, used_.insert(used_.end(), key));
    }
    const auto most = static_cast<size_t>(std::max(keep_, 0));
    while (used_.size() > most && used_.front() != key) {  // more than one when it has just been made smaller
        const Key old = used_.front();
        where_used_.erase(old);
        used_.pop_front();
        tiles_.erase(old);
        if (most_ > 0 && !where_dropped_.contains(old)) where_dropped_.emplace(old, dropped_.insert(dropped_.end(), old));
    }
    while (dropped_.size() > 2 * most) {
        where_dropped_.erase(dropped_.front());
        dropped_.pop_front();
    }
}

void TileCache::withdraw() {
    std::unordered_map<Key, Pending, Hash> all;
    {
        const std::lock_guard lock(mutex_);
        all.swap(tiles_);
    }
    for (const auto& [key, pending] : all) pending.ask->refuse(cancelled("tile cache closed"));
}

void TileCache::close() {
    {
        const std::lock_guard lock(mutex_);
        closed_ = true;
    }
    withdraw();
}

void TileCache::keep(int32_t tiles) {
    const std::lock_guard lock(mutex_);
    keep_ = std::max(1, tiles);
}

void TileCache::grow(int32_t most) {
    const std::lock_guard lock(mutex_);
    most_ = std::max(0, most);
    if (most_ == 0) {
        dropped_.clear();
        where_dropped_.clear();
    }
}

int32_t TileCache::kept() const {
    const std::lock_guard lock(mutex_);
    return keep_;
}

}  // namespace stonebreak::terrain
