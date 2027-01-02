#include "game/server/fishing.hpp"

#include "game/server/player.hpp"
#include "game/server/player_inventory.hpp"
#include "stonebreak/things.h"

#include <cmath>
#include <optional>

namespace stonebreak::server {

namespace {

constexpr const char* kCast = "Cast";
constexpr const char* kReeledIn = "Reeled in";
constexpr float kCastFrom = 8.0f;  // blocks from where he stands: his client sends its camera

// The rod in his hand, to be changed in place; null: none.
ItemStack* held_rod(const Content& content, PlayerInventory& inventory) {
    ItemStack& held = inventory.slot(inventory.selected_hotbar_slot());
    return !held.empty() && held.item == content.items.FISHING_ROD ? &held : nullptr;
}

// Every rod that is cast; whether there was one.
bool reel_in_rods(const Content& content, PlayerInventory& inventory) {
    bool changed = false;
    for (int32_t i = 0; i < PlayerInventory::TOTAL_SLOTS; ++i) {
        ItemStack& s = inventory.slot(i);
        if (s.empty() || s.item != content.items.FISHING_ROD || s.state != kCast) continue;
        s.state = kReeledIn;
        changed = true;
    }
    return changed;
}

}  // namespace

void FishingHandler::handle_rod_use(Player& player, const net::FishingRodC2S& use) {
    ItemStack* const rod = held_rod(ctx_.content(), player.inventory());
    if (rod != nullptr && player.has_reported_position() && !player.is_dead() && accept_use(player)) {
        if (living::Entity* const out = active_bobber(player)) {
            reel_in(player, *out);
            rod->state = kReeledIn;
        } else if (cast(player, use)) {
            rod->state = kCast;
        }
    }
    player.send(player.inventory_sync());
}

void FishingHandler::tick() {
    for (auto it = casts_.begin(); it != casts_.end();) {
        Player& owner = *it->second.owner;
        living::Entity& bobber = *it->second.bobber;
        const bool here = ctx_.player(owner.player_id()).get() == &owner;
        if (here && bobber.alive() && !owner.is_constrained()) {
            ++it;
            continue;
        }
        bobber.s.alive = 0;
        if (here && reel_in_rods(ctx_.content(), owner.inventory())) owner.queue_inventory_sync();
        it = casts_.erase(it);
    }
}

void FishingHandler::on_session_end() {
    casts_.clear();
    last_use_.clear();
}

bool FishingHandler::accept_use(const Player& player) {
    const int64_t now = ctx_.now();
    const auto last = last_use_.find(player.player_id());
    if (last != last_use_.end() && now - last->second < ROD_MIN_INTERVAL_NANOS) return false;
    last_use_[player.player_id()] = now;
    return true;
}

living::Entity* FishingHandler::active_bobber(const Player& player) {
    const auto it = casts_.find(player.player_id());
    if (it == casts_.end()) return nullptr;
    living::Entity& bobber = *it->second.bobber;
    if (it->second.owner.get() != &player || !bobber.alive()) {
        bobber.s.alive = 0;
        casts_.erase(it);
        return nullptr;
    }
    return &bobber;
}

bool FishingHandler::cast(Player& player, const net::FishingRodC2S& use) {
    if (!std::isfinite(use.x) || !std::isfinite(use.y) || !std::isfinite(use.z) || !std::isfinite(use.dx) || !std::isfinite(use.dy) || !std::isfinite(use.dz)) return false;
    const Vec3f way{use.dx, use.dy, use.dz};
    if (!(way.length_squared() >= 1e-6f) || !std::isfinite(way.length_squared())) return false;  // too long to have a direction
    const auto ox = static_cast<float>(use.x - player.x()), oy = static_cast<float>(use.y - player.y()), oz = static_cast<float>(use.z - player.z());
    if (ox * ox + oy * oy + oz * oz > kCastFrom * kCastFrom) return false;
    const PlayerRef owner = ctx_.player(player.player_id());
    if (owner.get() != &player) return false;
    const living::Ref bobber = ctx_.level().bobber({use.x, use.y, use.z}, way.normalized(), player.player_id());
    if (!bobber) return false;
    casts_.insert_or_assign(player.player_id(), Cast{owner, bobber});
    return true;
}

void FishingHandler::reel_in(Player& player, living::Entity& bobber) {
    const living::Ref held(&bobber);
    const double angler[3] = {player.x(), player.y(), player.z()};
    float way[3] = {0, 0, 0};
    const int32_t item = sbg_bobber_catch(static_cast<sbg_entity*>(&bobber), &ctx_.handle, angler, nullptr, way);
    if (item == SBG_ERROR) throw Error(sbg_last_error());
    if (item != SBG_NONE) {
        ctx_.level().drop(bobber.at(), {item, 1, std::nullopt}, Vec3f{way[0], way[1], way[2]});
        if (item == ctx_.content().items.BASS) player.send(net::StatCreditS2C{net::StatCreditS2C::BASS_CAUGHT, 1});
    }
    bobber.s.alive = 0;
    casts_.erase(player.player_id());
}

}  // namespace stonebreak::server
