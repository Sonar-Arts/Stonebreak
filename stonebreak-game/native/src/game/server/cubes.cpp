#include "game/server/cubes.hpp"

#include "game/error.hpp"
#include "game/java_math.hpp"
#include "game/server/player.hpp"
#include "game/world/cube_records.hpp"
#include "stonebreak/generation.h"

#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <limits>
#include <utility>

namespace stonebreak::server {

namespace {

constexpr int64_t kCube = 32;

// Work is measured by a real clock, whatever the clock of play does.
int64_t measured_nanos() { return std::chrono::duration_cast<std::chrono::nanoseconds>(std::chrono::steady_clock::now().time_since_epoch()).count(); }

bool within(const Player& player, const CubePos& c, int64_t margin) {
    const int64_t r = (int64_t{player.view_distance_chunks()} * 16 >> 5) + margin;
    const int64_t x = java::floor_long(player.x()) >> 5, z = java::floor_long(player.z()) >> 5;
    if (c.x > x + r || c.x < x - r || c.z > z + r || c.z < z - r) return false;  // a client may name any cube: the rest stays small
    const int64_t dx = c.x - x, dz = c.z - z;
    return dx * dx + dz * dz <= r * r;
}

}  // namespace

void CubeHandler::on_session_start() {
    tick_ = 0;
    ticked_ = false;
    installed_tick_.clear();
    changed_.clear();
    columns_.clear();
    dirty_columns_.clear();
    edited_.clear();
    last_edit_tick_.clear();
    encoded_.clear();
    hashes_.clear();
    centers_.clear();
}

// ---- What the level says ----------------------------------------------------------------------------------------------------------------------------

void CubeHandler::cube(int32_t what, const CubePos& at) {
    switch (what) {
        case SBG_CUBE_INSTALLED:
            installed_tick_[at] = tick_;
            dirty_columns_.put(column_of(at), {});
            encoded_.erase(at);
            hashes_.erase(at);
            if (ticked_) hold_revision(at);  // one that somebody has came back: it is the same, with another revision
            break;
        case SBG_CUBE_GONE:
            installed_tick_.erase(at);
            changed_.erase(at);
            encoded_.erase(at);
            hashes_.erase(at);
            last_edit_tick_.erase(at);
            break;
        case SBG_CUBE_CHANGED:
            changed_.put(at, {});
            dirty_columns_.put(column_of(at), {});
            break;
        default: break;
    }
}

// Who has the cube has it as it is now.
void CubeHandler::hold_revision(const CubePos& c) {
    const int64_t now = revision(c);
    for (const auto& [number, player] : ctx_.players()) {
        if (PlayerCubeView::Sent* s = player->cube_view().sent.find(c)) s->revision = now;
    }
}

void CubeHandler::on_replicated_edit(const Pos& at) {
    const CubePos c = at.cube();
    edited_.put(c, {});
    last_edit_tick_[c] = tick_;
    dirty_columns_.put(column_of(c), {});
}

void CubeHandler::after_deltas_flushed() {
    if (edited_.empty()) return;
    for (const auto& [c, nothing] : edited_) hold_revision(c);
    edited_.clear();
}

void CubeHandler::mark_cube_modified(const Pos& at) {
    if (!ticked_) return;
    const CubePos c = at.cube();
    for (const auto& [number, player] : ctx_.players()) {
        if (player->cube_view().holds(c)) player->cube_view().queue_resend(c);
    }
}

// ---- What clients say -------------------------------------------------------------------------------------------------------------------------------

void CubeHandler::handle_cube_requests(Player& player, const std::vector<CubePos>& cubes) {
    PlayerCubeView& v = player.cube_view();
    const int64_t now = ctx_.now();
    for (const CubePos& c : cubes) {
        if (!in_range(player, c)) continue;
        if (const PlayerCubeView::Sent* s = v.sent.find(c)) {
            if (tick_ - s->tick < RESEND_GUARD_TICKS) continue;
            if (!player.allow_resync()) continue;  // the client lost it
            v.drop_sent(c);
        } else if (!v.requested.has(c) && !player.allow_cube_request(now)) {
            return;  // it asks again
        }
        v.add_request(c, tick_);
    }
}

void CubeHandler::handle_cubes_unloaded(Player& player, const std::vector<CubePos>& cubes) {
    for (const CubePos& c : cubes) player.cube_view().forget(c);
}

void CubeHandler::handle_cube_ack(Player& player, int32_t cubes, int32_t kib, float desired_per_tick) {
    player.cube_view().on_ack(cubes, kib, java::clamp(desired_per_tick, MIN_RATE, player.is_local() ? LOCAL_MAX_RATE : REMOTE_MAX_RATE));
}

void CubeHandler::handle_cube_hashes(Player& player, const std::vector<CubePos>& cubes, const std::vector<int32_t>& hashes) {
    PlayerCubeView& v = player.cube_view();
    for (size_t i = 0; i < hashes.size() && i < cubes.size(); i++) {
        const CubePos& c = cubes[i];
        const PlayerCubeView::Sent* s = v.sent.find(c);
        if (s == nullptr || tick_ - s->tick < SENT_AUDIT_GRACE_TICKS) continue;
        const auto edit = last_edit_tick_.find(c);
        if (edit != last_edit_tick_.end() && tick_ - edit->second < AUDIT_GRACE_TICKS) continue;
        const std::optional<int32_t> ours = hash_of(c);
        if (!ours || *ours == hashes[i]) continue;
        // Made-up checksums must not buy cubes without end.
        if (player.allow_resync()) v.queue_resend(c);
    }
}

std::optional<int32_t> CubeHandler::hash_of(const CubePos& c) {
    const int64_t now = revision(c);
    if (const auto known = hashes_.find(c); known != hashes_.end() && known->second.revision == now) return known->second.hash;
    const auto bytes = encode_cube(ctx_.world().voxels(), c);
    if (!bytes) return std::nullopt;
    const auto hash = static_cast<int32_t>(crc32c(*bytes));
    hashes_[c] = {now, hash};
    return hash;
}

void CubeHandler::sync_state_names(Player& player) {
    PlayerCubeView& v = player.cube_view();
    const StateNames& states = ctx_.world().states();
    const int32_t count = states.count();
    while (v.state_names_sent < count) {
        net::BlockStateNamesS2C p;
        p.first_id = v.state_names_sent + 1;
        const int32_t last = std::min(count, v.state_names_sent + net::BlockStateNamesS2C::MAX_NAMES);
        for (int32_t n = p.first_id; n <= last; n++) p.names.emplace_back(states.name(n));
        player.send(Packet::of(std::move(p)));
        v.state_names_sent = last;
    }
}

// ---- A tick -----------------------------------------------------------------------------------------------------------------------------------------

void CubeHandler::tick() {
    const int64_t start = measured_nanos();
    try {
        stream_tick();
    } catch (...) {
        last_step_nanos_ = measured_nanos() - start;
        throw;
    }
    last_step_nanos_ = measured_nanos() - start;
}

void CubeHandler::stream_tick() {
    tick_++;
    ticked_ = true;
    refresh_dirty_columns();
    check_changed();
    const int64_t deadline = ctx_.now() + STREAM_BUDGET_NANOS;
    const bool tidy = (tick_ & 127) == 0;
    for (const auto& [number, player] : ctx_.players()) {
        PlayerCubeView& v = player->cube_view();
        refill_quota(*player, v);
        if (!player->has_reported_position()) continue;
        if (!v.join.begun) {
            v.join.begun = true;
            v.join.start_nanos = measured_nanos();
        }
        sync_state_names(*player);
        serve(*player, v, deadline);
        if (!v.join.complete && v.requested.empty() && v.cubes_sent_total() > 0 && v.in_flight_cubes() == 0) {
            v.join.complete = true;
            v.join.view_distance = player->view_distance_chunks();
        }
        if (tidy) forget_far_columns(*player, v);
    }
    if (tidy) prune_column_cache();
}

void CubeHandler::on_tick_ended(int64_t tick_nanos) {
    for (const auto& [number, player] : ctx_.players()) {
        PlayerCubeView::Join& j = player->cube_view().join;
        if (!j.begun || j.told) continue;
        j.longest_tick = std::max(j.longest_tick, tick_nanos);
        j.longest_step = std::max(j.longest_step, last_step_nanos_);
        if (!j.complete) continue;
        j.told = true;
        const auto ms = [](int64_t nanos) { return static_cast<double>(nanos) / 1e6; };
        char line[200];
        std::snprintf(line, sizeof line, "Join view complete for player %d: view %d, %d cubes in %.0f ms, longest tick %.1f ms (cube step %.1f ms)", number, j.view_distance,
                      j.cubes, ms(measured_nanos() - j.start_nanos), ms(j.longest_tick), ms(j.longest_step));
        log::info(line);
    }
}

void CubeHandler::refill_quota(const Player& player, PlayerCubeView& v) const {
    float rate = v.rate();
    if (std::isnan(rate)) rate = player.is_local() ? LOCAL_DEFAULT_RATE : REMOTE_DEFAULT_RATE;
    v.set_quota(std::min(v.quota() + rate, std::max(1.0f, rate)));
    if (v.ack_overdue(ACK_WATCHDOG_TICKS)) {
        log::warn("No cube ack from player " + std::to_string(player.player_id()) + " for " + std::to_string(ACK_WATCHDOG_TICKS) + " ticks - reopening its stream window.");
    }
}

bool CubeHandler::can_send(const Player& player, const PlayerCubeView& v) const {
    const bool local = player.is_local();
    return v.quota() >= 1 && v.in_flight_cubes() < (local ? LOCAL_WINDOW_CUBES : REMOTE_WINDOW_CUBES) &&
           v.in_flight_bytes() < (local ? LOCAL_WINDOW_BYTES : REMOTE_WINDOW_BYTES);
}

// A record that is another one now goes to everybody who has the old one.
void CubeHandler::refresh_dirty_columns() {
    for (const auto& [column, nothing] : dirty_columns_) {
        const auto old = columns_.find(column);
        if (old == columns_.end()) continue;  // nobody has it
        auto bytes = encode_column(ctx_.world().voxels(), column.x, column.z);
        if (!bytes) {
            columns_.erase(old);
            continue;
        }
        if (*bytes == *old->second.bytes) continue;
        old->second = {std::make_shared<const std::vector<uint8_t>>(std::move(*bytes)), ++column_version_};
        for (const auto& [number, player] : ctx_.players()) {
            if (player->cube_view().sent_columns.contains(column)) player->cube_view().column_resend.put(column, {});
        }
    }
    dirty_columns_.clear();
}

void CubeHandler::check_changed() {
    for (const auto& [c, nothing] : changed_) {
        const int64_t now = revision(c);
        for (const auto& [number, player] : ctx_.players()) {
            PlayerCubeView& v = player->cube_view();
            const PlayerCubeView::Sent* s = v.sent.find(c);
            if (s != nullptr && s->revision != now) v.queue_resend(c);
        }
    }
    changed_.clear();
}

// Finds what changed without anybody saying so.
void CubeHandler::sweep(PlayerCubeView& v) {
    if (v.sent.empty() || !revision_sweep_) return;
    if (v.sweep_index >= v.sweep.size()) {
        v.sweep.clear();
        for (const auto& [c, s] : v.sent) v.sweep.push_back(c);
        v.sweep_index = 0;
    }
    const size_t end = std::min(v.sweep.size(), v.sweep_index + SWEEP_PER_TICK);
    for (; v.sweep_index < end; v.sweep_index++) {
        const CubePos& c = v.sweep[v.sweep_index];
        const PlayerCubeView::Sent* s = v.sent.find(c);
        if (s == nullptr || edited_.has(c) || !ctx_.world().has_cube(c)) continue;
        if (revision(c) != s->revision) v.queue_resend(c);
    }
}

void CubeHandler::serve(Player& player, PlayerCubeView& v, int64_t deadline) {
    Batch batch{player, {}, 0};
    try {
        serve(batch, v, deadline);
    } catch (...) {
        flush(batch);  // what is in it counts as sent
        throw;
    }
    flush(batch);
}

void CubeHandler::serve(Batch& batch, PlayerCubeView& v, int64_t deadline) {
    const Player& player = batch.player;
    while (!v.column_resend.empty()) {
        const CubePos column = v.column_resend.take_first().first;
        if (v.sent_columns.contains(column)) ensure_column(batch, v, column, false);
    }

    sweep(v);
    while (!v.resend.empty() && can_send(player, v) && ctx_.now() < deadline) {
        const CubePos c = *v.poll_resend();
        if (!v.holds(c)) continue;
        if (const World::CubeRef cube = ctx_.world().cube(c)) add_cube(batch, v, *cube);
    }

    // What was asked for first, which was nearest then.
    int32_t scanned = 0;
    for (auto it = v.requested.begin(); it != v.requested.end() && scanned < MAX_REQUEST_SCAN && can_send(player, v) && ctx_.now() < deadline;) {
        scanned++;
        const auto [c, asked] = *it++;  // the entry may go
        if (!in_range(player, c)) {
            v.requested.erase(c);
            continue;
        }
        if (const World::CubeRef cube = ctx_.world().cube(c)) {
            if (!settled(c)) continue;
            v.requested.erase(c);
            add_cube(batch, v, *cube);
            continue;
        }
        if ((known_air(c) && ensure_column(batch, v, column_of(c), true)) || tick_ - asked > REQUEST_TTL_TICKS) v.requested.erase(c);
    }
}

bool CubeHandler::settled(const CubePos& c) const {
    const auto installed = installed_tick_.find(c);
    return installed == installed_tick_.end() || tick_ - installed->second >= SETTLE_TICKS || ctx_.level().column_ready(c.x, c.z);
}

bool CubeHandler::known_air(const CubePos& c) const {
    const auto range = top_range(ctx_.world().voxels(), c.x, c.z);
    return range && c.y * kCube >= range->most;
}

// The column's record, unless the player has it as it is; with `refresh` also when he got it a while ago, with `force` always. False: there is no
// such column here.
bool CubeHandler::ensure_column(Batch& batch, PlayerCubeView& v, const CubePos& column, bool refresh, bool force) {
    auto entry = columns_.find(column);
    if (entry == columns_.end()) {
        auto bytes = encode_column(ctx_.world().voxels(), column.x, column.z);
        if (!bytes) return false;
        entry = columns_.emplace(column, ColumnEntry{std::make_shared<const std::vector<uint8_t>>(std::move(*bytes)), ++column_version_}).first;
    }
    const auto held = v.sent_columns.find(column);
    if (!force && held != v.sent_columns.end() && held->second.version == entry->second.version && !(refresh && tick_ - held->second.tick > COLUMN_REFRESH_TICKS)) return true;
    batch.packet.columns.push_back({column.x, column.z, entry->second.bytes});
    batch.bytes += static_cast<int32_t>(entry->second.bytes->size()) + 24;
    v.sent_columns[column] = {entry->second.version, tick_};
    return true;
}

void CubeHandler::add_cube(Batch& batch, PlayerCubeView& v, const Cube& cube) {
    const CubePos c = cube.pos;
    // A client without a cube of this column may have let go of its record, without a word: it gets that again. With cubes but no record it takes all
    // above them for air, never asks for it, and falls through it.
    ensure_column(batch, v, column_of(c), false, !v.holds_in_column(c.x, c.z));
    const int64_t now = revision(c);  // before it is encoded: what changes meanwhile is sent again
    Encoded encoded{-1, nullptr};
    if (const Encoded* known = encoded_.find(c)) {
        encoded = *known;
        encoded_.erase(c);
        encoded_.put(c, encoded);
    }
    if (encoded.bytes == nullptr || encoded.revision != now) {
        auto bytes = encode_cube(ctx_.world().voxels(), c);
        if (!bytes) return;
        encoded = {now, std::make_shared<const std::vector<uint8_t>>(std::move(*bytes))};
        encoded_.put(c, encoded);
        if (encoded_.size() > ENCODE_CACHE) encoded_.take_first();
    }
    net::CubeDataS2C::Cube record{c, encoded.bytes, {}};
    for (auto& [cell, state] : cube.texts()) record.states.push_back({cell, state});
    const int32_t size = record.payload_bytes();
    batch.packet.cubes.push_back(std::move(record));
    batch.bytes += size;
    v.mark_sent(c, encoded.revision, tick_, size);
    if (!v.join.told) v.join.cubes++;
    if (batch.bytes >= BATCH_RAW_BYTES || batch.packet.cubes.size() >= static_cast<size_t>(BATCH_MAX_CUBES)) flush(batch);
}

void CubeHandler::flush(Batch& batch) const {
    if (batch.packet.columns.empty() && batch.packet.cubes.empty()) return;
    batch.player.send(Packet::of(std::exchange(batch.packet, {})));
    batch.bytes = 0;
}

bool CubeHandler::in_range(const Player& player, const CubePos& c) {
    return c.y >= SBG_MIN_Y / kCube && c.y < SBG_MAX_Y / kCube && within(player, c, 3);
}

void CubeHandler::forget_far_columns(const Player& player, PlayerCubeView& v) const {
    std::erase_if(v.sent_columns, [&](const auto& e) { return !within(player, e.first, COLUMN_FORGET_MARGIN); });
}

void CubeHandler::prune_column_cache() {
    std::unordered_set<CubePos, PositionHash> held;
    for (const auto& [number, player] : ctx_.players()) {
        for (const auto& [column, sent] : player->cube_view().sent_columns) held.insert(column);
    }
    std::erase_if(columns_, [&](const auto& e) { return !held.contains(e.first); });
    std::erase_if(last_edit_tick_, [&](const auto& e) { return tick_ - e.second > AUDIT_GRACE_TICKS; });
}

// ---- Where land is loaded ---------------------------------------------------------------------------------------------------------------------------

cv_center CubeHandler::center_for(const Player& player) {
    return Level::center({player.x(), player.y(), player.z()}, player.view_distance_chunks() * 16, player.vertical_view_blocks());
}

// The same shape the client plans with, so that what it asks for is there. Nobody anywhere: the level knows what stays then.
void CubeHandler::update_stream_centers() {
    std::vector<cv_center> centers;
    for (const auto& [number, player] : ctx_.players()) {
        if (player->has_reported_position()) centers.push_back(center_for(*player));
    }
    const auto same = [](const cv_center& a, const cv_center& b) {
        return a.x == b.x && a.y == b.y && a.z == b.z && a.radius_h == b.radius_h && a.radius_v == b.radius_v && a.band_below == b.band_below && a.band_above == b.band_above;
    };
    if (std::equal(centers.begin(), centers.end(), centers_.begin(), centers_.end(), same)) return;
    centers_ = centers;
    ctx_.level().set_centers(std::move(centers));
}

}  // namespace stonebreak::server
