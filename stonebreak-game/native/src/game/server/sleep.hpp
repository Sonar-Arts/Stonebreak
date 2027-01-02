// Beds, and the night that is slept through. Who uses a bed at night lies down in it, and sleeps as long as he stays there unhurt. When everybody alive
// has slept for three seconds it is the next morning.
#pragma once

#include "game/server/context.hpp"
#include "game/world/positions.hpp"

#include <cstdint>
#include <functional>
#include <utility>
#include <vector>

namespace stonebreak::server {

// The rules, without a server.
class SleepCoordinator {
public:
    static constexpr int32_t FALL_ASLEEP_TICKS = 60;
    static constexpr double LEAVE_DISTANCE = 0.75;  // blocks from the middle of the bed's cell
    static constexpr int32_t SETTLE_TICKS = 40;     // his client still has to step there, and reports from before are on the way

    // `counts`: the night waits for him. It does not for the dead and for spectators.
    struct Body {
        int32_t id;
        double x, y, z;
        float health;
        bool counts;
    };
    enum class Use { fell_asleep, got_up, not_night };
    struct Tick {
        std::vector<int32_t> woken;
        bool morning;
    };

    static bool can_sleep_at(int64_t tick_of_day) { return tick_of_day >= SBG_DUSK; }
    static int64_t next_morning(int64_t ticks);
    static int32_t needed(const std::vector<Body>& bodies);

    Use use(const Body& body, const Pos& bed, int64_t tick_of_day);
    bool is_sleeping(int32_t player) const { return find(player) != nullptr; }
    int32_t sleeping() const { return static_cast<int32_t>(sleepers_.size()); }
    void remove(int32_t player);
    // On `morning` all who slept are in `woken`, and the caller sets the clock.
    Tick tick(const std::vector<Body>& bodies, int64_t tick_of_day, const std::function<bool(const Pos&)>& is_bed);

private:
    struct Sleeper {
        Pos bed;
        double x, y, z;
        float health;
        bool settled = false;
        int32_t waited = 0;
    };
    using Sleepers = std::vector<std::pair<int32_t, Sleeper>>;  // in the order they lay down
    const Sleeper* find(int32_t player) const;
    Sleeper* find(int32_t player) { return const_cast<Sleeper*>(std::as_const(*this).find(player)); }
    bool erase(int32_t player);

    Sleepers sleepers_;
    int32_t all_asleep_ = 0;  // ticks
};

class Sleep {
public:
    explicit Sleep(Context& ctx) : ctx_(ctx) {}
    Sleep(const Sleep&) = delete;
    Sleep& operator=(const Sleep&) = delete;

    void use_bed(Player& player, const Pos& bed);
    void tick();
    bool is_sleeping(int32_t player) const { return rules_.is_sleeping(player); }
    void left(const Player& player);  // he is gone: whoever sees him lie there has to know

private:
    std::vector<SleepCoordinator::Body> bodies() const;
    void announce_awake(int32_t player) const;
    void tell_all(const std::string& text) const;

    Context& ctx_;
    SleepCoordinator rules_;
};

}  // namespace stonebreak::server
