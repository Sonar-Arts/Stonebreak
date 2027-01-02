// stonebreak/server.h
#include "stonebreak/server.h"

#include "game/abi.hpp"
#include "game/java.hpp"
#include "game/server/entities.hpp"
#include "game/server/health.hpp"
#include "game/server/player.hpp"
#include "game/server/player_inventory.hpp"
#include "game/server/players.hpp"
#include "game/server/server.hpp"

#include <atomic>
#include <chrono>
#include <filesystem>

using namespace stonebreak;
using namespace stonebreak::server;
using abi::guard;
using abi::need;

struct sbg_server {
    std::atomic<bool> enough{false};  // of opening; the level goes on to look at it
    std::unique_ptr<Server> server;
};

namespace {

Server& of(const sbg_server* s) { return *need(s, "server").server; }

PlayerRef player_of(const sbg_server* s, int32_t number) {
    PlayerRef player = of(s).context().player(number);
    if (!player) throw Error("no player " + std::to_string(number));
    return player;
}

// Does something with a player.
template <class Body>
int32_t with(const sbg_server* s, int32_t number, const Body& body) {
    return guard(SBG_ERROR, [&]() -> int32_t {
        const PlayerRef player = player_of(s, number);
        if constexpr (std::is_void_v<decltype(body(*player))>) {
            body(*player);
            return SBG_OK;
        } else {
            return body(*player);
        }
    });
}

bool worn(int32_t slot) {
    if (slot < 0 || slot >= SBG_SLOTS) throw Error("no slot " + std::to_string(slot));
    return slot >= SBG_FIRST_WORN;
}

mason::host::ServerLimits limits_of(const sbg_server_limits& l) {
    mason::host::ServerLimits out;
    out.max_connections = l.connections;
    out.max_connections_per_address = l.connections_per_address;
    out.admission_timeout_millis = l.hello_millis;
    out.read_idle_timeout_seconds = l.idle_seconds;
    out.max_inbound_frame_bytes = l.frame_bytes;
    out.max_outbound_bytes = l.outbound_bytes;
    out.packets_per_second = l.packets_per_second;
    out.packet_burst = l.packet_burst;
    out.bytes_per_second = l.bytes_per_second;
    out.byte_burst = l.byte_burst;
    return out;
}

std::string_view text(const char* s) { return s == nullptr ? std::string_view() : std::string_view(s); }

}  // namespace

void sbg_server_options_init(sbg_server_options* o) {
    if (o == nullptr) return;
    const ServerOptions usual;
    const mason::host::ServerLimits& l = usual.limits;
    *o = {};
    o->port = -1;
    o->view = usual.max_view;
    o->keepalive_ticks = usual.keepalive_ticks;
    o->silence_nanos = usual.silence_nanos;
    o->limits.connections = l.max_connections;
    o->limits.connections_per_address = l.max_connections_per_address;
    o->limits.hello_millis = l.admission_timeout_millis;
    o->limits.idle_seconds = l.read_idle_timeout_seconds;
    o->limits.frame_bytes = l.max_inbound_frame_bytes;
    o->limits.outbound_bytes = l.max_outbound_bytes;
    o->limits.packets_per_second = l.packets_per_second;
    o->limits.packet_burst = l.packet_burst;
    o->limits.bytes_per_second = l.bytes_per_second;
    o->limits.byte_burst = l.byte_burst;
}

