// What whoever runs the server can type. It goes the same ways as what the host asks for with packets and commands.
#include "game/server/server.hpp"

#include "game/java.hpp"
#include "game/net/chat.hpp"
#include "game/net/limits.hpp"
#include "game/server/commands.hpp"
#include "game/server/login.hpp"
#include "game/server/player.hpp"
#include "game/weather/weather.hpp"

#include "mason/host/utf8.hpp"

#include <cstdio>

namespace stonebreak::server {

namespace {

using Words = std::vector<std::string>;

constexpr const char* kSelf = "the console";
constexpr const char* kHelp =
    "help                          this\n"
    "stop                          saves the world and ends the server\n"
    "save                          saves the world and who is in it\n"
    "list                          who is here\n"
    "say <text>                    to everybody\n"
    "kick <name> [why]             sends somebody away\n"
    "time [<ticks>|<hh:mm>|day|night]   what time it is, or sets it\n"
    "weather [clear|cloudy|rain|storm|auto]   everywhere\n"
    "cheats [on|off]\n"
    "pvp [on|off]\n"
    "level <name> [<n>]\n"
    "give <name> <item> [<n>]";

std::string joined(const Words& words, size_t from, size_t to) {
    std::string out;
    for (size_t i = from; i < to; i++) {
        if (i > from) out += ' ';
        out += words[i];
    }
    return out;
}

// Names may have blanks in them: the longest that somebody has. `next`: the word after it.
PlayerRef named(const Context& ctx, const Words& words, size_t& next) {
    for (size_t end = words.size(); end > 1; end--) {
        const std::string name = joined(words, 1, end);
        for (const auto& [id, player] : ctx.players()) {
            if (!java::equals_ignore_case(player->username(), name)) continue;
            next = end;
            return player;
        }
    }
    return nullptr;
}

std::string nobody(const Words& words) { return words.size() < 2 ? "Who? Say a name." : "Nobody here is called " + words[1] + "."; }

// The tick of a day at "14:30".
std::optional<int64_t> tick_of(const std::string& text) {
    const auto parts = java::split_all(text, ':');
    if (parts.size() != 2 || parts[1].size() != 2) return std::nullopt;
    const auto hour = java::parse_int(parts[0]), minute = java::parse_int(parts[1]);
    return hour && minute ? sky::ticks_at(*hour, *minute) : std::nullopt;
}

std::string time(Context& ctx, const Words& words) {
    const WorldClock& clock = ctx.level().clock();
    const int64_t day = clock.ticks() / SBG_TICKS_PER_DAY;
    const auto now = [&] { return "Day " + std::to_string(clock.ticks() / SBG_TICKS_PER_DAY) + ", " + sky::time_text(clock.ticks()) + " (" + std::to_string(clock.ticks()) + " ticks)."; };
    if (words.size() < 2) return now();
    const std::string what = java::lower(words[1]);
    std::optional<int64_t> ticks;
    if (what == "day") {
        ticks = day * SBG_TICKS_PER_DAY + SBG_NOON;
    } else if (what == "night") {
        ticks = day * SBG_TICKS_PER_DAY + SBG_MIDNIGHT;
    } else if (const auto of_day = tick_of(what)) {
        ticks = day * SBG_TICKS_PER_DAY + *of_day;
    } else if (!what.empty() && what.size() < 19 && what.find_first_not_of("0123456789") == std::string::npos) {
        ticks = std::stoll(what);
    }
    if (!ticks) return "No such time: " + words[1];
    return ctx.parts.commands->set_time(*ticks, kSelf) ? now() : "A clock goes from 0 to " + std::to_string(SBG_MAX_TICKS) + ".";
}

std::string weather_now(Context& ctx, const Words& words) {
    if (words.size() > 1) {
        const auto mode = weather::parse_mode(words[1]);
        if (!mode) return "No such weather: " + words[1];
        ctx.parts.commands->set_weather(*mode, nullptr, kSelf);
    }
    return "The weather is " + java::lower(weather::mode_name(ctx.level().weather().mode())) + ".";
}

// A switch that is shown without a word and set with one.
template <class Set>
std::string on_off(const char* name, bool now, const Words& words, const Set& set) {
    if (words.size() > 1) {
        const auto on = CommandHandler::on_or_off(words[1]);
        if (!on) return "on or off?";
        set(*on);
        now = *on;
    }
    return std::string(name) + (now ? " on." : " off.");
}

std::string list(const Context& ctx) {
    if (ctx.players().empty()) return "Nobody is here.";
    std::string out = std::to_string(ctx.players().size()) + (ctx.players().size() == 1 ? " player:" : " players:");
    for (const auto& [id, player] : ctx.players()) {
        char more[128];
        std::snprintf(more, sizeof more, "  at %.0f %.0f %.0f, health %.1f, %d ms", player->x(), player->y(), player->z(), static_cast<double>(player->health()), player->rtt_ms());
        out += "\n" + player->username() + (player->handshake_done() ? more : "  is making a character");
    }
    return out;
}

}  // namespace

std::string Server::console(std::string_view line) {
    if (!level_ || finished_) throw Error("the server is not running");
    const Words words = CommandHandler::words(line);
    if (words.empty()) return "";
    std::string name = java::lower(words[0]);
    if (name.starts_with('/')) name.erase(0, 1);
    CommandHandler& commands = *ctx_.parts.commands;
    size_t next = 0;
    if (name == "help") return kHelp;
    if (name == "stop") {
        stopping_ = true;
        return "Stopping.";
    }
    if (name == "save") {
        ctx_.parts.login->save_all();
        level_->saving().save_all();
        return "Saving.";
    }
    if (name == "list") return list(ctx_);
    if (name == "say") {
        if (words.size() < 2) return "Say what?";
        ctx_.broadcast(Packet::of(net::ChatMessageS2C{-1, "Server", mason::host::first_units(joined(words, 1, words.size()), net::MAX_CHAT)}));
        return "";
    }
    if (name == "time") return time(ctx_, words);
    if (name == "weather") return weather_now(ctx_, words);
    if (name == "cheats") return on_off("Cheats are", ctx_.cheats(), words, [&](bool on) { commands.set_cheats(on, kSelf); });
    if (name == "pvp") return on_off("PvP is", level_->record().pvp, words, [&](bool on) { commands.set_pvp(on, "Server"); });
    if (name == "kick") {
        const PlayerRef player = named(ctx_, words, next);
        if (!player) return nobody(words);
        player->kick(next < words.size() ? mason::host::first_units(joined(words, next, words.size()), net::MAX_REASON) : "You were sent away.");
        return player->username() + " was sent away.";
    }
    if (name == "level") {
        const PlayerRef player = named(ctx_, words, next);
        if (!player) return nobody(words);
        if (next >= words.size()) return player->username() + " has level " + std::to_string(player->level()) + ".";
        return player->username() + ": " + commands.set_level(*player, words[next]);
    }
    if (name == "give") {
        const PlayerRef player = named(ctx_, words, next);
        if (!player) return nobody(words);
        if (next >= words.size()) return "Give what?";
        return player->username() + ": " + commands.obtain(*player, words[next], next + 1 < words.size() ? std::optional<std::string_view>(words[next + 1]) : std::nullopt);
    }
    return "No such command: " + words[0] + ". help says which there are.";
}

}  // namespace stonebreak::server
