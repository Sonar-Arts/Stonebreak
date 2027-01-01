// The player of this machine in a seat. To sit down is the server's to say: he asks, and sits once the boat's seats name him. To get out he does at
// once, and a seat that still names him a moment longer is not believed.
#pragma once

#include "game/vehicles/boat.hpp"

#include <optional>
#include <span>

namespace stonebreak::vehicles {

class Rider {
public:
    Rider() = default;
    Rider(const Rider&) = delete;
    Rider& operator=(const Rider&) = delete;

    void step(std::span<const Ref> all, const sbg_rider_now& now, float seconds, sbg_riding& out);
    void keys(int32_t keys);
    int32_t ask(Entity* boat);  // its number on the wire, or -1
    bool leave(sbg_riding& out);
    void resume(const std::optional<Vec3d>& at);
    bool escape();
    bool moved(const Vec3d& to);

    const Entity* boat() const { return boat_.get(); }
    const Entity* captor() const { return captor_.get(); }
    int32_t seat() const { return seat_; }

private:
    bool held(std::span<const Ref> all, int32_t me, float seconds, sbg_riding& out);
    void wait(std::span<const Ref> all, int32_t me, float seconds, sbg_riding& out);
    void sit(const sbg_rider_now& now, float seconds, sbg_riding& out);
    void stand_up(sbg_riding& out);
    Ref get_out();

    Ref boat_;
    int32_t seat_ = -1;
    Ref asked_;  // a boat the server was asked for
    float asked_age_ = 0;
    bool asked_for_saved_ = false;  // ... because he was saved in it: he waits for the answer where he is
    Ref left_;
    float left_age_ = 0;
    float oars_[2] = {0, 0};
    float since_report_ = 0;
    std::optional<Vec3d> saved_at_;
    float saved_age_ = 0;
    Ref captor_;
    Ref escaped_;
    float escaped_age_ = 0;
};

}  // namespace stonebreak::vehicles
