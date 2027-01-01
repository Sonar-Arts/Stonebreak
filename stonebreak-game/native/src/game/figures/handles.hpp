// What the handles of figures.h are.
#pragma once

#include "game/abi.hpp"
#include "game/figures/figures.hpp"
#include "game/figures/first_person.hpp"
#include "game/figures/worn.hpp"
#include "game/handle.hpp"

#include <memory>

struct sbg_mob_graph {
    std::shared_ptr<const stonebreak::MobGraph> graph;
};
struct sbg_player_graph {
    std::shared_ptr<const stonebreak::PlayerGraph> graph;
};
struct sbg_first_person {
    stonebreak::FirstPerson view;
};
struct sbg_worn {
    stonebreak::Worn worn;
};

// One of the three, and none when it is closed.
struct sbg_body {
    std::unique_ptr<stonebreak::MobBody> mob;
    std::unique_ptr<stonebreak::PlayerBody> player;
    std::unique_ptr<stonebreak::ClipBody> clips;

    stonebreak::GraphBody& graph() const {
        if (mob) return mob->graph();
        if (player) return player->graph();
        throw stonebreak::Error("the body is closed, or under no graph");
    }
};

namespace stonebreak::abi {

inline const Figure& figure_of(const sbg_figure* f) { return static_cast<const Figure&>(need(f, "figure")); }
inline std::shared_ptr<const Figure> shared(const sbg_figure* f) { return figure_of(f).shared_from_this(); }
inline Figures& figures_of(sbg_content* c) { return need(c, "content").figures; }

template <class T>
const T* kept(const std::shared_ptr<const T>& p) {
    if (!p) return nullptr;
    p->keep();
    return p.get();
}

// SBG_OK when `body` came to its end.
template <class Body>
int32_t done(const Body& body) noexcept {
    return guard(SBG_ERROR, [&] {
        body();
        return static_cast<int32_t>(SBG_OK);
    });
}

}  // namespace stonebreak::abi