sbg_server* sbg_server_open(sbg_content* content, const sbg_server_options* options, const sbg_rules_host* rules) {
    return guard(nullptr, [&]() -> sbg_server* {
        const sbg_server_options& o = need(options, "options");
        if (text(o.folder).empty()) throw Error("no folder for the world");
        std::function<int64_t()> clock;
        if (o.clock != nullptr) clock = [f = o.clock, user = o.user] { return f(user); };

        ServerOptions to;
        to.limits = limits_of(o.limits);
        to.silence_nanos = o.silence_nanos;
        to.keepalive_ticks = o.keepalive_ticks;
        to.max_view = o.view;
        to.clock = clock;
        const sbg_rules_host none{};
        const sbg_rules_host& host = rules == nullptr ? none : *rules;
        auto made = std::make_unique<sbg_server>();
        made->server = std::make_unique<Server>(need(content, "content"), host, std::move(to));

        LevelOptions level;
        const std::string_view folder = text(o.folder);
        level.folder = std::filesystem::path(std::u8string(folder.begin(), folder.end()));
        level.name = o.name != nullptr ? std::string(o.name) : [&] {
            const std::u8string last = level.folder.filename().u8string();
            return std::string(last.begin(), last.end());
        }();
        level.seed = o.seed;
        if (o.chance != nullptr) level.chance = *o.chance;
        level.nanos = clock ? clock : [] { return static_cast<int64_t>(std::chrono::duration_cast<std::chrono::nanoseconds>(std::chrono::steady_clock::now().time_since_epoch()).count()); };
        level.build_threads = o.build_threads;
        level.stop = &made->enough;
        if (o.progress != nullptr) {
            level.progress = [ask = o.progress, user = o.user, enough = &made->enough](const std::string& step, double part) {
                if (ask(user, step.c_str(), part) == SBG_NO) *enough = true;
            };
        }
        using mason::host::NetAddress;
        const auto local = o.local_name == nullptr ? std::nullopt : std::optional(NetAddress::local(o.local_name));
        const auto tcp = o.port < 0 ? std::nullopt : std::optional(NetAddress::tcp(std::string(text(o.address)), o.port));
        made->server->start(Level::open(*content, level, made->server->context().rules), local, tcp, made.get());
        return made.release();
    });
}

int32_t sbg_server_tick(sbg_server* s) {
    return guard(SBG_ERROR, [&] {
        of(s).tick();
        return SBG_OK;
    });
}
int64_t sbg_server_ticks(const sbg_server* s) {
    return guard(SBG_ERROR, [&] { return of(s).ticks(); });
}
int32_t sbg_server_stop(sbg_server* s) {
    return guard(SBG_ERROR, [&] {
        of(s).finish();
        return SBG_OK;
    });
}
void sbg_server_close(sbg_server* s) { delete s; }
int32_t sbg_server_tcp_port(const sbg_server* s) {
    return guard(SBG_ERROR, [&] { return of(s).tcp_port(); });
}

int32_t sbg_server_console(sbg_server* s, const char* line, sbg_say_fn say, void* user) {
    return guard(SBG_ERROR, [&] {
        const std::string answer = of(s).console(text(line));
        if (say != nullptr && !answer.empty()) say(user, answer.c_str());
        return SBG_OK;
    });
}
int32_t sbg_server_stopping(const sbg_server* s) { return s != nullptr && s->server->wants_to_stop() ? SBG_YES : SBG_NO; }
void sbg_server_ask_to_stop(sbg_server* s) {
    if (s != nullptr) s->server->ask_to_stop();
}

sbg_world* sbg_server_world(sbg_server* s) {
    return guard(nullptr, [&] { return static_cast<sbg_world*>(&of(s).context().world()); });
}
sbg_place* sbg_server_place(sbg_server* s) {
    return guard(nullptr, [&] { return static_cast<sbg_place*>(&of(s).context().level().place()); });
}
sbg_entities* sbg_server_entities(sbg_server* s) {
    return guard(nullptr, [&] { return static_cast<sbg_entities*>(&of(s).context().entities()); });
}

int32_t sbg_server_players(const sbg_server* s, int32_t* out, int32_t cap) {
    return guard(SBG_ERROR, [&] {
        int32_t n = 0;
        for (const auto& [number, player] : of(s).context().players()) {
            if (out != nullptr && n < cap) out[n] = number;
            n++;
        }
        return n;
    });
}

