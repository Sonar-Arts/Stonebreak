#include "game/server/workers.hpp"

#include "game/error.hpp"

#include <exception>
#include <utility>

namespace stonebreak::server {

Workers::Workers(int32_t threads) {
    for (int32_t i = 0; i < threads; ++i) threads_.emplace_back([this] { work(); });
}

bool Workers::run(const std::string& lane, std::function<void()> what) {
    {
        const std::lock_guard lock(mutex_);
        if (ends_) return false;
        auto& all = lanes_[lane];
        all.push_back(std::move(what));
        if (all.size() == 1) ready_.push_back(lane);
    }
    something_.notify_one();
    return true;
}

void Workers::finish() {
    {
        const std::lock_guard lock(mutex_);
        ends_ = true;
    }
    something_.notify_all();
    for (std::thread& t : threads_) t.join();
    threads_.clear();
}

void Workers::work() {
    std::unique_lock lock(mutex_);
    for (;;) {
        something_.wait(lock, [&] { return ends_ || !ready_.empty(); });
        if (ready_.empty()) return;
        const std::string lane = std::move(ready_.front());
        ready_.pop_front();
        {
            const std::function<void()> what = std::move(lanes_[lane].front());
            lock.unlock();
            try {
                what();
            } catch (const std::exception& e) {
                log::error(std::string("[SAVE] ") + lane + ": " + e.what());
            }
        }
        lock.lock();
        auto& all = lanes_[lane];
        all.pop_front();
        if (all.empty()) {
            lanes_.erase(lane);
        } else {
            ready_.push_back(lane);
            something_.notify_one();
        }
    }
}

}  // namespace stonebreak::server
