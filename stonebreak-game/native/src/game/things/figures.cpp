// Figures that somebody else moves: a caster's decoys, and players who play elsewhere.
#include "game/things/thing.hpp"

#include "game/java_math.hpp"

#include <cmath>

using namespace stonebreak;
using namespace stonebreak::things;

int32_t sbg_decoy_follow(sbg_entity* decoy, const double from[3], const double to[3], float degrees, float yaw) {
    return abi::guard(SBG_ERROR, [&] {
        sbg_entity& e = abi::need(decoy, "decoy");
        const auto way = static_cast<Vec3f>(doubles(&abi::need(to, "place")) - doubles(&abi::need(from, "place")));
        const double turn = java::to_radians(degrees);
        const auto cos = static_cast<float>(java::cos(turn)), sin = static_cast<float>(java::sin(turn));
        e.put(e.at() + static_cast<Vec3d>(Vec3f{way.x * cos - way.z * sin, way.y, way.x * sin + way.z * cos}));
        e.s.yaw = yaw + degrees;
        return SBG_OK;
    });
}

void sbg_pace_of(const sbg_entity* entity, float seconds, sbg_pace* pace) {
    if (entity == nullptr || pace == nullptr) return;
    const sbg_entity_state& s = entity->s;
    const auto dx = static_cast<float>(s.x - pace->x), dy = static_cast<float>(s.y - pace->y), dz = static_cast<float>(s.z - pace->z);
    pace->x = s.x;
    pace->y = s.y;
    pace->z = s.z;
    const bool passes = seconds > 0;
    pace->vx = passes ? dx / seconds : 0;
    pace->vy = passes ? dy / seconds : 0;
    pace->vz = passes ? dz / seconds : 0;
    pace->speed = passes ? static_cast<float>(std::sqrt(static_cast<double>(dx * dx + dz * dz))) / seconds : 0;
}