int32_t sbg_server_player_get(const sbg_server* s, int32_t number, sbg_server_player* out) {
    return guard(SBG_ERROR, [&] {
        const PlayerRef player = of(s).context().player(number);
        if (!player) return SBG_NONE;
        sbg_server_player& to = need(out, "place for the player");
        to = {};
        to.name = player->username().c_str();
        to.number = number;
        to.local = player->is_local() ? 1 : 0;
        to.joined = player->handshake_done() ? 1 : 0;
        to.live = player->is_live_in_world() ? 1 : 0;
        to.dead = player->is_dead() ? 1 : 0;
        to.flags = player->movement_flags();
        to.at[0] = player->x();
        to.at[1] = player->y();
        to.at[2] = player->z();
        to.yaw = player->yaw();
        to.pitch = player->pitch();
        to.health = player->health();
        to.most_health = player->vitals().max_health();
        to.game_mode = player->game_mode;
        to.hotbar = player->inventory().selected_hotbar_slot();
        to.held = player->inventory().held_item_id();
        to.round_trip = player->rtt_ms();
        return SBG_OK;
    });
}

const sbg_character_view* sbg_server_player_character(const sbg_server* s, int32_t number) {
    return guard(nullptr, [&] { return &player_of(s, number)->stats().view(); });
}

int32_t sbg_server_slot(const sbg_server* s, int32_t number, int32_t slot, sbg_stack* out) {
    return with(s, number, [&](const Player& player) {
        const PlayerInventory& has = player.inventory();
        const ItemStack& stack = worn(slot) ? has.equipment(slot - SBG_FIRST_WORN) : has.slot(slot);
        need(out, "place for the stack") = {stack.item, stack.count, stack.state ? stack.state->c_str() : nullptr};
    });
}
int32_t sbg_server_slot_set(sbg_server* s, int32_t number, int32_t slot, const sbg_stack* stack) {
    return with(s, number, [&](Player& player) {
        ItemStack to = stack == nullptr ? ItemStack{} : stacks::of(*stack);
        if (worn(slot)) {
            player.inventory().set_equipment(slot - SBG_FIRST_WORN, std::move(to));
        } else {
            player.inventory().set_slot(slot, std::move(to));
        }
        player.queue_inventory_sync();
    });
}
int32_t sbg_server_count(const sbg_server* s, int32_t number, int32_t item) {
    return with(s, number, [&](const Player& player) { return player.inventory().count_of(item); });
}
int32_t sbg_server_take(sbg_server* s, int32_t number, int32_t item, int32_t count) {
    return with(s, number, [&](Player& player) -> int32_t {
        if (!player.inventory().debit(item, count)) return SBG_NO;
        player.queue_inventory_sync();
        return SBG_YES;
    });
}
int32_t sbg_server_give(sbg_server* s, int32_t number, const sbg_stack* stack) {
    return with(s, number, [&](Player& player) {
        of(s).context().parts.players->give_to_player(&player, net::NetItemStack::of(stacks::of(need(stack, "stack"))));
    });
}
int32_t sbg_server_sync(sbg_server* s, int32_t number) {
    return with(s, number, [&](Player& player) { player.send(player.inventory_sync()); });
}

int32_t sbg_server_hurt(sbg_server* s, int32_t number, float amount, int32_t cause) {
    return with(s, number, [&](Player& player) {
        Context& ctx = of(s).context();
        return java::to_int(static_cast<double>(ctx.parts.health->hurt(player, amount, static_cast<int8_t>(cause), ctx.now())) * 1000.0);
    });
}
int32_t sbg_server_heal(sbg_server* s, int32_t number, float amount) {
    return with(s, number, [&](Player& player) { return java::to_int(static_cast<double>(player.vitals().heal(amount)) * 1000.0); });
}
int32_t sbg_server_credit(sbg_server* s, int32_t number, int64_t who, float dealt, int32_t killed, int32_t source, int32_t kind, int32_t crit, int32_t saved) {
    return with(s, number, [&](Player& player) {
        Context& ctx = of(s).context();
        const living::Ref victim = ctx.entities().named(who);
        const auto of_kind = hit_kind(static_cast<int8_t>(kind));
        if (!victim || !of_kind) throw Error(!victim ? "no such entity" : "no such kind of hit");
        ctx.parts.entities->send_kill_credit(player, *victim, dealt, killed != 0, source, *of_kind, {crit != 0, saved != 0});
    });
}
int32_t sbg_server_tell(sbg_server* s, int32_t number, const char* line) {
    return with(s, number, [&](Player& player) { player.tell(text(line)); });
}
