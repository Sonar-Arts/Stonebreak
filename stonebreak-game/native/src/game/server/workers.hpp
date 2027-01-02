// A few threads for what waits for the disk. What is asked for in one lane is done in that order, one after the other; lanes do not wait for each other.
#pragma once

#include <condition_variable>
#include <deque>
#include <functional>
#include <map>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

namespace stonebreak::server {

class Workers {
public:
    explicit Workers(int32_t threads);
    ~Workers() { finish(); }
    Workers(const Workers&) = delete;
    Workers& operator=(const Workers&) = delete;

    // False once they have finished: then nobody does it. What it throws is logged and lost.
    bool run(const std::string& lane, std::function<void()> what);
    void finish();  // everything that was asked for is done, and nothing more is taken

private:
    void work();

    std::mutex mutex_;
    std::condition_variable something_;
    std::map<std::string, std::deque<std::function<void()>>> lanes_;  // those with something in them; the first of each may be under way
    std::deque<std::string> ready_;                                   // whose first nobody does yet
    bool ends_ = false;
    std::vector<std::thread> threads_;
};

}  // namespace stonebreak::server
