#include "game/server/sleep.hpp"

#include "game/block_state.hpp"
#include "game/net/player.hpp"
#include "game/net/world.hpp"
#include "game/server/commands.hpp"
#include "game/server/player.hpp"

#include <algorithm>

namespace stonebreak::server {

// ---- the rules -----------------------------------------------------------------------------------------------------------------------------------------

int64_t SleepCoordinator::next_morning(int64_t ticks) {
    const int64_t day = java::long_div(ticks, SBG_TICKS_PER_DAY);
    return std::min<int64_t>((day + 1) * SBG_TICKS_PER_DAY + SBG_DAWN, SBG_MAX_TICKS);
}

int32_t SleepCoordinator::needed(const std::vector<Body>& bodies) {
    return static_cast<int32_t>(std::count_if(bodies.begin(), bodies.end(), [](const Body& b) { return b.counts; }));
}

const SleepCoordinator::Sleeper* SleepCoordinator::find(int32_t player) const {
    const auto it = std::find_if(sleepers_.begin(), sleepers_.end(), [&](const auto& s) { return s.first == player; });
    return it == sleepers_.end() ? nullptr : &it->second;
}

bool SleepCoordinator::erase(int32_t player) {
    return std::erase_if(sleepers_, [&](const auto& s) { return s.first == player; }) > 0;
}

SleepCoordinator::Use SleepCoordinator::use(const Body& body, const Pos& bed, int64_t tick_of_day) {
    if (erase(body.id)) {
        all_asleep_ = 0;
        return Use::got_up;
    }
    if (!can_sleep_at(tick_of_day)) return Use::not_night;
    sleepers_.emplace_back(body.id, Sleeper{bed, static_cast<double>(bed.x) + 0.5, static_cast<double>(bed.y), static_cast<double>(bed.z) + 0.5, body.health});
    all_asleep_ = 0;
    return Use::fell_asleep;
}

void SleepCoordinator::remove(int32_t player) {
    if (erase(player)) all_asleep_ = 0;
}

SleepCoordinator::Tick SleepCoordinator::tick(const std::vector<Body>& bodies, int64_t tick_of_day, const std::function<bool(const Pos&)>& is_bed) {
    Tick out{{}, false};
    int32_t counting = 0;
    for (const Body& b : bodies) {
        if (b.counts) counting++;
        Sleeper* s = find(b.id);
        if (s == nullptr) continue;
        const double dx = b.x - s->x, dy = b.y - s->y, dz = b.z - s->z;
        const bool away = dx * dx + dy * dy + dz * dz > LEAVE_DISTANCE * LEAVE_DISTANCE;
        const bool left = away && (s->settled || s->waited >= SETTLE_TICKS);  // he was there and got up, or never came
        if (left || !b.counts || b.health < s->health || !is_bed(s->bed)) {
            erase(b.id);
            out.woken.push_back(b.id);
            continue;
        }
        s->health = std::max(s->health, b.health);  // who heals in his sleep can be hurt from there
        s->settled = s->settled || !away;
        if (away) s->waited++;
    }
    std::erase_if(sleepers_, [&](const auto& s) { return std::none_of(bodies.begin(), bodies.end(), [&](const Body& b) { return b.id == s.first; }); });

    const auto wake_all = [&] {
        for (const auto& s : sleepers_) out.woken.push_back(s.first);
        sleepers_.clear();
    };
    if (!can_sleep_at(tick_of_day)) wake_all();  // it is morning by itself, or somebody set the clock
    if (sleepers_.empty() || sleeping() < counting) {
        all_asleep_ = 0;
        return out;
    }
    if (++all_asleep_ < FALL_ASLEEP_TICKS) return out;
    all_asleep_ = 0;
    wake_all();
    out.morning = true;
    return out;
}

// ---- in a server -----------------------------------------------------------------------------------------------------------------------------------------

namespace {

SleepCoordinator::Body body_of(const Player& p) { return {p.player_id(), p.x(), p.y(), p.z(), p.health(), p.is_live_in_world() && !p.spectator}; }

}  // namespace

std::vector<SleepCoordinator::Body> Sleep::bodies() const {
    std::vector<SleepCoordinator::Body> out;
    for (const auto& [id, player] : ctx_.players()) out.push_back(body_of(*player));
    return out;
}

void Sleep::announce_awake(int32_t player) const { ctx_.broadcast(Packet::of(net::PlayerSleepS2C{player, false, 0, 0, 0, 0.0f})); }

void Sleep::tell_all(const std::string& text) const {
    for (const auto& [id, player] : ctx_.players()) {
        if (player->handshake_done()) player->tell(text);
    }
}

void Sleep::use_bed(Player& player, const Pos& bed) {
    const SleepCoordinator::Body body = body_of(player);
    if (!body.counts) return;
    switch (rules_.use(body, bed, ctx_.level().clock().ticks() % SBG_TICKS_PER_DAY)) {
        case SleepCoordinator::Use::not_night: player.tell("You can only sleep at night."); break;
        case SleepCoordinator::Use::got_up:
            announce_awake(player.player_id());
            player.tell("You get out of bed.");
            break;
        case SleepCoordinator::Use::fell_asleep: {
            // The front of a bed is its foot: he lies turned that way.
            const int32_t facing = state::facing(ctx_.world().state(bed));
            const auto yaw = static_cast<float>((facing == SBG_NONE ? facing::NORTH : facing) * 90);
            ctx_.broadcast(Packet::of(net::PlayerSleepS2C{player.player_id(), true, static_cast<int32_t>(bed.x), static_cast<int32_t>(bed.y), static_cast<int32_t>(bed.z), yaw}));
            player.tell("You lie down. Use the bed again or walk away to get up.");
            tell_all(player.username() + " is sleeping (" + std::to_string(rules_.sleeping()) + "/" + std::to_string(SleepCoordinator::needed(bodies())) + ").");
            break;
        }
    }
}

void Sleep::tick() {
    if (rules_.sleeping() == 0) return;
    WorldClock& clock = ctx_.level().clock();
    const World& world = ctx_.world();
    const int32_t bed = ctx_.content().blocks.BED;
    const SleepCoordinator::Tick now = rules_.tick(bodies(), clock.ticks() % SBG_TICKS_PER_DAY, [&](const Pos& p) { return world.block_there(p) == bed; });
    for (const int32_t id : now.woken) announce_awake(id);
    if (now.morning) {
        clock.set(SleepCoordinator::next_morning(clock.ticks()));
        ctx_.broadcast(Packet::of(ctx_.parts.commands->time_sync()));
        tell_all("Everyone slept through the night. Good morning.");
        log::info("Night slept through: world time " + std::to_string(clock.ticks()));
        return;
    }
    for (const int32_t id : now.woken) {
        if (const PlayerRef player = ctx_.player(id)) player->tell("You wake up.");
    }
}

void Sleep::left(const Player& player) {
    if (!rules_.is_sleeping(player.player_id())) return;
    rules_.remove(player.player_id());
    announce_awake(player.player_id());
}

}  // namespace stonebreak::server
