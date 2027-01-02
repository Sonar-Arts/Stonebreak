#include "game/server/server.hpp"

#include "game/error.hpp"
#include "game/net/chat.hpp"
#include "game/net/entity.hpp"
#include "game/net/handshake.hpp"
#include "game/net/player.hpp"
#include "game/net/vehicle.hpp"
#include "game/net/world.hpp"
#include "game/server/appearance.hpp"
#include "game/server/blocks.hpp"
#include "game/server/chat.hpp"
#include "game/server/commands.hpp"
#include "game/server/container_actions.hpp"
#include "game/server/crafting.hpp"
#include "game/server/cubes.hpp"
#include "game/server/entities.hpp"
#include "game/server/fishing.hpp"
#include "game/server/health.hpp"
#include "game/server/held_intents.hpp"
#include "game/server/locator.hpp"
#include "game/server/login.hpp"
#include "game/server/player.hpp"
#include "game/server/players.hpp"
#include "game/server/sleep.hpp"
#include "game/server/sounds.hpp"
#include "game/server/vehicles.hpp"

#include <chrono>
#include <utility>

namespace stonebreak::server {

using mason::host::NetworkServer;
using mason::host::PacketDirection;

// The parts of a server, which know each other through the context.
struct Server::Handlers {
    explicit Handlers(Context& ctx)
        : appearance(ctx), blocks(ctx), chat(ctx), commands(ctx), containers(ctx), crafting(ctx), cubes(ctx), entities(ctx), fishing(ctx), health(ctx), login(ctx),
          players(ctx), sleep(ctx), vehicles(ctx), held(ctx), locator(ctx), parts_of(ctx) {
        ctx.parts = {&appearance, &blocks, &chat, &commands, &containers, &crafting, &cubes, &entities, &fishing, &health, &login, &players, &sleep, &vehicles};
        blocks.set_bed_use([this](const PlayerRef& player, const Pos& bed) { sleep.use_bed(*player, bed); });
    }
    ~Handlers() { parts_of.parts = {}; }
    Handlers(const Handlers&) = delete;
    Handlers& operator=(const Handlers&) = delete;

    AppearanceHandler appearance;
    BlockHandler blocks;
    ChatHandler chat;
    CommandHandler commands;
    ContainerActions containers;
    CraftingHandler crafting;
    CubeHandler cubes;
    EntityHandler entities;
    FishingHandler fishing;
    HealthHandler health;
    Login login;
    PlayerHandler players;
    Sleep sleep;
    VehicleHandler vehicles;
    ConstrainedIntents held;
    PlayerLocator locator;
    Context& parts_of;
};

// What the level tells goes to the part that tells the players.
class Server::Ears : public LevelListener {
public:
    explicit Ears(Context& ctx) : ctx_(ctx) {}

