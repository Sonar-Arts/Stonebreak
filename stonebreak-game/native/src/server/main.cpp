// stonebreak-server: a world for players who come over the network. It opens a world, says where it listens, reads commands, and saves when it ends.
#include "server/config.hpp"
#include "server/log_file.hpp"
#include "server/runtime.hpp"
#include "server/signals.hpp"
#include "server/typed.hpp"

#include "stonebreak/server.h"

#include <chrono>
#include <cstdio>
#include <exception>
#include <memory>
#include <random>
#include <string>
#include <thread>
#include <vector>

using namespace stonebreak::program;

namespace {

struct Close {
    void operator()(sbg_server* s) const { sbg_server_close(s); }
};

int32_t opening(void*, const char* step, double part) {
    static std::string last;
    if (last != step) LogFile::line(SBG_LOG_INFO, step);
    last = step;
    (void)part;
    return asked_to_end() ? SBG_NO : SBG_YES;
}

int run(const Config& c) {
    LogFile log(c.data / "logs");
    sbg_log_to(&LogFile::line);
    watch_signals();
    Runtime runtime({{c.resources}, c.worldgen, {}, 4});

    sbg_server_options o;
    sbg_server_options_init(&o);
    const std::string folder = text_of(c.data / "worlds" / path_of(c.world));
    o.folder = folder.c_str();
    o.name = c.world.c_str();
    std::random_device chance;
    o.seed = c.seed ? *c.seed : static_cast<int64_t>(uint64_t{chance()} << 32 | chance());
    if (c.chance) o.chance = &*c.chance;
    if (!c.address.empty()) o.address = c.address.c_str();
    o.port = c.port;
    o.view = c.view;
    o.keepalive_ticks = c.keepalive_ticks;
    o.silence_nanos = int64_t{c.silence_seconds} * 1'000'000'000;
    o.limits.connections = c.connections;
    o.limits.connections_per_address = c.connections_per_address;
    o.limits.hello_millis = c.hello_millis;
    o.limits.outbound_bytes = int64_t{c.outbound_kib} << 10;
    o.progress = &opening;

    const std::unique_ptr<sbg_server, Close> server(sbg_server_open(runtime.content(), &o, nullptr));
    if (server == nullptr) {
        if (asked_to_end()) return 0;
        throw std::runtime_error("the world '" + c.world + "' was not opened: " + sbg_last_error());
    }
    // Whoever starts it from a program reads this line.
    LogFile::line(SBG_LOG_INFO, ("Listening on port " + std::to_string(sbg_server_tcp_port(server.get()))).c_str());

    std::unique_ptr<Typed> typed;
    if (c.console) typed = std::make_unique<Typed>();
    while (sbg_server_stopping(server.get()) == 0 && !asked_to_end()) {
        runtime.update();
        if (sbg_server_tick(server.get()) == SBG_ERROR) LogFile::line(SBG_LOG_ERROR, sbg_last_error());
        for (std::string line; typed != nullptr && typed->next(line);) {
            if (sbg_server_console(server.get(), line.c_str(), [](void*, const char* text) { LogFile::line(SBG_LOG_INFO, text); }, nullptr) == SBG_ERROR) {
                LogFile::line(SBG_LOG_ERROR, sbg_last_error());
            }
        }
        std::this_thread::sleep_for(std::chrono::milliseconds(5));
    }
    LogFile::line(SBG_LOG_INFO, "Stopping");
    const int32_t stopped = sbg_server_stop(server.get());
    if (stopped == SBG_ERROR) LogFile::line(SBG_LOG_ERROR, sbg_last_error());
    LogFile::line(SBG_LOG_INFO, stopped == SBG_ERROR ? "Stopped, but not everything was saved" : "Stopped");
    ended();
    return stopped == SBG_ERROR ? 1 : 0;
}

}  // namespace

int main(int argc, char** argv) {
    try {
        const Config c = configure(arguments_of(argc, argv), home_of(argv[0]));
        if (c.help) {
            std::fputs(usage().c_str(), stdout);
            return 0;
        }
        return run(c);
    } catch (const std::exception& e) {
        LogFile::line(SBG_LOG_ERROR, e.what());
        ended();
        return 1;
    }
}
