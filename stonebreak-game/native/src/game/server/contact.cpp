#include "game/server/contact.hpp"

#include "game/block_state.hpp"
#include "game/cells.hpp"
#include "game/facing.hpp"
#include "game/player/player.hpp"
#include "stonebreak/character.h"
#include "stonebreak/player.h"

#include <array>
#include <cmath>

namespace stonebreak::server {

namespace {

constexpr float kCactusSeconds = SBG_CACTUS_SECONDS;
constexpr float kSpikeSeconds = 0.1f;  // often enough that who walks into the points is caught at once
constexpr float kSpikeDamage = SBG_HEALTH_PER_HEART;
constexpr float kSpikeAcross = 4.0f;
constexpr float kSpikeUp = 1.5f;
constexpr auto kSpikeMargin = static_cast<double>(0.1f);  // who leans on the wall only shares its side
constexpr float kPointsSide = 0.45f;  // so far before the wall's middle a body's has to be; who stands beside or behind it is safe

// A multiple of `every` has gone by; what is over counts for the next one.
bool due(float& timer, float seconds, float every) {
    timer += seconds;
    if (timer < every) return false;
    timer = std::fmod(timer, every);
    return true;
}

std::array<double, 6> body_of(const living::Entity& e) {
    const auto half_x = static_cast<double>(e.s.width / 2), half_z = static_cast<double>(e.s.length / 2);
    return {e.s.x - half_x, e.s.y, e.s.z - half_z, e.s.x + half_x, e.s.y + static_cast<double>(e.s.height), e.s.z + half_z};
}

// From where it stands itself, so that nothing but the block's own push moves it.
bool hurt(living::Entity& e, float amount) {
    sbg_blow blow{};
    blow.amount = amount;
    blow.source = SBG_BY_SURROUNDINGS;
    blow.damage_type = SBG_UNTYPED;
    blow.weapon = SBG_BLOW_NO_WEAPON;
    blow.kind = SBG_KIND_ABILITY;
    blow.from_known = 1;
    blow.from_x = e.s.x;
    blow.from_y = e.s.y;
    blow.from_z = e.s.z;
    return e.hit(blow);
}

}  // namespace

std::optional<Vec3f> points_at(const World& world, const double box[6]) {
    const int64_t from[3] = {java::floor_long(box[0] - kSpikeMargin), java::floor_long(box[1]), java::floor_long(box[2] - kSpikeMargin)};
    const int64_t to[3] = {java::to_long(std::ceil(box[3] + kSpikeMargin)), java::to_long(std::ceil(box[4])), java::to_long(std::ceil(box[5] + kSpikeMargin))};
    const double x_middle = (box[0] + box[3]) * 0.5, z_middle = (box[2] + box[5]) * 0.5;
    for (int64_t x = from[0]; x < to[0]; ++x) {
        for (int64_t y = from[1]; y < to[1]; ++y) {
            for (int64_t z = from[2]; z < to[2]; ++z) {
                if (world.block({x, y, z}) != world.blocks().PALISADE) continue;
                const Text state = world.own_state({x, y, z});
                const auto turns = static_cast<size_t>(facing::of_turns(palisade::facing_of(state ? TextView(*state) : std::nullopt)));
                const Vec3f lean{static_cast<float>(facing::DX[turns]), 0, static_cast<float>(facing::DZ[turns])};
                const auto off_x = static_cast<float>(x_middle - (static_cast<double>(x) + 0.5)), off_z = static_cast<float>(z_middle - (static_cast<double>(z) + 0.5));
                if (off_x * lean.x + off_z * lean.z > kPointsSide) return lean;
            }
        }
    }
    return std::nullopt;
}

void Contact::tick(const World& world, living::Entities& entities, float seconds) {
    if (due(cactus_, seconds, kCactusSeconds)) {
        for (const living::Ref& e : entities.find(-1, true, nullptr, -1)) {
            if (e->alive() && player::touches_cactus(world.content(), Cells(world.cells()), body_of(*e).data())) hurt(*e, SBG_CACTUS_DAMAGE);
        }
    }
    if (due(spikes_, seconds, kSpikeSeconds)) {
        for (const living::Ref& e : entities.find(-1, true, nullptr, -1)) {
            if (!e->alive()) continue;
            const auto lean = points_at(world, body_of(*e).data());
            if (lean && hurt(*e, kSpikeDamage)) e->push(*lean, kSpikeAcross, kSpikeUp);
        }
    }
}

}  // namespace stonebreak::server
