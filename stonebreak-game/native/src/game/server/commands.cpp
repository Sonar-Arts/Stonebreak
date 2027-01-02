#include "game/server/commands.hpp"

#include "game/items.hpp"
#include "game/java.hpp"
#include "game/living/types.hpp"
#include "game/net/chat.hpp"
#include "game/server/player.hpp"
#include "game/server/player_inventory.hpp"
#include "game/world/random.hpp"

#include <cmath>

namespace stonebreak::server {

namespace {

constexpr const char* kNoCheats = "Cheats are not enabled on this world.";

const sbg_entity_type* mob_named(std::string_view name) {
    if (name.empty()) return nullptr;
    for (int32_t i = 0; i < SBG_ENTITY_TYPES; i++) {
        const sbg_entity_type* type = living::type_of(i);
        if (type->glossary != 0 && (java::equals_ignore_case(type->id, name) || java::equals_ignore_case(type->name, name))) return type;
    }
    return nullptr;
}

int32_t number_of(const sbg_entity_type* of) {
    int32_t i = 0;
    while (living::type_of(i) != of) i++;
    return i;
}

// A count behind the name of something; 1 without one. Otherwise what is wrong with it.
std::optional<std::string> read_count(std::optional<std::string_view> text, int32_t most, int32_t& count) {
    count = 1;
    if (!text) return std::nullopt;
    const auto n = java::parse_int(*text);
    if (!n) return "Invalid count: " + std::string(*text);
    if (*n <= 0) return "Count must be greater than 0!";
    if (*n > most) return "Count too large! Maximum is " + std::to_string(most);
    count = *n;
    return std::nullopt;
}

}  // namespace

std::vector<std::string> CommandHandler::words(std::string_view line) {
    std::vector<std::string> out;
    bool in_word = false;
    for (const char c : java::trim(line)) {
        if (c == ' ' || (c >= '\t' && c <= '\r')) {
            in_word = false;
            continue;
        }
        if (!in_word) out.emplace_back();
        in_word = true;
        out.back() += c;
    }
    return out;
}

std::optional<bool> CommandHandler::on_or_off(std::string_view word) {
    const std::string w = java::lower(word);
    if (w == "on" || w == "true" || w == "enable") return true;
    if (w == "off" || w == "false" || w == "disable") return false;
    return std::nullopt;
}

bool CommandHandler::handle_command(Player& player, const std::string& line) {
    if (!line.starts_with('/')) return false;
    const Words words = CommandHandler::words(std::string_view(line).substr(1));
    if (words.empty()) return false;
    const std::string name = java::lower(words[0]);
    if (name == "obtain") {
        if (refused_for_cheats(player)) return true;
        player.tell(words.size() < 2 ? "Usage: /obtain <stonebreak:item> [count]"
                                     : obtain(player, words[1], words.size() > 2 ? std::optional<std::string_view>(words[2]) : std::nullopt));
    } else if (name == "spawn") {
        spawn(player, words);
    } else if (name == "pvp") {
        pvp(player, words);
    } else if (name == "invincible") {
        invincible(player, words);
    } else if (name == "level") {
        level(player, words);
    } else if (ctx_.rules.yes(ctx_.rules.h.command, player.player_id(), line.c_str())) {
        return true;
    } else if (name == "goblins") {
        if (!refused_for_cheats(player)) player.tell("This server has no goblins.");
    } else {
        return false;
    }
    return true;
}

bool CommandHandler::refused_for_cheats(Player& player) const {
    if (ctx_.cheats()) return false;
    player.tell(kNoCheats);
    return true;
}

// Without a word it says how it is. The host may change it, and everybody while cheats are on.
void CommandHandler::pvp(Player& player, const Words& words) {
    const saves::WorldRecord world = ctx_.level().record();
    if (words.size() < 2) {
        player.tell(std::string("PvP is ") + (world.pvp ? "on" : "off") + " on this world.");
        return;
    }
    const auto on = on_or_off(words[1]);
    if (!on) {
        player.tell("Usage: /pvp [on|off]");
    } else if (!player.is_local() && !world.cheats) {
        player.tell("Only the host can change PvP while cheats are off.");
    } else {
        set_pvp(*on, player.username());
    }
}

// Cheats are needed to become it, not to stop.
void CommandHandler::invincible(Player& player, const Words& words) {
    std::optional<bool> on = !player.invincible;
    if (words.size() > 1) on = words[1] == "1" ? std::optional(true) : words[1] == "0" ? std::optional(false) : on_or_off(words[1]);
    if (!on) {
        player.tell("Usage: /invincible [on|off]");
        return;
    }
    if (*on && refused_for_cheats(player)) return;
    player.invincible = *on;
    player.tell(*on ? "Invincibility enabled: you take no damage." : "Invincibility disabled.");
}

void CommandHandler::level(Player& player, const Words& words) {
    if (refused_for_cheats(player)) return;
    player.tell(words.size() < 2 ? "Current level: " + std::to_string(player.level()) + ". Usage: /level <level>" : set_level(player, words[1]));
}

std::string CommandHandler::set_level(Player& player, std::string_view text) {
    const auto level = java::parse_int(text);
    if (!level) return "Invalid level: " + std::string(text);
    if (*level < 1 || *level > MAX_LEVEL) return "Level must be between 1 and " + std::to_string(MAX_LEVEL);
    player.server_stats().set_level(*level);
    player.refresh_progression_baseline();
    player.send_progression();
    return "Level set to " + std::to_string(*level);
}

std::string CommandHandler::obtain(Player& player, std::string_view text, std::optional<std::string_view> many) {
    const Content& content = ctx_.content();
    const auto item = items::find(content, items::typed_name(text));
    if (!item) return "Unknown item: " + std::string(text);
    int32_t count = 1;
    if (const auto wrong = read_count(many, MAX_OBTAIN_COUNT, count)) return *wrong;
    const int32_t added = player.inventory().add(*item, count);
    if (added > 0) player.send(player.inventory_sync());
    if (added < count) return "Could not add all items: inventory may be full (added " + std::to_string(added) + " of " + std::to_string(count) + ").";
    return "Gave " + std::to_string(count) + "x " + std::string(stacks::title(content, *item)) + " to player";
}

// In front of him, where he looks. They live here, and are saved with the world.
void CommandHandler::spawn(Player& player, const Words& words) {
    if (refused_for_cheats(player)) return;
    if (words.size() < 2) {
        player.tell("Usage: /spawn <mob> [count]");
        return;
    }
    const sbg_entity_type* type = mob_named(words[1]);
    if (type == nullptr) {
        player.tell("Unknown mob: " + words[1]);
        return;
    }
    int32_t count = 1;
    if (const auto wrong = read_count(words.size() > 2 ? std::optional<std::string_view>(words[2]) : std::nullopt, MAX_SPAWN_COUNT, count)) {
        player.tell(*wrong);
        return;
    }
    const std::string name = type->name;
    if (!player.has_reported_position()) {
        player.tell("Failed to spawn " + name + "!");
        return;
    }
    const double yaw = java::to_radians(static_cast<double>(player.yaw())), pitch = java::to_radians(static_cast<double>(player.pitch()));
    const Vec3d at{player.x() + java::cos(yaw) * java::cos(pitch) * SPAWN_DISTANCE, player.y() + java::sin(pitch) * SPAWN_DISTANCE,
                   player.z() + java::sin(yaw) * java::cos(pitch) * SPAWN_DISTANCE};
    JavaRandom& chance = ctx_.world().random().stream("commands");
    const auto aside = [&] { return count > 1 ? static_cast<double>(static_cast<float>(chance.nextDouble() - 0.5) * 2.0f) : 0.0; };  // not all on one point
    std::vector<living::Ref> made;
    std::vector<int64_t> who;
    for (int32_t i = 0; i < count; i++) {
        const double x = aside(), z = aside();
        living::Ref one = ctx_.level().spawn_creature(number_of(type), {at.x + x, at.y + 0.0, at.z + z});
        if (!one) continue;
        one->s.called = 1;
        who.push_back(one->who());
        made.push_back(std::move(one));
    }
    if (!made.empty()) ctx_.rules.tell(ctx_.rules.h.together, static_cast<const int64_t*>(who.data()), static_cast<int32_t>(who.size()));

    const auto spawned = static_cast<int32_t>(made.size());
    if (spawned == count) {
        player.tell("Spawned " + std::to_string(spawned) + "x " + name);
    } else if (spawned > 0) {
        player.tell("Spawned " + std::to_string(spawned) + "/" + std::to_string(count) + "x " + name + " (some failed)");
    } else {
        player.tell("Failed to spawn " + name + "!");
    }
}

// ---- the world's settings -----------------------------------------------------------------------------------------------------------------------------------------

net::TimeSyncS2C CommandHandler::time_sync() const {
    const WorldClock& clock = ctx_.level().clock();
    return {clock.ticks(), clock.speed(), clock.frozen()};
}

net::WeatherSyncS2C CommandHandler::weather_sync() const {
    Weather::Now now = ctx_.level().weather().now();
    return {now.seconds, now.mode, std::move(now.zones)};
}

void CommandHandler::handle_time_set(Player& player, const net::TimeSetC2S& set) {
    if (!player.is_local()) return;
    if (!set_time(set.ticks, player.username())) {
        log::warn("Rejected world time " + std::to_string(set.ticks) + " from " + player.username() + " (valid: 0.." + std::to_string(SBG_MAX_TICKS) + ")");
    }
}

bool CommandHandler::set_time(int64_t ticks, const std::string& by) {
    if (sbg_ticks_valid(ticks) == 0) return false;
    ctx_.level().clock().set(ticks);
    ctx_.broadcast(Packet::of(time_sync()));
    log::info("World time set to " + std::to_string(ticks) + " by " + by);
    return true;
}

void CommandHandler::handle_cheats_set(Player& player, const net::CheatsSetC2S& set) {
    if (player.is_local()) {
        set_cheats(set.enabled, player.username());
    } else {
        player.send(net::CheatsStateS2C{ctx_.cheats()});  // as it is, whatever he thinks
    }
}

void CommandHandler::set_cheats(bool on, const std::string& by) {
    ctx_.level().change([&](saves::WorldRecord& world) { world.cheats = on; });
    ctx_.broadcast(Packet::of(net::CheatsStateS2C{on}));
    log::info(std::string("Cheats ") + (on ? "enabled" : "disabled") + " by " + by);
}

void CommandHandler::set_pvp(bool on, const std::string& by) {
    ctx_.level().change([&](saves::WorldRecord& world) { world.pvp = on; });
    ctx_.broadcast(Packet::of(net::PvpStateS2C{on}));
    ctx_.broadcast(Packet::of(net::ChatMessageS2C{-1, "Server", by + " turned PvP " + (on ? "on." : "off.")}));
}

void CommandHandler::handle_weather_set(Player& player, const net::WeatherSetC2S& set) {
    if (player.is_local()) set_weather(set.mode, set.world ? nullptr : &player, player.username());
}

void CommandHandler::set_weather(int32_t mode, const Player* around, const std::string& by) {
    Weather& weather = ctx_.level().weather();
    if (around == nullptr) {
        weather.set_mode(mode);
    } else if (mode == SBG_WEATHER_AUTO) {
        weather.lift(around->x(), around->z());
    } else {
        weather.place({around->x(), around->z(), SBG_ZONE_RADIUS, mode});
    }
    ctx_.broadcast(Packet::of(weather_sync()));
    std::string where = " worldwide";
    if (around != nullptr) where = " around " + std::to_string(java::floor_long(around->x() + 0.5)) + ", " + std::to_string(java::floor_long(around->z() + 0.5));
    log::info("Weather set to " + std::string(weather::mode_name(mode)) + where + " by " + by);
}

}  // namespace stonebreak::server
