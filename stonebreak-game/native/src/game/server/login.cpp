#include "game/server/login.hpp"

#include "game/items.hpp"
#include "game/java.hpp"
#include "game/saves/fields.hpp"
#include "game/saves/text.hpp"
#include "game/net/limits.hpp"
#include "game/net/names.hpp"
#include "game/net/world.hpp"
#include "game/server/appearance.hpp"
#include "game/server/commands.hpp"
#include "game/server/container_actions.hpp"
#include "game/server/entities.hpp"
#include "game/server/health.hpp"
#include "game/server/name_claims.hpp"
#include "game/server/player_inventory.hpp"
#include "game/server/players.hpp"
#include "game/server/sleep.hpp"
#include "game/server/vehicles.hpp"

#include <algorithm>
#include <utility>

namespace stonebreak::server {

namespace {

using saves::Fields;
using saves::PlayerRecord;
using std::chrono::steady_clock;

std::vector<uint8_t> bytes_of(std::string_view text) { return {text.begin(), text.end()}; }
std::string_view text_of(const std::vector<uint8_t>& bytes) { return {reinterpret_cast<const char*>(bytes.data()), bytes.size()}; }

template <class T>
bool done(const std::future<T>& f) {
    return f.wait_for(std::chrono::seconds(0)) == std::future_status::ready;
}

// "characterClass": "..." or null, whichever comes first.
std::optional<std::string_view> class_in(std::string_view text) {
    constexpr std::string_view kName = "\"characterClass\"";
    const auto past_space = [&](size_t i) {
        while (i < text.size() && saves::space(text[i])) i++;
        return i;
    };
    for (size_t at = text.find(kName); at != std::string_view::npos; at = text.find(kName, at + 1)) {
        size_t i = past_space(at + kName.size());
        if (i >= text.size() || text[i] != ':') continue;
        i = past_space(i + 1);
        const std::string_view rest = text.substr(std::min(i, text.size()));
        if (rest.starts_with("null")) return std::nullopt;
        if (const size_t end = rest.starts_with('"') ? rest.find('"', 1) : std::string_view::npos; end != std::string_view::npos) return rest.substr(1, end - 1);
    }
    return std::nullopt;
}

// Nothing when it is missing or fine.
std::optional<std::string> points_problem(const Fields& f, const char* key) {
    const auto digits = f.digits(key);
    if (!digits) return std::nullopt;
    const int32_t n = saves::to_int(*digits);
    return n < 0 || n > 1000 ? std::optional(std::string(key) + " out of range (0-1000), got " + std::to_string(n)) : std::nullopt;
}

}  // namespace

// ---- new characters ---------------------------------------------------------------------------------------------------------------------------------------

std::optional<std::string> problem_of_creation(const Builds& builds, std::string_view json) {
    if (json.empty()) return "empty character creation data";
    const std::string text = saves::repaired(json);
    const Fields f(text);
    try {
        constexpr int32_t kBudget = builds::CREATION_BUDGET, kMostAp = kBudget - 6, kMostScore = kBudget - 5;
        int32_t ap = 27;
        if (const auto digits = f.digits("remainingAp")) {
            ap = saves::to_int(*digits);
            if (ap < 0 || ap > kMostAp) return "remainingAp out of range (0-" + std::to_string(kMostAp) + "), got " + std::to_string(ap);
        }
        const auto scores = f.filled_list("abilityScores");
        if (!scores) return "missing abilityScores";
        const auto parts = java::split(*scores, ',');
        if (parts.size() != 6) return "abilityScores must have 6 values";
        int32_t sum = 0;
        for (const std::string_view part : parts) {
            const auto score = java::parse_int(java::trim(part));
            if (!score) return "abilityScores contains non-integer values";
            if (*score < 1 || *score > kMostScore) return "ability scores must be 1-" + std::to_string(kMostScore) + ", got " + std::to_string(*score);
            sum += *score;
        }
        // What a background adds the server adds itself, so there is no room for it here.
        if (sum + ap > kBudget) return "ability scores + remaining AP too high (" + std::to_string(sum + ap) + "), max is " + std::to_string(kBudget);
        for (const char* key : {"remainingCp", "remainingSp", "remainingFp"}) {
            if (auto wrong = points_problem(f, key)) return wrong;
        }
        if (!builds.known()) return std::nullopt;

        const character::Rules& rules = *builds.rules();
        if (const auto id = class_in(text); id && rules.find_class(*id) == nullptr) return "unknown class: " + std::string(*id);
        if (const auto id = f.any_text("background"); id && builds.background(*id) == nullptr) return "unknown background: " + std::string(*id);
        std::optional<std::string> wrong;
        saves::each_quoted(f.list("acquiredFeats").value_or(""), true, [&](std::string_view id) {
            if (!wrong && rules.find_feat(id) == nullptr) wrong = "unknown feat: " + std::string(id);
        });
        return wrong;
    } catch (const Error&) {
        return "malformed character data";  // a number that does not fit
    }
}

std::string background_of_creation(std::string_view json) {
    const std::string text = saves::repaired(json);
    return std::string(Fields(text).any_text("background").value_or("adventurer"));
}

PlayerRecord Login::usual_character() const { return *builds::fresh_character(*ctx_.builds, nullptr, std::nullopt, world_name(), ctx_.level().spawn()); }

bool Login::accept_character_creation(Player& player, std::string_view json) {
    std::optional<std::string> wrong = problem_of_creation(*ctx_.builds, json);
    std::optional<std::string> background;
    std::optional<PlayerRecord> fresh;
    if (!wrong) {
        background = background_of_creation(json);
        try {
            if (const auto creation = builds::normalize_creation(*ctx_.builds, PlayerRecord::read(json, saves::LocalTime::now()))) {
                fresh = builds::fresh_character(*ctx_.builds, &*creation, background, world_name(), ctx_.level().spawn());
            }
        } catch (const Error&) {  // refused like the others
        }
        if (!fresh) {
            wrong = "spends exceed the level-1 grants, a feat needs a higher level, or ability scores + remaining AP exceed the creation budget ("
                    + std::to_string(builds::CREATION_BUDGET) + ")";
        }
    }
    if (wrong) {
        if (!player.is_local()) {
            player.kick("Invalid character data: " + *wrong);
            return false;
        }
        log::warn("Host character creation refused (" + *wrong + "); starting from the default character.");
        background.reset();
        fresh = usual_character();
    }
    std::string echo = creation_echo(*fresh, background);
    seed_fresh(player, std::move(*fresh), background);
    player.set_appearance(ctx_.parts.appearance->from_creation(json, player.username()), true);
    player.creation_echo = std::move(echo);
    return true;
}

// What his client has to take on: with what the background gave.
std::string Login::creation_echo(const PlayerRecord& fresh, const std::optional<std::string>& background) const {
    character::Character echo(ctx_.builds->rules());
    take_record(echo, *ctx_.builds, fresh);
    echo.set_background(background.value_or("adventurer"));
    return echo.creation();
}

void Login::seed_fresh(Player& player, PlayerRecord fresh, const std::optional<std::string>& background) {
    PlayerInventory& inventory = player.inventory();
    inventory.clear();
    for (const sbg_rolled& s : items::starting(ctx_.content())) inventory.add(s.item, s.count);
    if (const sbg_background* from = ctx_.builds->background(background)) {
        for (int32_t i = 0; i < from->item_count; i++) inventory.add_stack(stacks::of(from->items[i]));
    }
    const std::array<double, 3> at = fresh.position;
    const std::array<float, 2> turned = fresh.rotation;
    const float health = fresh.health;
    player.accept_baseline(std::move(fresh));
    player.set_health(health);
    player.set_appearance(ctx_.parts.appearance->defaults(), false);
    player.seed_transform(at[0], at[1], at[2], turned[0], turned[1]);
}

// ---- what was saved ---------------------------------------------------------------------------------------------------------------------------------------

bool Login::seed(Player& player, const std::optional<std::string>& text) {
    if (!text || text->empty()) {
        seed_fresh(player, usual_character(), std::nullopt);
        return true;
    }
    try {
        seed_from(player, PlayerRecord::read(*text, saves::LocalTime::now()));
    } catch (const Error& e) {
        log::error("Failed to parse saved data for " + player.username() + ": " + e.what());
        if (!player.is_local()) return false;
        seed_fresh(player, usual_character(), std::nullopt);
    }
    return true;
}

void Login::seed_from(Player& player, const PlayerRecord& r) {
    const auto stacks_of = [](const std::vector<saves::SavedStack>& saved) {
        std::vector<ItemStack> out;
        for (const saves::SavedStack& s : saved) out.push_back({s.item, s.count, s.state});
        return out;
    };
    PlayerInventory& inventory = player.inventory();
    inventory.clear();
    inventory.load_from(stacks_of(r.slots));
    inventory.load_equipment(stacks_of(r.worn));
    inventory.select_hotbar_slot(r.hotbar);
    player.accept_baseline(r);
    auto look = ctx_.parts.appearance->from_save(r.look);
    const bool stored = look.has_value();
    player.set_appearance(look ? std::move(*look) : ctx_.parts.appearance->defaults(), stored);
    player.flight_enabled = r.flight;
    player.flying = r.flying;
    player.spectator = r.spectator;
    player.game_mode = r.game_mode;
    if (r.health <= 0.0f) {  // saved dead: he begins again at the spawn, as his client does
        player.set_health(player.compute_max_health());
        const Vec3d spawn = ctx_.level().spawn();
        player.seed_transform(spawn.x, spawn.y, spawn.z, r.rotation[0], r.rotation[1]);
    } else {
        player.set_health(r.health);
        player.seed_transform(r.position[0], r.position[1], r.position[2], r.rotation[0], r.rotation[1]);
    }
}

void Login::read_saved(const PlayerRef& player, int32_t id) {
    readings_.push_back({player, id, ctx_.level().saving().load_player(player->username()), {}, steady_clock::now() + LOAD_TIMEOUT});
}

// A file that is not there is a new player. One that could not be read now refuses him: taken for a new player, he would be written over it. One that
// makes no sense is put aside, and he begins anew.
std::optional<Login::Saved> Login::look_at(Reading& reading) {
    const std::string& name = reading.player->username();
    const bool late = steady_clock::now() >= reading.until;
    const auto refused = [](std::string_view why) { return Saved{{}, {}, std::string(why), {}}; };
    if (reading.aside.valid()) {
        if (!done(reading.aside)) return late ? std::optional(refused(UNREADABLE_SAVE)) : std::nullopt;
        try {
            std::string notice = "Your saved player data could not be read; it was kept as " + reading.aside.get().filename().string() + " and you start fresh.";
            log::warn(name + ": " + notice);
            return Saved{{}, std::move(notice), {}, {}};
        } catch (const std::exception& e) {
            log::error("Could not set aside " + name + "'s saved data: " + e.what());
            return refused(UNREADABLE_SAVE);
        }
    }
    if (!done(reading.text)) {
        if (!late) return std::nullopt;
        log::error("Failed to load saved data for " + name + ": it took too long");
        return refused(UNLOADABLE_SAVE);
    }
    std::optional<std::string> text;
    try {
        text = reading.text.get();
    } catch (const std::exception& e) {
        log::error("Failed to load saved data for " + name + ": " + e.what());
        return refused(UNLOADABLE_SAVE);
    }
    if (!text) return Saved{};
    try {
        std::optional<std::string> secret = PlayerRecord::read(*text, saves::LocalTime::now()).secret;
        return Saved{std::move(text), {}, {}, std::move(secret)};
    } catch (const Error& e) {
        log::error("Saved data for " + name + " is unreadable: " + e.what());
    }
    reading.aside = ctx_.level().saving().set_player_aside(name);
    reading.until = steady_clock::now() + SET_ASIDE_TIMEOUT;
    return std::nullopt;
}

bool Login::is_reading() const {
    return std::ranges::any_of(readings_, [](const Reading& r) { return r.aside.valid() ? !done(r.aside) : !done(r.text); });
}

void Login::poll() {
    // Whoever comes in may have to read again, which goes to the end.
    for (size_t left = readings_.size(), i = 0; left > 0; left--) {
        std::optional<Saved> saved = look_at(readings_[i]);
        if (!saved) {
            i++;
            continue;
        }
        const PlayerRef player = readings_[i].player;
        const int32_t id = readings_[i].id;
        readings_.erase(readings_.begin() + static_cast<std::ptrdiff_t>(i));
        try {
            complete(player, id, std::move(saved));
        } catch (const std::exception& e) {
            log::error("Tick task failed: " + std::string(e.what()));
        }
    }
}

// ---- coming in ---------------------------------------------------------------------------------------------------------------------------------------

void Login::connected(const std::shared_ptr<mason::host::ServerConnection>& connection) {
    const int32_t id = -next_provisional_++;
    connection->set_attachment(std::make_shared<Player>(ctx_, connection, id));
    log::info("Connection opened, provisional id " + std::to_string(id));
}

void Login::handle_handshake(const PlayerRef& player, const net::HandshakeC2S& hello) {
    // One for each connection, whatever became of it: a second would bring the same one in under another name.
    if (player->handshake_requested()) {
        log::info("Ignoring a repeated handshake on connection id " + std::to_string(player->player_id()));
        return;
    }
    player->mark_handshake_requested();
    const std::string who = std::to_string(player->player_id());
    if (hello.protocol_version != net::PROTOCOL_VERSION) {
        const std::string why = "Protocol mismatch (server=" + std::to_string(net::PROTOCOL_VERSION) + ", client=" + std::to_string(hello.protocol_version) + ")";
        log::info("Rejecting " + who + ": " + why);
        player->kick(why);
        return;
    }
    if (!player->is_local() && !net::valid_player_name(hello.username)) {
        log::info("Rejecting " + who + ": invalid name");
        player->kick("Invalid name. " + std::string(net::PLAYER_NAME_RULE));
        return;
    }
    player->set_username(hello.username);
    player->presented_secret = hello.client_secret;
    player->connection()->set_peer_methods(hello.compression_codecs);
    const int32_t id = net::stable_player_id(hello.username);
    // The host has no file of his own here; who takes over goes on from what the other one has, and who may not is refused without reading anything.
    if (player->is_local() || ctx_.player(id) != nullptr) {
        complete(player, id, std::nullopt);
    } else {
        read_saved(player, id);
    }
}

// Who has the name is asked again: somebody may have come in while his record was read.
void Login::complete(const PlayerRef& player, int32_t id, std::optional<Saved> saved) {
    if (!player->connected()) return;
    const std::string& name = player->username();
    bool handed_over = false;
    if (const PlayerRef existing = ctx_.player(id)) {
        if (const auto refusal = claims::takeover_refusal(*existing, *player)) {
            log::info("Refusing " + name + " (id " + std::to_string(id) + "): " + *refusal);
            player->kick(*refusal);
            return;
        }
        log::info(name + " \xE2\x80\x94 replacing the previous session of '" + existing->username() + "' (id " + std::to_string(id) + ").");
        persist_leaving(*existing);
        if (!player->is_local()) {
            // From memory: the file is being written right now, and may still have what he threw away since.
            if (auto text = hand_over(*existing)) {
                saved = Saved{std::move(text), {}, {}, existing->client_secret};
                handed_over = true;
            }
        }
        retire(*existing, *player);
    }
    if (!player->is_local()) {
        if (!handed_over && !saved) {  // the one he was to take over from left meanwhile, and was written down
            read_saved(player, id);
            return;
        }
        if (saved->refusal) {
            log::warn("Refusing " + name + ": " + *saved->refusal);
            player->kick(*saved->refusal);
            return;
        }
        player->saved_text = std::move(saved->text);
        player->join_notice = std::move(saved->notice);
        player->client_secret = claims::secret_for(player->presented_secret, saved->secret);
    }
    player->assign_player_id(id);
    ctx_.add(player);

    // Somebody new makes a character first. The host's client sends the one he made without being asked.
    const bool is_new = player->is_local() ? !ctx_.level().host_record() : !player->saved_text;
    if (is_new) {
        player->set_waiting_for_character_creation(true);
        if (!player->is_local()) player->send(net::NeedsCharacterCreationS2C{id, ctx_.level().seed()});
        log::info(name + " (id " + std::to_string(id) + ") \xE2\x80\x94 no saved data, waiting for character creation.");
        return;
    }
    welcome(player);
    log::info(name + " joined as id " + std::to_string(id));
}

void Login::retire(Player& existing, const Player& newcomer) {
    ctx_.remove(existing);
    ctx_.parts.containers->release_container_views(existing);
    gone(existing);
    ctx_.broadcast_except(newcomer, Packet::of(net::PlayerLeaveS2C{existing.player_id()}));
    existing.kick(newcomer.is_local() ? claims::HOST_NAME : std::string_view("You logged in from another location."));
}

// Nothing when there is nothing to go on from.
std::optional<std::string> Login::hand_over(Player& existing) {
    if (!can_be_saved(existing)) return std::nullopt;
    ctx_.parts.players->deposit_carried_to_inventory_or_world(existing);
    return record_of(existing, world_name()).text();
}

void Login::handle_character_creation(const PlayerRef& player, const net::CharacterCreationC2S& creation) {
    if (!player->waiting_for_character_creation() || !accept_character_creation(*player, text_of(creation.json))) return;
    player->set_waiting_for_character_creation(false);
    welcome(player);
    log::info(player->username() + " (id " + std::to_string(player->player_id()) + ") \xE2\x80\x94 character creation accepted.");
}

void Login::welcome(const PlayerRef& player) {
    Level& level = ctx_.level();
    const Vec3d spawn = level.spawn();
    const saves::WorldRecord world = level.record();
    net::WelcomeS2C w;
    w.player_id = player->player_id();
    w.world_seed = level.seed();
    w.generator_type = world.generator;
    w.terrain_scale = world.terrain_scale;
    w.climate_layout = world.climate;
    w.height_curve = world.height_curve;
    w.model_path = world.model;
    w.model_id = world.model_id;
    w.standard_shape = world.standard_shape;
    w.world_features = world.features;
    w.spawn_x = spawn.x;
    w.spawn_y = spawn.y;
    w.spawn_z = spawn.z;
    w.client_secret = player->client_secret.value_or("");
    player->send(std::move(w));
    player->send(ctx_.parts.commands->time_sync());
    player->send(ctx_.parts.commands->weather_sync());
    player->send(net::CheatsStateS2C{world.cheats});

    for (const auto& [id, other] : ctx_.players()) {
        if (id == player->player_id()) continue;
        const Vec3d at = other->has_reported_position() ? other->at() : spawn;
        player->send(net::PlayerJoinS2C{id, other->username(), at.x, at.y, at.z, AppearanceHandler::binary(other->appearance())});
    }
    ctx_.broadcast_except(*player, Packet::of(net::PlayerJoinS2C{player->player_id(), player->username(), spawn.x, spawn.y, spawn.z,
                                                                  AppearanceHandler::binary(player->appearance())}));
    player->mark_handshake_done();
    ctx_.parts.entities->on_peer_joined(*player);
    ctx_.parts.players->on_peer_joined(*player);
    send_initial_data(player);
    ctx_.parts.health->on_peer_joined(*player);
    ctx_.parts.appearance->on_peer_joined(*player);
}

void Login::send_initial_data(const PlayerRef& player) {
    std::optional<std::string> restore;
    if (player->creation_echo) {
        restore = player->creation_echo;  // it is his already
    } else {
        restore = player->is_local() ? std::nullopt : std::exchange(player->saved_text, std::nullopt);
        bool good = true;
        if (const auto& host = ctx_.level().host_record(); player->is_local() && host) {
            seed_from(*player, *host);
        } else {
            good = seed(*player, restore);
        }
        if (!good) {
            player->kick(UNREADABLE_SAVE);  // and he is not seeded: he would be written over what could not be read
            return;
        }
    }
    if (!player->is_local()) player->send(net::PlayerDataS2C{bytes_of(restore.value_or(""))});
    player->send(player->inventory_sync());
    player->mark_inventory_seeded();
    // The host is saved from here too, not from what his client believes.
    if (player->is_local()) {
        ctx_.level().saving().set_host([this, player]() -> std::optional<PlayerRecord> { return record_of(*player, world_name()); });
    }
    if (player->join_notice) player->tell(*std::exchange(player->join_notice, std::nullopt));
}

// ---- going ---------------------------------------------------------------------------------------------------------------------------------------

void Login::gone(Player& player) {
    ctx_.parts.entities->on_peer_left(player);
    ctx_.parts.vehicles->on_peer_left(player);
    ctx_.rules.tell(ctx_.rules.h.left, player.player_id());
}

void Login::disconnected(const std::shared_ptr<mason::host::ServerConnection>& connection) {
    const PlayerRef player = connection->attachment<Player>();
    if (!player) return;
    connection->set_attachment(nullptr);  // they hold each other
    // Somebody who was taken over has nothing to say here any more: the one with his number is another.
    const bool there = ctx_.player(player->player_id()) == player;
    ctx_.remove(*player);
    if (!there) return;
    persist_leaving(*player);
    ctx_.parts.containers->release_container_views(*player);
    ctx_.parts.sleep->left(*player);
    gone(*player);
    ctx_.broadcast(Packet::of(net::PlayerLeaveS2C{player->player_id()}));
    log::info("Player " + std::to_string(player->player_id()) + " (" + player->username() + ") left.");
}

// ---- writing down ---------------------------------------------------------------------------------------------------------------------------------------

// What is on his cursor goes back to him first, and to the ground where it has no room: a save has no cursor.
void Login::persist_leaving(Player& player) {
    if (!can_be_saved(player)) return;
    ctx_.parts.players->deposit_carried_to_inventory_or_world(player);
    save_player(player);
}

void Login::save_player(Player& player) {
    if (can_be_saved(player)) ctx_.level().saving().save_player(player.username(), record_of(player, world_name()).text());
}

void Login::save_all() {
    for (const auto& [id, player] : ctx_.players()) {
        try {
            save_player(*player);
        } catch (const std::exception& e) {  // the others are saved all the same
            log::error("Could not write down " + player->username() + ": " + e.what());
        }
    }
}

bool Login::save_all_last() {
    std::vector<std::shared_future<void>> written;
    bool all = true;
    for (const auto& [id, player] : ctx_.players()) {
        if (!can_be_saved(*player)) continue;
        try {
            ctx_.parts.players->deposit_carried_to_inventory_or_world(*player);
            written.push_back(ctx_.level().saving().save_player(player->username(), record_of(*player, world_name()).text()));
        } catch (const std::exception& e) {
            log::error("Could not write down " + player->username() + ": " + e.what());
            all = false;
        }
    }
    const auto until = steady_clock::now() + FLUSH_TIMEOUT;
    for (const std::shared_future<void>& one : written) {
        try {
            if (one.wait_until(until) != std::future_status::ready) throw Error("it took too long");
            one.get();
        } catch (const std::exception& e) {
            log::error("Timed out flushing remote player data: " + std::string(e.what()));
            all = false;
        }
    }
    return all;
}

// ---- reports of progress ---------------------------------------------------------------------------------------------------------------------------------------

// While his character sheet is open he may take back what he spends. The report that closes it is judged by the old floor, and then it is for good.
void Login::handle_player_prefs(Player& player, const net::PlayerPrefsC2S& report) {
    if (report.provisional) player.open_respec_window();
    try {
        judge(player, report);
    } catch (...) {
        if (!report.provisional) player.commit_spends();
        throw;
    }
    if (!report.provisional) player.commit_spends();
}

void Login::judge(Player& player, const net::PlayerPrefsC2S& report) {
    player.record_prefs_ack(report.seq);  // whatever comes of it, so that he knows this answer from older ones
    std::optional<PlayerRecord> candidate;
    try {
        if (!report.json.empty()) candidate = PlayerRecord::read(report.json, saves::LocalTime::now());
    } catch (const Error&) {  // as if there were none
    }
    if (!candidate) {
        refuse_prefs(player);
        return;
    }
    std::optional<PlayerRecord> accepted;
    if (const auto& baseline = player.progression_baseline()) {
        accepted = builds::normalize(*ctx_.builds, player.stats(), *baseline, player.spend_floor(), *candidate);
    }
    if (!accepted) {
        log::info("Refused prefs from " + player.username());
        refuse_prefs(player);
        return;
    }
    if (ctx_.cheats()) {
        player.flight_enabled = accepted->flight;
        player.flying = accepted->flying;
        player.spectator = accepted->spectator;
        player.game_mode = accepted->game_mode;
    }
    player.accept_baseline(std::move(*accepted));
    player.send_progression();
}

void Login::refuse_prefs(Player& player) {
    if (const auto& baseline = player.progression_baseline()) player.send(net::PlayerDataS2C{bytes_of(baseline->text())});
    player.send_progression();
}

}  // namespace stonebreak::server
