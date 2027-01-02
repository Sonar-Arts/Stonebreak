// What can be asked for with a line that begins with a slash, and what the host sets for the world: its time, its weather, cheats, and whether players may
// hurt each other. The server's own cheats flag counts, whatever a client thinks. Only who asked is answered.
#pragma once

#include "game/net/world.hpp"
#include "game/server/context.hpp"

#include <cstdint>
#include <optional>
#include <string>
#include <string_view>
#include <vector>

namespace stonebreak::server {

class CommandHandler {
public:
    static constexpr int32_t MAX_OBTAIN_COUNT = 999;
    static constexpr int32_t MAX_SPAWN_COUNT = 50;
    static constexpr int32_t MAX_LEVEL = 1000;  // beyond it points would stop to fit
    static constexpr double SPAWN_DISTANCE = 3.0;

    explicit CommandHandler(Context& ctx) : ctx_(ctx) {}
    CommandHandler(const CommandHandler&) = delete;
    CommandHandler& operator=(const CommandHandler&) = delete;

    // False: it is no command that anybody here knows, so it is chat.
    bool handle_command(Player& player, const std::string& line);

    // ---- Packets of the host's.
    void handle_time_set(Player& player, const net::TimeSetC2S& set);
    void handle_cheats_set(Player& player, const net::CheatsSetC2S& set);
    void handle_weather_set(Player& player, const net::WeatherSetC2S& set);

    // ---- The same for whoever may: everybody in the world hears of it. `by` is for the log.
    bool set_time(int64_t ticks, const std::string& by);  // false: no clock has that
    void set_cheats(bool on, const std::string& by);
    void set_pvp(bool on, const std::string& by);
    void set_weather(int32_t mode, const Player* around, const std::string& by);  // null: everywhere
    std::string obtain(Player& player, std::string_view item, std::optional<std::string_view> count);  // the answer
    std::string set_level(Player& player, std::string_view level);

    // How it is now.
    net::TimeSyncS2C time_sync() const;
    net::WeatherSyncS2C weather_sync() const;

    static std::vector<std::string> words(std::string_view line);
    static std::optional<bool> on_or_off(std::string_view word);

private:
    using Words = std::vector<std::string>;
    bool refused_for_cheats(Player& player) const;
    void pvp(Player& player, const Words& words);
    void invincible(Player& player, const Words& words);
    void level(Player& player, const Words& words);
    void spawn(Player& player, const Words& words);

    Context& ctx_;
};

}  // namespace stonebreak::server
