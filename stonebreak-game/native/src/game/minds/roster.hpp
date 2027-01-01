// The players of a world as its creatures know them.
#pragma once

#include "game/living/place.hpp"
#include "game/vec.hpp"
#include "stonebreak/minds.h"

#include <functional>
#include <memory>
#include <optional>
#include <vector>

namespace stonebreak::minds {

class Roster : public std::enable_shared_from_this<Roster> {
public:
    explicit Roster(const sbg_roster_host& host) : host_(host) {}
    Roster(const Roster&) = delete;
    Roster& operator=(const Roster&) = delete;

    void set(const sbg_seen* all, int32_t count) { rows_.assign(all, all + count); }

    std::optional<sbg_seen> nearest(const Vec3d& from);
    void within(const Vec3d& from, float radius, const std::function<void(const sbg_seen&)>& each);
    std::optional<sbg_seen> find(int32_t id, const Vec3d& from);
    bool sees(const living::Place* place, int32_t id, const Vec3d& from, const Vec3d& eye, bool through_leaves);

    bool hurt(int32_t id, const Vec3d& from, float amount, float knockback);
    bool hit_at(const Vec3d& at, float margin, const sbg_blow& blow, int32_t owner);
    bool ignite_at(const Vec3d& at, float margin, float seconds, float per_second);
    const sbg_roster_host& host() const { return host_; }

private:
    bool asks() const { return host_.nearest != nullptr; }
    void fresh();

    const sbg_roster_host host_;
    std::vector<sbg_seen> rows_;
    std::optional<int64_t> filled_at_;
};

// Whether an eye sees a point.
bool clear(const living::Place* place, const Vec3d& eye, const Vec3d& point, bool through_leaves);

}  // namespace stonebreak::minds

struct sbg_roster {
    std::shared_ptr<stonebreak::minds::Roster> roster;
};
