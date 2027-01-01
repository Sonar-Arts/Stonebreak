// What one creature notices of the players around it.
#pragma once

#include "game/living/entity.hpp"
#include "game/minds/noise.hpp"
#include "game/minds/roster.hpp"

#include <memory>
#include <optional>
#include <string_view>

namespace stonebreak::minds {

sbg_sharpness plain_sharpness();
void read_sharpness(std::string_view json, sbg_sharpness* out, int32_t* named);

class Senses {
public:
    Senses(living::Entity& self, const sbg_sharpness& sharpness, const sbg_senses_host* host, std::shared_ptr<Roster> roster, Noises* noises);
    Senses(const Senses&) = delete;
    Senses& operator=(const Senses&) = delete;

    const sbg_senses_state& values() const { return v_; }
    bool unaware() const { return v_.state == SBG_UNAWARE || v_.state == SBG_SUSPICIOUS; }

    void tick(float seconds);
    void attacked(const Vec3d* from);
    void told(const Vec3d& at, int32_t player);
    void show(int32_t state) { v_.state = state; }

private:
    struct Noticed {
        sbg_seen who{};
        float rate = -1, vision = 0, hearing = 0, light = 1, range = 0;
    };

    void look_around(float seconds);
    void weigh(const sbg_seen& who, std::optional<Noticed>& best) const;
    float listen(Vec3d& where);
    void decide(float seconds, bool saw, bool noticed);
    void become(int32_t state, bool by_shout);
    void shout();

    float vision(const sbg_seen& who, float distance, float light, float range) const;
    float range_at(float light) const;
    float beside(const Vec3d& p) const;
    bool sees(const Vec3d& p) const;
    float light_at(const Vec3d& p) const;
    float reach() const;
    std::optional<sbg_seen> in_sight() const;
    int32_t standing_at(const Vec3d& p) const;

    Roster* roster() const { return roster_ != nullptr ? roster_.get() : self_.place().roster(); }
    Noises* noises() const { return noises_ != nullptr ? noises_ : self_.place().noises(); }
    void remember(const Vec3d& p);

    living::Entity& self_;
    const sbg_sharpness sharp_;
    const sbg_senses_host host_;
    const std::shared_ptr<Roster> roster_;
    Noises* const noises_;

    sbg_senses_state v_{};
    float since_look_ = 0;
    float nothing_for_ = 0;
    float searching_left_ = 0;
    float hoarse_ = 0;
    std::optional<int64_t> heard_;  // nothing before its first look around
};

}  // namespace stonebreak::minds

struct sbg_senses {
    std::shared_ptr<stonebreak::minds::Senses> senses;
};
