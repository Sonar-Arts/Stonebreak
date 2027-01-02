// Fishing: whose bobber is out, and what hangs on it when he reels in.
#pragma once

#include "game/living/entity.hpp"
#include "game/net/player.hpp"
#include "game/server/context.hpp"

#include <cstdint>
#include <map>

namespace stonebreak::server {

class FishingHandler {
public:
    static constexpr int64_t ROD_MIN_INTERVAL_NANOS = 250'000'000;  // each cast and each catch is a new entity for everybody near

    explicit FishingHandler(Context& ctx) : ctx_(ctx) {}
    FishingHandler(const FishingHandler&) = delete;
    FishingHandler& operator=(const FishingHandler&) = delete;

    // Reels in when his bobber is out, casts it otherwise. He gets his inventory in any case: his client changed the rod already.
    void handle_rod_use(Player& player, const net::FishingRodC2S& use);
    // Bobbers of who is gone or was carried off go, and a rod whose bobber is gone is reeled in.
    void tick();
    void on_session_end();

    living::Entity* active_bobber(const Player& player);  // null: none

private:
    struct Cast {
        PlayerRef owner;
        living::Ref bobber;
    };

    bool accept_use(const Player& player);
    bool cast(Player& player, const net::FishingRodC2S& use);
    void reel_in(Player& player, living::Entity& bobber);

    Context& ctx_;
    std::map<int32_t, Cast> casts_;
    std::map<int32_t, int64_t> last_use_;
};

}  // namespace stonebreak::server
