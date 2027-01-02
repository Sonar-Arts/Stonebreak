#include "game/server/sounds.hpp"

#include "game/server/player.hpp"

namespace stonebreak::server::sounds {

bool in_range(const Vec3d& listener, const Vec3d& at) {
    const double dx = at.x - listener.x, dy = at.y - listener.y, dz = at.z - listener.z;
    return dx * dx + dy * dy + dz * dz <= static_cast<double>(HEARING_RANGE * HEARING_RANGE);
}

net::SoundEventS2C of_block(int32_t block, std::string_view event, const Pos& cell) {
    // As floats, like the client says where a block is: far out the half is lost.
    const auto middle = [](int64_t at) { return static_cast<double>(static_cast<float>(at) + 0.5f); };
    return {net::SoundEventS2C::BLOCK, block, std::string(event), middle(cell.x), middle(cell.y), middle(cell.z)};
}

net::SoundEventS2C of_entity(int32_t type, std::string_view event, const Vec3d& at) {
    return {net::SoundEventS2C::ENTITY, type, std::string(event), at.x, at.y, at.z};
}

void send_near(const Context& ctx, const net::SoundEventS2C& sound, const Player* except) {
    send_near(ctx, Packet::of(sound), {sound.x, sound.y, sound.z}, except);
}

void send_near(const Context& ctx, const Packet& event, const Vec3d& at, const Player* except) {
    for (const auto& [number, player] : ctx.players()) {
        if (player.get() == except || !player->handshake_done() || player->last_state_ns() == 0) continue;
        if (in_range(player->at(), at)) player->send(event, true);
    }
}

}  // namespace stonebreak::server::sounds
