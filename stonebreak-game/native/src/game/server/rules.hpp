// The rules of play that are scripts, for the rest of the server: sbg_rules_host with an answer for everything that is missing.
#pragma once

#include "game/error.hpp"
#include "game/net/entity.hpp"
#include "stonebreak/rules.h"

#include <optional>

namespace stonebreak::server {

// Good as long as the packet is.
inline sbg_rune_cast told_of(const net::RuneCastC2S& c) {
    return {c.cast_id, c.overloaded ? 1 : 0, {c.x, c.y, c.z}, {c.dx, c.dy, c.dz}, c.damage_mult, c.runes.data(), static_cast<int32_t>(c.runes.size()), 0};
}

class Rules {
public:
    Rules() = default;
    explicit Rules(const sbg_rules_host& host) : h(host) {}

    sbg_rules_host h{};  // as it was given; functions may be null

    // `otherwise` when nobody is there to answer. Throws when the answer is SBG_ERROR.
    template <class... P, class... A>
    int32_t ask(int32_t otherwise, int32_t (*function)(void*, P...), A... args) const {
        if (function == nullptr) return otherwise;
        const int32_t answer = function(h.user, args...);
        if (answer == SBG_ERROR) throw Error("the rules failed");
        return answer;
    }
    // Says something that the rules cannot prevent. That they fail at it is in the log, and no reason to stop half way.
    template <class... P, class... A>
    void tell(int32_t (*function)(void*, P...), A... args) const {
        if (function != nullptr && function(h.user, args...) == SBG_ERROR) log::error("The rules failed at something they were told");
    }
    template <class... P, class... A>
    bool yes(int32_t (*function)(void*, P...), A... args) const {
        return ask(SBG_NO, function, args...) == SBG_YES;
    }
};

}  // namespace stonebreak::server
