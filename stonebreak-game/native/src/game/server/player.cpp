#include "game/server/player.hpp"

#include "game/net/chat.hpp"
#include "game/net/handshake.hpp"
#include "game/net/limits.hpp"
#include "game/server/appearance.hpp"
#include "game/server/combat.hpp"
#include "game/server/cube_view.hpp"
#include "game/server/player_inventory.hpp"
#include "game/vehicles/boat.hpp"
#include "mason/host/utf8.hpp"
#include "stonebreak/minds.h"
#include "stonebreak/options.h"

#include <algorithm>
#include <cmath>
#include <utility>

namespace stonebreak::server {

Player::Player(Context& ctx, Connection connection, int32_t number)
    : ctx_(ctx), connection_(std::move(connection)), id_(number), cube_view_(std::make_unique<PlayerCubeView>()), view_chunks_(std::min(SBG_DEFAULT_RENDER_DISTANCE, ctx.max_view)),
      view_blocks_(SBG_DEFAULT_VERTICAL_RENDER_DISTANCE), last_inbound_(ctx.now()), combat_(std::make_unique<CombatLimiter>()),
      inventory_(std::make_unique<PlayerInventory>(ctx.content())), stats_(std::make_unique<character::Character>(ctx.builds->rules())) {
    seen_changed();
}

Player::~Player() = default;

// ---- coming in ------------------------------------------------------------------------------------------------------------------------------------------

void Player::assign_player_id(int32_t id) {
    id_ = id;
    seen_changed();
}

void Player::mark_handshake_done() {
    handshake_done_ = true;
    seen_changed();
}

// ---- where he is ------------------------------------------------------------------------------------------------------------------------------------------

void Player::update_state(double x, double y, double z, float yaw, float pitch) {
    const int64_t now = ctx_.now();
    const float seconds = static_cast<float>(now - last_state_) / 1.0e9f;
    // Reports that are farther apart say nothing of how fast he is.
    if (last_state_ != 0 && seconds > 0.0f && seconds <= 0.5f) {
        const auto dx = static_cast<float>(x - at_.x), dz = static_cast<float>(z - at_.z);
        pace_ = static_cast<float>(std::sqrt(static_cast<double>(dx * dx + dz * dz))) / seconds;
    } else {
        pace_ = 0;
    }
    at_ = {x, y, z};
    yaw_ = yaw;
    pitch_ = pitch;
    last_state_ = now;
    seen_changed();
}

void Player::seed_transform(double x, double y, double z, float yaw, float pitch) {
    at_ = {x, y, z};
    yaw_ = yaw;
    pitch_ = pitch;
    seen_changed();
}

void Player::set_dead(bool dead) {
    dead_ = dead;
    seen_changed();
}

void Player::set_movement_flags(int16_t flags) {
    flags_ = flags;
    seen_changed();
}

float Player::movement_loudness() const {
    float sneaking = SBG_LOUD_STEALTH;
    if (const auto ask = ctx_.rules.h.stealth) ask(ctx_.rules.h.user, id_, &sneaking);
    return quieted(sbg_loud_movement(is_stealthed() ? 1 : 0, sneaking, is_sprinting() ? 1 : 0, pace_,
                                     net::player_flags::has(flags_, net::player_flags::DODGE_NOISE) ? 1 : 0));
}

float Player::stealth_skill() const {
    float sneaking = SBG_LOUD_STEALTH;
    const auto ask = ctx_.rules.h.stealth;
    return ask == nullptr ? 0.0f : ask(ctx_.rules.h.user, id_, &sneaking);
}

float Player::quieted(float loudness) const { return loudness * sbg_stealth_factor(stealth_skill()); }

// ---- seats ------------------------------------------------------------------------------------------------------------------------------------------

living::Entity* Player::seated_vehicle() const {
    const vehicles::Boat* boat = boarded_ ? vehicles::as_boat(boarded_.get()) : nullptr;
    return boat != nullptr && boat->alive() && boat->seat_of(id_) >= 0 ? boarded_.get() : nullptr;
}

living::Entity* Player::captor() const {
    living::Entity* by = captor_.get();
    return by != nullptr && by->alive() && by->seats && by->seats->captor() && by->seats->seat_naming(id_) >= 0 ? by : nullptr;
}

// ---- what he sees ------------------------------------------------------------------------------------------------------------------------------------------

void Player::set_view_distance_chunks(int32_t chunks) { view_chunks_ = std::clamp(chunks, SBG_MIN_RENDER_DISTANCE, std::max(SBG_MIN_RENDER_DISTANCE, ctx_.max_view)); }
void Player::set_vertical_view_blocks(int32_t blocks) { view_blocks_ = std::clamp(blocks, MIN_VERTICAL_VIEW, MAX_VERTICAL_VIEW); }

// ---- whether he is there ------------------------------------------------------------------------------------------------------------------------------------------

void Player::mark_keepalive_sent(int64_t nonce, int64_t now) {
    pending_nonce_ = nonce;
    keepalive_sent_ = now;
}

bool Player::answer_keepalive(int64_t nonce, int64_t now) {
    if (keepalive_sent_ == 0 || nonce != pending_nonce_) return false;
    rtt_ms_ = static_cast<int32_t>(std::min<int64_t>(INT32_MAX, (now - keepalive_sent_) / 1'000'000));
    keepalive_sent_ = 0;
    return true;
}

// ---- what he may do how often ------------------------------------------------------------------------------------------------------------------------------------------

bool Player::Window::take(int64_t now, int32_t most) {
    if (now - began > WINDOW_NS) {
        began = now;
        count = 0;
    }
    return ++count <= most;
}

bool Player::allow_resync() { return resyncs_.take(ctx_.now(), MAX_RESYNCS_PER_WINDOW); }
bool Player::allow_drop() { return drops_.take(ctx_.now(), MAX_DROPS_PER_WINDOW); }

// A death scatters all he has: no faster than he could throw it away.
bool Player::allow_claimed_death() {
    const int64_t now = ctx_.now();
    if (last_claimed_death_ && now - *last_claimed_death_ <= WINDOW_NS) return false;
    last_claimed_death_ = now;
    return true;
}

void Player::record_hit(int32_t network_id, int64_t now) {
    last_hit_ = network_id;
    last_hit_at_ = now;
}

// ---- his look ------------------------------------------------------------------------------------------------------------------------------------------

const character::Look& Player::appearance() const { return look_ ? *look_ : ctx_.parts.appearance->defaults(); }

void Player::set_appearance(character::Look look, bool stored) {
    look_ = std::move(look);
    look_stored_ = stored;
}

// ---- what he has ------------------------------------------------------------------------------------------------------------------------------------------

std::optional<int32_t> Player::take_held_item_change() {
    const int32_t held = inventory_->held_item_id();
    if (told_held_ == held) return std::nullopt;
    told_held_ = held;
    return held;
}

void Player::record_action_seq(int32_t seq) { last_action_ = std::max(last_action_, seq); }

net::InventorySyncS2C Player::inventory_sync() {
    owes_sync_ = false;
    return {inventory_->encode(), last_action_};
}

void Player::flush_inventory_resync() {
    if (owes_sync_) send(inventory_sync());
}

int32_t Player::slot_intent_ack(const Pos& pos) const {
    const auto it = slot_intents_.find(pos);
    return it == slot_intents_.end() ? 0 : it->second;
}

// ---- the block he mines ------------------------------------------------------------------------------------------------------------------------------------------

void Player::start_break(const Pos& pos, int64_t now) {
    break_target_ = pos;
    break_start_ = std::max(now, busy_until_);  // one block at a time, however early he says he is done
    hit_due_ = now;
}

void Player::finish_break(int64_t busy_until) {
    break_target_.reset();
    busy_until_ = std::max(busy_until_, busy_until);
}

// ---- what he is ------------------------------------------------------------------------------------------------------------------------------------------

void Player::set_health(float health) {
    vitals_.apply_max_health(compute_max_health());
    vitals_.set_health(health);
}

character::Character& Player::server_stats() {
    seen_changed();
    return *stats_;
}

namespace {

saves::Counts<int32_t> counts_of(const sbg_named_count* rows, int32_t count) {
    saves::Counts<int32_t> out;
    for (int32_t i = 0; i < count; i++) out.insert_or_assign(rows[i].name, rows[i].count);
    return out;
}

}  // namespace

void Player::accept_baseline(saves::PlayerRecord baseline) {
    baseline_ = std::move(baseline);
    if (!window_open_) floor_ = SpendFloor::of(*baseline_);
    take_record(*stats_, *ctx_.builds, *baseline_);
    seen_changed();
}

void Player::refresh_progression_baseline() {
    if (!baseline_) return;
    stats_->publish();
    saves::PlayerRecord r = *baseline_;
    const sbg_character_state& s = stats_->view().state;
    if (ctx_.builds->known()) {
        r.character = s.character == nullptr ? std::nullopt : std::optional<std::string>(s.character);
        r.class_order.emplace(s.classes, s.classes + s.class_count);
        r.ability_cp = counts_of(s.ranks, s.rank_count);
        r.skills = counts_of(s.skills, s.skill_count);
        r.feats.clear();
        for (int32_t i = 0; i < s.feat_count; i++) r.feats.emplace(s.feats[i]);
        std::copy_n(s.scores, r.scores.size(), r.scores.begin());
    }
    r.cp = s.talent_points;
    r.sp = s.skill_points;
    r.fp = s.feat_points;
    r.ap = s.score_points;
    r.level = s.level;
    r.xp = s.xp;
    accept_baseline(std::move(r));
}

void Player::commit_spends() {
    window_open_ = false;
    if (baseline_) floor_ = SpendFloor::of(*baseline_);
}

net::ProgressS2C Player::build_progression() const {
    const sbg_character_state& s = stats_->view().state;
    return {prefs_ack_, s.level, s.xp, s.talent_points, s.skill_points, s.feat_points, s.score_points};
}

// ---- to him ------------------------------------------------------------------------------------------------------------------------------------------

bool Player::send(const Packet& packet, bool droppable) { return connection_ != nullptr && connection_->send(packet, droppable); }

void Player::tell(std::string_view text) { send(net::ChatMessageS2C{id_, "Server", std::string(text)}); }

void Player::disconnect() {
    if (connection_) connection_->close();
}

// A reason longer than the packet takes is cut: one that cannot be sent would tell him nothing and leave him connected.
void Player::kick(std::string_view reason) {
    if (connection_) connection_->send_and_close(Packet::of(net::KickS2C{mason::host::first_units(std::string(reason), net::MAX_REASON)}));
}

// ---- what is saved ------------------------------------------------------------------------------------------------------------------------------------------

saves::PlayerRecord record_of(Player& player, const std::string& world) {
    player.refresh_progression_baseline();
    saves::PlayerRecord r;
    if (player.progression_baseline()) r = *player.progression_baseline();
    const auto saved = [](const ItemStack& s) { return s.empty() ? saves::SavedStack{} : saves::SavedStack{s.item, s.count, s.state}; };
    const PlayerInventory& inventory = player.inventory();
    const PlayerInventory::Slots slots = inventory.persisted_slots();
    r.slots.resize(slots.size());
    std::transform(slots.begin(), slots.end(), r.slots.begin(), saved);
    const PlayerInventory::Equipment worn = inventory.equipment_snapshot();
    r.worn.resize(worn.size());
    std::transform(worn.begin(), worn.end(), r.worn.begin(), saved);

    r.position = {player.x(), player.y(), player.z()};
    r.rotation = {player.yaw(), player.pitch()};
    r.health = player.health();
    r.flight = player.flight_enabled;
    r.flying = player.flying;
    r.spectator = player.spectator;
    r.game_mode = player.game_mode;
    r.hotbar = inventory.selected_hotbar_slot();
    r.saved = saves::LocalTime::now();
    r.world = world;
    r.secret = player.client_secret;
    r.look.reset();
    if (player.appearance_stored()) r.look = AppearanceHandler::json(player.appearance());
    r.vehicle.reset();
    if (const living::Entity* boat = player.seated_vehicle()) r.vehicle = {boat->s.x, boat->s.y, boat->s.z};
    return r;
}

}  // namespace stonebreak::server
