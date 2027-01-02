// The players as creatures know them: where they are, how loud, and what is done to one of them.
#pragma once

#include "game/minds/roster.hpp"
#include "game/server/context.hpp"

#include <cstdint>
#include <memory>

namespace stonebreak::server {

class PlayerLocator {
public:
    explicit PlayerLocator(Context& ctx);
    PlayerLocator(const PlayerLocator&) = delete;
    PlayerLocator& operator=(const PlayerLocator&) = delete;

    // For Level::set_roster. It asks this one, which has to outlive the level.
    const std::shared_ptr<minds::Roster>& roster() const { return roster_; }

    bool is_in_water(int32_t player) const;
    // Not who only watches, flies, plays creatively, sits in a boat, sleeps, is held already, dodges, or has just come back to life.
    bool can_seize(int32_t player) const;
    bool seize(int32_t player, int64_t captor);
    bool holds(int32_t player, int64_t captor) const;
    void release(int32_t player, int64_t captor);
    // His saving throw with dexterity.
    bool saves(int32_t player, int32_t dc);

private:
    struct Answers;

    bool hurt(int32_t player, const Vec3d& from, float amount, float knockback);
    bool hit(int32_t player, const sbg_blow& blow, int32_t owner);
    Player* live(int32_t number) const;  // null: not in the world, or dead
    void fill(sbg_roster& to) const;

    Context& ctx_;
    std::shared_ptr<minds::Roster> roster_;
};

// Creatures hear it.
void make_noise(const Context& ctx, const Vec3d& at, float loudness);

}  // namespace stonebreak::server
