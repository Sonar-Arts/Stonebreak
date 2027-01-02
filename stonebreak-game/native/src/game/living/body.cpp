// An entity's body: making one, moving it through the world, and keeping it out of others and out of blocks.
#include "game/cells.hpp"
#include "game/java_math.hpp"
#include "game/living/entity.hpp"
#include "game/living/types.hpp"
#include "game/vehicles/seats.hpp"

#include <algorithm>
#include <cmath>
#include <cstdlib>
#include <string>

namespace stonebreak::living {

namespace {

constexpr float kAirResistance = 0.98f;
constexpr float kFriction = 0.95f;
// Half a block is walked up by everybody.
constexpr float kStep = 0.5f;

// Water holds a body up until this much of it is under. It rises no faster than the drift by that alone.
constexpr cp_integrator kForces = {kGravity, 5.0f, 0.55f, 1.2f, 2.2f, SBG_FLUID_WATER, 0, 0};

constexpr uint64_t kMultiplier = 0x5DEECE66DU, kMask = (uint64_t{1} << 48) - 1;

}  // namespace

Entity::Entity(const sbg_entity_desc& desc)
    : host_(abi::need(desc.host, "host of the entity")), place_(abi::need(desc.place, "place of the entity")), who_(desc.who),
      creature_((desc.as & SBG_AS_CREATURE) != 0), water_animal_((desc.as & SBG_AS_WATER_ANIMAL) != 0) {
    s.x = desc.x;
    s.y = desc.y;
    s.z = desc.z;
    s.scale_x = s.scale_y = s.scale_z = 1;
    s.type = desc.type;
    s.health = s.max_health = 10;
    s.width = s.height = s.length = 1;
    if (creature_) {
        const sbg_entity_type& t = type();
        s.health = s.max_health = t.max_health;
        s.move_speed = t.move_speed;
        s.width = t.width;
        s.height = t.height;
        s.length = t.length;
        s.leg_height = t.leg_height;
    }
    // A jump of 8.5 would come to 0.9 blocks: this clears a whole one, also from a stand.
    s.jump_velocity = 10.5f;
    s.max_step_up = kStep;
    s.damage_factor = 1;
    s.clip = -1;
    s.alive = 1;
    s.seat = s.network = s.owner = s.player = -1;
    s.chance = static_cast<int64_t>((static_cast<uint64_t>(desc.chance) ^ kMultiplier) & kMask);
}

const sbg_entity_type& Entity::type() const {
    const sbg_entity_type* const t = type_of(s.type);
    if (t == nullptr) throw Error("no type of entity has the number " + std::to_string(s.type));
    return *t;
}

// Steered speed is set anew every tick, so it is the steering that has to be slower in water, not the physics.
float water_slows(float submersion) { return 1.0f - (1.0f - 0.55f) * java::min(1, java::max(0, submersion)); }
float water_rise(float speed, float submersion, float seconds) { return cp_buoyancy_vy(speed, submersion, seconds, &kForces); }

int32_t Entity::next(int bits) {
    const uint64_t seed = (static_cast<uint64_t>(s.chance) * kMultiplier + 0xB) & kMask;
    s.chance = static_cast<int64_t>(seed);
    return static_cast<int32_t>(static_cast<int64_t>(seed) >> (48 - bits));
}
double Entity::next_double() {
    const int64_t high = static_cast<int64_t>(next(26)) << 27;
    return static_cast<double>(high + next(27)) * 0x1.0p-53;
}
float Entity::next_float() { return static_cast<float>(next(24)) / static_cast<float>(1 << 24); }
int32_t Entity::next_int(int32_t bound) {
    if (bound <= 0) throw Error("bound must be positive");
    int32_t r = next(31);
    const int32_t m = bound - 1;
    if ((bound & m) == 0) return static_cast<int32_t>((static_cast<int64_t>(bound) * r) >> 31);
    for (int32_t u = r;; u = next(31)) {
        r = u % bound;
        if (static_cast<int32_t>(static_cast<uint32_t>(u) - static_cast<uint32_t>(r) + static_cast<uint32_t>(m)) >= 0) return r;
    }
}

void Entity::set_clip(int32_t clip, bool once) {
    if (clip != s.clip) {
        s.clip = clip;
        s.clip_state_time = 0;
    }
    s.clip_once = once ? 1 : 0;
}

void Entity::slow(float seconds) {
    s.age += seconds;
    s.vx *= kAirResistance;
    s.vy *= kAirResistance;
    s.vz *= kAirResistance;
    if (s.on_ground != 0) {
        s.vx *= kFriction;
        s.vz *= kFriction;
    }
    if (std::fabs(s.vx) < 0.01f) s.vx = 0;
    if (std::fabs(s.vz) < 0.01f) s.vz = 0;
}

cp_body Entity::to_physics(const Origin& origin) const {
    cp_body b{};
    b.x = s.x - origin.x;
    b.y = s.y - origin.y;
    b.z = s.z - origin.z;
    b.vx = s.vx;
    b.vy = s.vy;
    b.vz = s.vz;
    b.half_x = s.width / 2.0f;
    b.half_z = s.length / 2.0f;
    b.below = s.leg_height;
    b.above = s.height;
    b.step_height = b.partial_step_height = s.max_step_up;
    b.mask = kCreatureMask;
    b.flags = CP_BODY_KEEP_VELOCITY | (s.on_ground != 0 ? CP_BODY_ON_GROUND : 0U);
    return b;
}

void Entity::from_physics(const cp_body& b, const Origin& origin) {
    put({b.x + origin.x, b.y + origin.y, b.z + origin.z});
    s.vx = b.vx;
    s.vy = b.vy;
    s.vz = b.vz;
    s.on_ground = (b.flags & CP_BODY_ON_GROUND) != 0 ? 1 : 0;
}

void Entity::step(float seconds) {
    cp_world* const physics = place_.physics();
    if (physics == nullptr) return;
    const Origin origin(physics);
    cp_body b = to_physics(origin);
    // What glides never sinks faster than its speed for that. The step adds gravity first, so it begins with what then comes to that speed.
    const float sink = s.glide_sink;
    const bool gliding = sink > 0 && s.on_ground == 0 && s.submersion <= 0;
    if (gliding) b.vy = java::max(b.vy, -sink - kGravity * seconds);
    cp_fluid_sample water{};
    if (cp_step(physics, &b, 1, seconds, &kForces, &water) != 1) {
        throw Error("cp_step: " + std::string(type().id) + " at " + java::to_string(s.x) + " " + java::to_string(s.y) + " " + java::to_string(s.z) + " with the speed " +
                    java::to_string(s.vx) + " " + java::to_string(s.vy) + " " + java::to_string(s.vz) + ": " + cp_last_error());
    }
    if (gliding && water.submersion <= 0) b.vy = java::max(b.vy, -sink);
    s.submersion = water.submersion;
    s.in_water = water.submersion > 0 ? 1 : 0;
    from_physics(b, origin);
}

void Entity::fly(float seconds, int32_t blocked[2]) {
    blocked[0] = blocked[1] = 0;
    cp_world* const physics = place_.physics();
    if (physics == nullptr) return;
    const Origin origin(physics);
    cp_body b = to_physics(origin);
    if (cp_move(physics, &b, seconds) != CP_OK) throw Error(std::string("cp_move: ") + cp_last_error());
    from_physics(b, origin);
    blocked[0] = (b.contacts & (CP_CONTACT_NEG_X | CP_CONTACT_POS_X | CP_CONTACT_NEG_Z | CP_CONTACT_POS_Z)) != 0 ? 1 : 0;
    blocked[1] = (b.contacts & (CP_CONTACT_GROUND | CP_CONTACT_CEILING)) != 0 ? 1 : 0;
}

bool Entity::blocked(const Vec3d& p) const {
    cp_world* const physics = place_.physics();
    if (physics == nullptr) return false;
    const Origin o(physics);
    const double half_w = s.width / 2.0f, half_l = s.length / 2.0f;
    const cp_aabb box = {p.x - half_w - o.x, p.y - s.leg_height - o.y, p.z - half_l - o.z, p.x + half_w - o.x, p.y + s.height - o.y, p.z + half_l - o.z};
    return cp_overlaps(physics, &box, kCreatureMask) == 1;
}

void Entity::box(double out[6]) const {
    const double half_w = s.width / 2.0f, half_l = s.length / 2.0f;
    out[0] = s.x - half_w;
    out[1] = s.y - s.leg_height;
    out[2] = s.z - half_l;
    out[3] = s.x + half_w;
    out[4] = s.y + s.height;
    out[5] = s.z + half_l;
}

bool Entity::touches(const Entity& other) const {
    if (this == &other || !alive() || !other.alive()) return false;
    double a[6], b[6];
    box(a);
    other.box(b);
    return a[0] < b[3] && a[3] > b[0] && a[1] < b[4] && a[4] > b[1] && a[2] < b[5] && a[5] > b[2];
}

void Entity::part(Entity& a, Entity& b) {
    const Vec3d pa = a.at(), pb = b.at();
    Vec3f away{static_cast<float>(pa.x - pb.x), 0, static_cast<float>(pa.z - pb.z)};
    float distance = away.length();
    if (distance < 0.1f) {  // one in the other: any way will do
        away.x = static_cast<float>(a.next_double() - 0.5);
        away.z = static_cast<float>(a.next_double() - 0.5);
        distance = away.length();
    }
    away = away.normalized();
    const float apart = (a.s.width + b.s.width) / 2.0f + 0.1f;
    away = away * (apart - distance);
    const auto half = static_cast<Vec3d>(away * 0.5f);
    const Vec3d to_a = pa + half, to_b = pb - half;
    if (!a.blocked(to_a)) a.put(to_a);
    if (!b.blocked(to_b)) b.put(to_b);
}

float Entity::measure_submersion() const {
    double feet = s.y;
    float height = s.height;
    if (creature_) {
        feet -= s.leg_height;
        height += s.leg_height;
    }
    cp_world* const physics = height <= 0 ? nullptr : place_.physics();
    if (physics == nullptr) return 0;
    cp_fluid_sample water{};
    if (cp_fluid_measure(physics, s.x, feet, s.z, height, 0, feet, height, SBG_FLUID_WATER, &water) != CP_OK) {
        throw Error(std::string("cp_fluid_measure: ") + cp_last_error());
    }
    return water.submersion;
}

ce_body Entity::body(bool with_model) const {
    ce_body b{};
    b.handle = s.handle;
    b.x = s.x;
    b.y = s.y;
    b.z = s.z;
    b.yaw = s.yaw;
    b.width = s.width;
    b.height = s.height;
    b.length = s.length;
    b.leg_height = creature_ ? s.leg_height : 0;
    b.hit_shape = CE_HIT_BODY;
    if (with_model && creature_ && model) {
        const auto& [low, high] = *model;
        b.hit_shape = CE_HIT_MODEL;
        b.hit_yaw = s.hit_yaw;
        b.hit_lift = s.lift;
        b.hit_min[0] = low.x;
        b.hit_min[1] = low.y;
        b.hit_min[2] = low.z;
        b.hit_max[0] = high.x;
        b.hit_max[1] = high.y;
        b.hit_max[2] = high.z;
        b.hit_scale[0] = s.scale_x;
        b.hit_scale[1] = s.scale_y;
        b.hit_scale[2] = s.scale_z;
    }
    return b;
}

// ---- Room for it ----------------------------------------------------------------------------------------------------------------------------

bool Entity::fits(const sbg_cells& from, const Vec3d& p) const {
    const Cells cells(&from);
    const float buffer = 0.1f;
    const double half_w = (s.width + buffer) / 2, half_l = (s.length + buffer) / 2;
    const auto floor = [](double v) { return java::floor_long(v); };
    const auto ceil = [](double v) { return java::to_long(std::ceil(v)); };
    const int64_t x0 = floor(p.x - half_w), x1 = ceil(p.x + half_w), z0 = floor(p.z - half_l), z1 = ceil(p.z + half_l);
    const auto empty = [&](int64_t y0, int64_t y1) {
        for (int64_t x = x0; x <= x1; ++x) {
            for (int64_t y = y0; y <= y1; ++y) {
                for (int64_t z = z0; z <= z1; ++z) {
                    if (cells.block(x, y, z) > 0) return false;  // 0 is air
                }
            }
        }
        return true;
    };
    return empty(floor(p.y), ceil(p.y + s.height)) && (!creature_ || empty(floor(p.y - s.leg_height), floor(p.y)));
}

void Entity::make_room(const sbg_cells& cells) {
    const Vec3d from = at();
    // Water is where a fish belongs, not a block to be pushed out of.
    if (water_animal_ && Cells(&cells).water(java::floor_long(from.x), java::floor_long(from.y), java::floor_long(from.z)) >= 0) return;
    if (fits(cells, from)) return;
    for (int radius = 1; radius <= 5; ++radius) {
        for (int dx = -radius; dx <= radius; ++dx) {
            for (int dy = -radius; dy <= radius; ++dy) {
                for (int dz = -radius; dz <= radius; ++dz) {
                    if (std::abs(dx) != radius && std::abs(dy) != radius && std::abs(dz) != radius) continue;
                    const Vec3d there{from.x + dx, from.y + dy, from.z + dz};
                    if (fits(cells, there)) {
                        put(there);
                        return;
                    }
                }
            }
        }
    }
    Vec3d above = from;
    for (int i = 0; i < 10; ++i) {
        above.y += 1.0;
        if (fits(cells, above)) {
            put(above);
            return;
        }
    }
}

}  // namespace stonebreak::living
