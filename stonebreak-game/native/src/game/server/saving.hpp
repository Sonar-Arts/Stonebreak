// When a level is written down, and on which threads: everything on demand, every so often by itself, the players one by one, and all of it at the end.
#pragma once

#include "game/saves/records.hpp"
#include "game/saves/world_files.hpp"

#include <filesystem>
#include <functional>
#include <future>
#include <memory>
#include <optional>
#include <string>

namespace stonebreak::server {

// Work for the thread that ticks: from any thread. Runs at once when that thread asks, or when it has ended.
using OnTick = std::function<void(std::function<void()>)>;

class Saving {
public:
    virtual ~Saving() = default;

    virtual void set_owner(OnTick owner) = 0;
    // Who plays on the machine itself: kept beside the world. Asked on the ticking thread; nothing: not this time.
    virtual void set_host(std::function<std::optional<saves::PlayerRecord>()> host) = 0;

    virtual std::shared_future<void> save_all() = 0;
    virtual void flush(const std::string& why) = 0;  // waits for it
    virtual void start_auto() = 0;
    virtual void suspend() = 0;
    virtual void resume() = 0;

    // Everybody else, by name. What is read comes after what was being written for that name. The future of a save throws when it failed.
    virtual std::shared_future<void> save_player(const std::string& name, std::string json) = 0;
    virtual std::future<std::optional<std::string>> load_player(const std::string& name) = 0;  // throws when it is there and cannot be read
    virtual std::future<std::filesystem::path> set_player_aside(const std::string& name) = 0;

    // Once it is over: why the save at the end did not reach the disk. Nothing: it did.
    virtual const std::optional<std::string>& failed_last() const = 0;
};

}  // namespace stonebreak::server
