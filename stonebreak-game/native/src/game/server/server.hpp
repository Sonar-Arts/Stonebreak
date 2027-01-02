// A server: one world, whoever is connected to it, and 20 ticks a second.
//
// start() takes a level that is open. Then tick() is called all the time, more often than there are ticks: it takes what came in, does the ticks that are
// due, and sends what came of them. In the end finish(), which writes everything down and closes the world.
//
// Connections from inside this process are the host's own: he owns the world, so nothing is refused him that is only for the host, and player.json is his.
//
// THREADS. All of it is for one thread, but for execute_on_tick, tcp_port and wants_to_stop.
#pragma once

#include "game/server/context.hpp"
#include "game/server/level.hpp"

#include "mason/host/fixed_step.hpp"
#include "mason/host/net.hpp"

#include <array>
#include <atomic>
#include <cstdint>
#include <functional>
#include <memory>
#include <mutex>
#include <optional>
#include <string>
#include <string_view>
#include <thread>
#include <vector>

namespace stonebreak::server {

struct ServerOptions {
    mason::host::ServerLimits limits;
    int64_t silence_nanos = 30'000'000'000;  // somebody who says nothing for so long is gone
    int32_t keepalive_ticks = 100;
    int32_t max_view = SBG_MAX_RENDER_DISTANCE;  // as far as anybody may see, x 16 blocks
    std::function<int64_t()> clock;          // the clock of play, when it is not the machine's: the level has to have the same one
};

class Server {
public:
    static constexpr int64_t TICK_NANOS = 50'000'000;
    static constexpr float TICK_SECONDS = 0.05f;
    static constexpr int32_t MAX_CATCH_UP_TICKS = 5;
    static constexpr int32_t MAX_INBOUND_PER_DRAIN = 8192;  // a flood cannot keep a tick from coming
    static constexpr int32_t SAVE_PLAYERS_TICKS = 600;

    Server(sbg_content& content, const sbg_rules_host& rules, ServerOptions options = {});
    ~Server();
    Server(const Server&) = delete;
    Server& operator=(const Server&) = delete;

    // Listens, on each address that is there. Throws when it cannot; the level is closed then.
    void start(std::unique_ptr<Level> level, const std::optional<mason::host::NetAddress>& local, const std::optional<mason::host::NetAddress>& tcp, sbg_server* handle = nullptr);
    void tick();
    // What came just before the end still counts; then everybody is written down and sent away, and the world is saved and closed. Again: nothing.
    // Throws Error when something could not be written, once all of it is closed; and, before it begins, inside tick().
    void finish();

    // A line of whoever runs the server, who may do everything; the answer, which may have several lines or none.
    std::string console(std::string_view line);
    bool wants_to_stop() const { return stopping_; }
    void ask_to_stop() { stopping_ = true; }

    // Before the next tick; at once when this is the ticking thread, and when nothing ticks any more. Any thread.
    void execute_on_tick(std::function<void()> task);
    int32_t tcp_port() const { return net_.tcp_port(); }
    int64_t ticks() const { return ticks_; }  // done so far

    Context& context() { return ctx_; }
    mason::host::NetworkServer& net() { return net_; }

    static bool is_combat_intent(const Packet& packet);  // he fights with the character he has: what he spent is spent

private:
    class Ears;
    struct Handlers;

    void tick_batched();
    void run_tick_tasks();
    void drain(int32_t most);
    void one_tick();
    void keepalive();
    void drain_inbound_for_shutdown();

    void dispatch(const mason::host::NetworkServer::Event& event);
    void packet(const PlayerRef& player, const Packet& packet, int64_t received);
    void play(const PlayerRef& player, const Packet& packet, int64_t received);
    bool play_blocks(const PlayerRef& player, const Packet& packet, int64_t received);
    bool play_player(const PlayerRef& player, const Packet& packet, int64_t received);
    bool play_entities(Player& player, const Packet& packet);
    bool play_rest(Player& player, const Packet& packet);
    std::vector<Level::Anchor> anchors() const;

    const ServerOptions options_;
    const Rules rules_;
    mason::host::NetworkServer net_;
    Context ctx_;
    std::unique_ptr<Level> level_;
    std::unique_ptr<Handlers> parts_;
    std::unique_ptr<Ears> ears_;
    mason::host::FixedStep step_{TICK_NANOS, MAX_CATCH_UP_TICKS};
    int64_t ticks_ = 0;
    int32_t since_keepalive_ = 0, since_saving_ = 0;
    int64_t next_nonce_ = 1;
    std::optional<int64_t> warned_at_;

    std::mutex mutex_;  // of what is below
    std::vector<std::function<void()>> tasks_;
    std::thread::id thread_;
    bool ticking_ = true;
    std::atomic<bool> stopping_{false};
    bool finished_ = false;
    bool in_tick_ = false;
};

}  // namespace stonebreak::server