    void happened(int32_t what, const Pos& at, int32_t value) override { ctx_.parts.blocks->happened(what, at, value); }
    void state_changed(const Pos& at) override { ctx_.parts.blocks->state_changed(at); }
    void cube(int32_t what, const CubePos& at) override { ctx_.parts.cubes->cube(what, at); }
    void joined(living::Entity& e) override { ctx_.parts.entities->on_entity_spawned(e); }
    void left(living::Entity& e) override { ctx_.parts.entities->on_entity_despawned(e); }
    void sound(int32_t type, const std::string& event, const Vec3d& at) override {
        sounds::send_near(ctx_, sounds::of_entity(type, event, at), nullptr);
    }
    void credit(int32_t player, living::Entity& e, float dealt, bool killed, int32_t source, bool crit, bool saved) override {
        ctx_.parts.entities->send_kill_credit_to(player, e, dealt, killed, source, {crit, saved});
    }
    int32_t take(living::Entity& drop, int32_t count) override { return ctx_.parts.players->take(drop, count); }

private:
    Context& ctx_;
};

namespace {

// Somebody in the world, and no stranger: all else is not for him.
bool in_world(const mason::host::ServerConnection& connection) {
    const auto player = connection.attachment<Player>();
    return player && player->handshake_done();
}

// One that fails keeps none of the others from their turn.
template <class Step>
void tick_step(const char* name, const Step& step) {
    try {
        step();
    } catch (const std::exception& e) {
        log::error(std::string("Tick step '") + name + "' failed: " + e.what());
    }
}

int64_t machine_nanos() { return std::chrono::duration_cast<std::chrono::nanoseconds>(std::chrono::steady_clock::now().time_since_epoch()).count(); }

}  // namespace

// ---- beginning and end ---------------------------------------------------------------------------------------------------------------------------------------

Server::Server(sbg_content& content, const sbg_rules_host& rules, ServerOptions options)
    : options_(std::move(options)), rules_(rules),
      net_(net::registry(), options_.limits, net::registry().id_of<net::HandshakeC2S>(PacketDirection::serverbound), [](const std::string& text) { log::warn(text); }),
      ctx_(content, net_, rules_) {
    ctx_.clock = options_.clock;
    ctx_.max_view = options_.max_view;
    net_.connections().set_broadcast_filter(in_world);
    net_.set_kick_packet(Packet::of(net::KickS2C{"Sending packets too fast."}));
}

Server::~Server() {
    try {
        finish();
    } catch (const std::exception& e) {
        log::error(std::string("The server did not end well: ") + e.what());
    }
}

void Server::start(std::unique_ptr<Level> level, const std::optional<mason::host::NetAddress>& local, const std::optional<mason::host::NetAddress>& tcp, sbg_server* handle) {
    if (level_ || finished_) throw Error("a server is started once");
    level_ = std::move(level);
    try {
        ctx_.set_level(level_.get());
        parts_ = std::make_unique<Handlers>(ctx_);
        ears_ = std::make_unique<Ears>(ctx_);
        level_->set_anchors([this] { return anchors(); });
        level_->saving().set_owner([this](std::function<void()> task) { execute_on_tick(std::move(task)); });
        level_->set_roster(parts_->locator.roster());
        level_->listen(ears_.get());
        net_.start(local, tcp);
        parts_->cubes.on_session_start();
        parts_->entities.on_session_start();
        if (rules_.h.opened != nullptr) rules_.ask(SBG_OK, rules_.h.opened, handle);
        step_.restart(ctx_.now());
    } catch (...) {
        net_.shutdown();
        {
            const std::lock_guard lock(mutex_);
            ticking_ = false;
        }
        finished_ = true;
        try {
            level_->close();
        } catch (const std::exception& e) {
            log::error(std::string("The world did not close well: ") + e.what());
        }
        level_.reset();  // while the parts that it asks are here
        ctx_.set_level(nullptr);
        throw;
    }
}

void Server::drain_inbound_for_shutdown() {
    {
        const std::lock_guard lock(mutex_);
        thread_ = std::this_thread::get_id();
    }
    drain(std::numeric_limits<int32_t>::max());
    run_tick_tasks();
}

void Server::finish() {
    if (in_tick_) throw Error("a server cannot end in the middle of its own tick: ask it to stop");
    if (std::exchange(finished_, true) || !level_) return;
    drain_inbound_for_shutdown();
    std::this_thread::sleep_for(std::chrono::milliseconds(20));  // the last packets of somebody far away are on their way
    drain_inbound_for_shutdown();
    // Until the world is closed this is still the thread that ticks: what an autosave asks for now must not walk the world beside it.
    tick_step("rules", [&] { rules_.ask(SBG_OK, rules_.h.closing); });
    std::optional<std::string> lost;
    tick_step("players", [&] {
        if (!parts_->login.save_all_last()) lost = "what players have";
    });
    run_tick_tasks();
    tick_step("the end of the blocks", [&] { parts_->blocks.on_session_end(); });
    tick_step("the end of the entities", [&] { parts_->entities.on_session_end(); });
    tick_step("the end of the fishing", [&] { parts_->fishing.on_session_end(); });
    // A player and his connection hold each other.
    for (const auto& connection : net_.connections().all()) connection->set_attachment(nullptr);
    net_.shutdown();
    log::info("Shut down.");
    level_->close();
    {
        const std::lock_guard lock(mutex_);
        ticking_ = false;
    }
    run_tick_tasks();  // the world has saved all it will: these only learn that it is over
    if (const auto& why = level_->saving().failed_last()) lost = lost ? *why + "; " + *lost : *why;
    // Nothing of the world may outlive it: players hold what they sat in.
    for (const auto& [id, player] : ctx_.players()) {
        player->set_boarded_vehicle({});
        player->set_captor({});
    }
    level_.reset();
    ctx_.set_level(nullptr);
    if (lost) throw Error("not everything was saved: " + *lost);
}

// ---- work from other threads ---------------------------------------------------------------------------------------------------------------------------------------

void Server::execute_on_tick(std::function<void()> task) {
    {
        const std::lock_guard lock(mutex_);
        if (ticking_ && thread_ != std::this_thread::get_id()) {
            tasks_.push_back(std::move(task));
            return;
        }
    }
    task();
}

void Server::run_tick_tasks() {
    // One may bring another.
    for (;;) {
        std::vector<std::function<void()>> now;
        {
            const std::lock_guard lock(mutex_);
            now.swap(tasks_);
        }
        if (now.empty()) return;
        for (const auto& task : now) {
            try {
                task();
            } catch (const std::exception& e) {
                log::error(std::string("Tick task failed: ") + e.what());
            }
        }
    }
}

// ---- ticks ---------------------------------------------------------------------------------------------------------------------------------------

std::vector<Level::Anchor> Server::anchors() const {
    std::vector<Level::Anchor> out;
    for (const auto& [id, player] : ctx_.players()) {
        if (player->handshake_done() && player->has_reported_position()) out.push_back({player->at(), player->view_distance_chunks(), player->is_live_in_world(), id});
    }
    return out;
}

void Server::drain(int32_t most) {
    net_.drain([this](const NetworkServer::Event& event) { dispatch(event); }, most);
    // One answer for each, however often he asked.
    for (const auto& [id, player] : ctx_.players()) player->flush_inventory_resync();
}

void Server::tick() {
    if (!level_ || finished_) throw Error("the server is not running");
    if (in_tick_) throw Error("the server is in the middle of a tick");
    const struct InTick {
        bool& flag;
        explicit InTick(bool& f) : flag(f) { flag = true; }
        ~InTick() { flag = false; }
    } inside(in_tick_);
    {
        const std::lock_guard lock(mutex_);
        thread_ = std::this_thread::get_id();
    }
    net_.begin_batch();  // one write for each connection
    try {
        tick_batched();
    } catch (...) {
        net_.end_batch();
        throw;
    }
    net_.end_batch();
}

void Server::tick_batched() {
    run_tick_tasks();
    parts_->login.poll();
    drain(MAX_INBOUND_PER_DRAIN);
    const int64_t now = ctx_.now();
    const int64_t skipped = step_.advance(now);
    if (skipped > 0 && (!warned_at_ || now - *warned_at_ > 15'000'000'000)) {
        warned_at_ = now;
        log::warn("Can't keep up! Skipping " + std::to_string(skipped) + " tick(s).");
    }
    while (step_.take()) {
        one_tick();
        net_.flush_batch();
        if (step_.ready()) drain(MAX_INBOUND_PER_DRAIN);  // what came meanwhile is not to wait until all of them are done
    }
}

void Server::one_tick() {
    const int64_t began = machine_nanos();
    Handlers& p = *parts_;
    tick_step("stream-centers", [&] { p.cubes.update_stream_centers(); });
    tick_step("world", [&] { level_->tick(TICK_SECONDS); });
    tick_step("rules", [&] { rules_.ask(SBG_OK, rules_.h.ticked, TICK_SECONDS); });
    tick_step("blocks", [&] { p.blocks.tick(); });
    tick_step("entities", [&] { p.entities.tick(); });
    tick_step("fishing", [&] { p.fishing.tick(); });
    tick_step("chunks", [&] { p.cubes.tick(); });
    tick_step("held items", [&] { p.players.broadcast_held_item_changes(); });
    tick_step("health", [&] { p.health.tick(TICK_SECONDS, ctx_.now()); });
    tick_step("sleep", [&] { p.sleep.tick(); });
    if (++since_keepalive_ >= options_.keepalive_ticks) {
        since_keepalive_ = 0;
        tick_step("keepalive", [&] { keepalive(); });
    }
    for (const auto& [id, player] : ctx_.players()) player->flush_inventory_resync();
    if (++since_saving_ >= SAVE_PLAYERS_TICKS) {
        since_saving_ = 0;
        tick_step("saving players", [&] { p.login.save_all(); });
    }
    p.cubes.on_tick_ended(machine_nanos() - began);
    ticks_++;
}

// Whether everybody is still there, how long their packets take, and what time and weather it is. The host is asked too, but never thrown out: he may
// only have been busy.
void Server::keepalive() {
    const int64_t now = ctx_.now();
    const Packet time = Packet::of(parts_->commands.time_sync()), weather = Packet::of(parts_->commands.weather_sync());
    for (const auto& [id, player] : ctx_.players()) {
        if (!player->is_local() && now - player->last_inbound_ns() > options_.silence_nanos) {
            log::info("Kicking " + player->username() + " (id " + std::to_string(id) + "): connection timed out.");
            player->disconnect();
            continue;
        }
        const int64_t nonce = next_nonce_++;
        player->mark_keepalive_sent(nonce, now);
        player->send(net::KeepAliveS2C{nonce, player->rtt_ms()});
        player->send(time, true);
        player->send(weather, true);
    }
}

// ---- what comes in ---------------------------------------------------------------------------------------------------------------------------------------

void Server::dispatch(const NetworkServer::Event& e) {
    switch (e.kind) {
        case NetworkServer::Kind::connect: parts_->login.connected(e.connection); break;
        case NetworkServer::Kind::packet:
            if (const auto player = e.connection->attachment<Player>()) packet(player, e.packet, options_.clock ? ctx_.now() : e.received_nanos);
            break;
        case NetworkServer::Kind::disconnect: parts_->login.disconnected(e.connection); break;
    }
}

void Server::packet(const PlayerRef& player, const Packet& p, int64_t received) {
    player->touch_inbound();
    if (!player->handshake_done()) {
        if (const auto* hello = p.as<net::HandshakeC2S>()) {
            parts_->login.handle_handshake(player, *hello);
        } else if (const auto* creation = p.as<net::CharacterCreationC2S>()) {
            parts_->login.handle_character_creation(player, *creation);
        }
        return;
    }
    // What somebody had who was taken over is another session's now: his last packets would spend it again.
    if (ctx_.player(player->player_id()) == player) play(player, p, received);
}

bool Server::is_combat_intent(const Packet& p) {
    // Lasting effects are none: an area he left behind goes on to report them while he reads his character sheet.
    return p.as<net::EntityDamageC2S>() || p.as<net::PlayerDamageC2S>() || p.as<net::EntityKnockbackC2S>() || p.as<net::ProjectileSpawnC2S>() || p.as<net::RuneCastC2S>()
           || p.as<net::DecoyCastC2S>();
}

void Server::play(const PlayerRef& player, const Packet& p, int64_t received) {
    // Before anybody decides about it: every sync from here on knows of it.
    if (const auto number = net::intent_number(p)) player->record_action_seq(*number);
    if (parts_->held.refuse(*player, p)) return;
    if (is_combat_intent(p)) player->commit_spends();
    if (!play_blocks(player, p, received) && !play_player(player, p, received) && !play_entities(*player, p)) play_rest(*player, p);
}

bool Server::play_blocks(const PlayerRef& player, const Packet& p, int64_t received) {
    BlockHandler& blocks = parts_->blocks;
    CubeHandler& cubes = parts_->cubes;
    if (const auto* change = p.as<net::BlockChangeC2S>()) {
        blocks.handle_block_change(player, *change, received);
    } else if (const auto* start = p.as<net::BlockBreakStartC2S>()) {
        blocks.handle_break_start(player, *start, received);
    } else if (const auto* snow = p.as<net::SnowLayerC2S>()) {
        blocks.handle_snow_layer(player, *snow);
    } else if (const auto* toggle = p.as<net::BlockToggleC2S>()) {
        blocks.handle_block_toggle(player, *toggle);
    } else if (const auto* wanted = p.as<net::CubeRequestC2S>()) {
        cubes.handle_cube_requests(*player, wanted->cubes);
    } else if (const auto* hashes = p.as<net::CubeHashesC2S>()) {
        cubes.handle_cube_hashes(*player, hashes->cubes, hashes->hashes);
    } else if (const auto* unloaded = p.as<net::CubeUnloadC2S>()) {
        cubes.handle_cubes_unloaded(*player, unloaded->cubes);
    } else if (const auto* ack = p.as<net::CubeAckC2S>()) {
        cubes.handle_cube_ack(*player, ack->processed_cubes, ack->processed_kib, ack->desired_cubes_per_tick);
    } else {
        return false;
    }
    return true;
}

bool Server::play_player(const PlayerRef& player, const Packet& p, int64_t received) {
    Player& sp = *player;
    Handlers& h = *parts_;
    if (const auto* state = p.as<net::PlayerStateC2S>()) {
        if (h.players.handle_player_state(sp, *state, received)) h.health.on_player_state(sp, state->flags, received);
    } else if (const auto* hit = p.as<net::PlayerDamageC2S>()) {
        h.health.handle_player_damage(sp, *hit);
    } else if (const auto* life = p.as<net::PlayerLifeC2S>()) {
        h.health.handle_life(sp, *life, received);
    } else if (const auto* look = p.as<net::PlayerAppearanceC2S>()) {
        h.appearance.handle(sp, *look, received);
    } else if (const auto* select = p.as<net::HotbarSelectC2S>()) {
        h.players.handle_hotbar_select(sp, *select);
    } else if (const auto* click = p.as<net::ContainerActionC2S>()) {
        h.players.handle_container_action(sp, *click);
    } else if (const auto* view = p.as<net::ContainerViewC2S>()) {
        h.containers.handle_container_view(sp, *view);
    } else if (const auto* craft = p.as<net::CraftC2S>()) {
        h.crafting.handle_craft(sp, *craft);
    } else if (const auto* drop = p.as<net::DropItemC2S>()) {
        h.players.handle_drop_item(sp, *drop);
    } else if (const auto* bite = p.as<net::ConsumeHeldC2S>()) {
        h.players.handle_consume_held(sp, *bite);
    } else if (p.as<net::InventoryResyncC2S>()) {
        sp.request_inventory_resync();
    } else if (const auto* rod = p.as<net::FishingRodC2S>()) {
        h.fishing.handle_rod_use(sp, *rod);
    } else if (const auto* prefs = p.as<net::PlayerPrefsC2S>()) {
        h.login.handle_player_prefs(sp, *prefs);
    } else if (const auto* distance = p.as<net::ViewDistanceC2S>()) {
        sp.set_view_distance_chunks(distance->chunks);
        sp.set_vertical_view_blocks(distance->vertical_blocks);
    } else {
        return false;
    }
    return true;
}

bool Server::play_entities(Player& sp, const Packet& p) {
    EntityHandler& entities = parts_->entities;
    if (const auto* hit = p.as<net::EntityDamageC2S>()) {
        entities.handle_entity_damage(sp, *hit);
    } else if (const auto* push = p.as<net::EntityKnockbackC2S>()) {
        entities.handle_entity_knockback(sp, *push);
    } else if (const auto* effect = p.as<net::EntityStatusEffectC2S>()) {
        entities.handle_entity_status_effect(sp, *effect);
    } else if (const auto* shear = p.as<net::EntityShearC2S>()) {
        entities.handle_entity_shear(sp, *shear);
    } else if (const auto* shot = p.as<net::ProjectileSpawnC2S>()) {
        entities.handle_projectile_spawn(sp, *shot);
    } else if (p.as<net::EntityResyncC2S>()) {
        if (sp.allow_resync()) {
            entities.on_peer_resync(sp);
            parts_->players.on_peer_resync(sp);
        }
    } else if (const auto* cast = p.as<net::RuneCastC2S>()) {
        const sbg_rune_cast told = told_of(*cast);
        if (sp.is_live_in_world()) rules_.ask(SBG_NO, rules_.h.rune_cast, sp.player_id(), &told);
    } else if (const auto* hold = p.as<net::RuneHoldC2S>()) {
        rules_.ask(SBG_NO, rules_.h.rune_hold, sp.player_id(), hold->cast_id, hold->holding ? 1 : 0);
    } else if (p.as<net::DecoyCastC2S>()) {
        if (sp.has_reported_position() && !sp.is_dead()) rules_.ask(SBG_NO, rules_.h.decoy, sp.player_id());
    } else if (const auto* action = p.as<net::VehicleActionC2S>()) {
        parts_->vehicles.handle_action(sp, *action);
    } else if (const auto* move = p.as<net::VehicleMoveC2S>()) {
        parts_->vehicles.handle_move(sp, *move);
    } else {
        return false;
    }
    return true;
}

bool Server::play_rest(Player& sp, const Packet& p) {
    if (const auto* line = p.as<net::ChatMessageC2S>()) {
        parts_->chat.handle_chat(sp, *line);
    } else if (const auto* time = p.as<net::TimeSetC2S>()) {
        parts_->commands.handle_time_set(sp, *time);
    } else if (const auto* cheats = p.as<net::CheatsSetC2S>()) {
        parts_->commands.handle_cheats_set(sp, *cheats);
    } else if (const auto* weather = p.as<net::WeatherSetC2S>()) {
        parts_->commands.handle_weather_set(sp, *weather);
    } else if (const auto* alive = p.as<net::KeepAliveC2S>()) {
        sp.answer_keepalive(alive->nonce, ctx_.now());
    } else if (p.as<net::DisconnectC2S>()) {
        sp.disconnect();
    } else {
        return false;  // nobody waits for it
    }
    return true;
}

}  // namespace stonebreak::server
