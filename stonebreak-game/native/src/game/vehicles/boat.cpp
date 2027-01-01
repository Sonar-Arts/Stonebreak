#include "game/vehicles/boat.hpp"

#include "game/handle.hpp"
#include "game/java.hpp"
#include "game/java_math.hpp"

#include <cmath>
#include <limits>

namespace stonebreak::vehicles {

namespace {

// Forward at full pull, blocks a second squared. With the drag it comes to about 5 blocks a second.
constexpr float kPush = 6.5f;
constexpr float kWaterDrag = 1.3f;
constexpr float kLandDrag = 6.0f;
// What is left of a stroke on land.
constexpr float kOnLand = 0.15f;
// More or less of a push for each point of strength over or under 10.
constexpr float kPowerForStrength = 0.05f;
constexpr float kTurn = 75.0f;  // degrees a second with one oar
// A spring holds the hull at its waterline.
constexpr float kSpring = 35.0f;
constexpr float kDamping = 7.0f;
// It falls slower than a body: it is light and broad.
constexpr float kFall = -20.0f;

// What collides is as broad as the hull both ways, so that it stays the same when the boat turns: a bow may hang over a bank, but never wedges.
constexpr float kHalf = 1.4f / 2.0f;
constexpr float kHigh = 0.5f;
constexpr float kGap = 1.0e-3f;

// Another hit counts after this.
constexpr float kHitSeconds = 0.25f;
// A tick's own part of `speed`: a rowed boat comes in steps, as it is reported.
constexpr float kSmooth = 0.2f;

// The tops of the thwart and of the seat in the stern, in the model.
constexpr Vec3f kSeats[SBG_BOAT_SEATS] = {{0, 0.406f, -0.25f}, {0, 0.406f, 0.84f}};
// The hull where it is hit: bow, stern, beam and gunwale.
constexpr float kLow[3] = {-0.75f, -0.15f, -1.9f};
constexpr float kTop[3] = {0.75f, 0.65f, 1.25f};

class BoatSeats final : public Seats {
public:
    explicit BoatSeats(Boat& boat) : Seats(boat, SBG_BOAT_SEATS, false), boat_(boat) {}
    bool invites() const override { return boat_.free(SBG_BOAT_STERN); }
    bool take(Entity& creature) override { return boat_.take(creature); }
    void forget() override { boat_.forget(); }

protected:
    sbg_seat where(int32_t seat) const override {
        const Vec3f off = turned(kSeats[seat], boat_.s.yaw);
        return {boat_.s.x + off.x, boat_.s.y + off.y, boat_.s.z + off.z, boat_.s.yaw, 0};  // both look to the bow
    }

private:
    Boat& boat_;
};

// How high the block in a cell is under the hull's box.
float height_at(const World& world, int64_t x, int64_t y, int64_t z, double min_x, double min_z, double max_x, double max_z) {
    const int32_t id = world.block({x, y, z});
    if ((world.rules(id) & SBG_SHAPED) == 0) return world.content().block(id)->height;
    return world.handle().shapes.height(Cells(world.cells()), x, y, z, min_x, min_z, max_x, max_z);
}

// The highest top between two heights under a hull.
std::optional<double> floor_under(const World& world, double x, double low, double high, double z) {
    const double min_x = x - kHalf, max_x = x + kHalf, min_z = z - kHalf, max_z = z + kHalf;
    std::optional<double> best;
    for (int64_t bx = java::floor_long(min_x); bx <= java::floor_long(max_x - kGap); ++bx) {
        for (int64_t bz = java::floor_long(min_z); bz <= java::floor_long(max_z - kGap); ++bz) {
            for (int64_t by = java::floor_long(low); by <= java::floor_long(high); ++by) {
                const float h = height_at(world, bx, by, bz, static_cast<float>(min_x), static_cast<float>(min_z), static_cast<float>(max_x), static_cast<float>(max_z));
                const double top = static_cast<float>(by) + h;
                if (h > 0 && top >= low && top <= high + kGap && (!best || top > *best)) best = top;
            }
        }
    }
    return best;
}

cp_fluid_sample water_around(const living::Place& place, double x, double feet, double z, float height, float half) {
    cp_fluid_sample water{};
    cp_world* const physics = place.physics();
    if (physics != nullptr && cp_fluid_measure(physics, x, feet, z, height, half, feet, height, SBG_FLUID_WATER, &water) != CP_OK) {
        throw Error(std::string("cp_fluid_measure: ") + cp_last_error());
    }
    return water;
}

}  // namespace

Vec3f turned(const Vec3f& v, float yaw) {
    const double angle = java::to_radians(yaw);
    const auto cos = static_cast<float>(java::cos(angle)), sin = static_cast<float>(java::sin(angle));
    return {v.x * cos + v.z * sin, v.y, -v.x * sin + v.z * cos};
}

float power_of(int32_t strength) { return java::min(SBG_BOAT_MOST_POWER, 1.0f + kPowerForStrength * static_cast<float>(strength - 10)); }

// From a block under it to two over it: one that was dragged under comes up again.
std::optional<double> water_at(const living::Place& place, double x, double y, double z) {
    constexpr float kSpan = 3.0f;
    const double feet = y - 1.0;
    const float part = water_around(place, x, feet, z, kSpan, 0).submersion;
    if (part <= 0) return std::nullopt;
    return feet + part * kSpan;
}

bool hull_blocked(const World& world, double x, double y, double z) {
    const double min_x = x - kHalf, max_x = x + kHalf, min_z = z - kHalf, max_z = z + kHalf;
    const double min_y = y + kGap, max_y = y + kHigh;
    for (int64_t bx = java::floor_long(min_x); bx <= java::floor_long(max_x - kGap); ++bx) {
        for (int64_t bz = java::floor_long(min_z); bz <= java::floor_long(max_z - kGap); ++bz) {
            for (int64_t by = java::floor_long(min_y); by <= java::floor_long(max_y); ++by) {
                const float h = height_at(world, bx, by, bz, min_x, min_z, max_x, max_z);
                if (h > 0 && min_y < static_cast<float>(by) + h && max_y > static_cast<double>(by)) return true;
            }
        }
    }
    return false;
}

std::optional<Vec3d> spot_on(const living::Place& place, int64_t x, int64_t y, int64_t z) {
    const World* const world = place.world();
    if (world == nullptr) return std::nullopt;
    const double mid_x = static_cast<double>(x) + 0.5, mid_z = static_cast<double>(z) + 0.5, top = static_cast<double>(y) + 1.0;
    if (world->block({x, y, z}) == world->blocks().WATER) {
        return Vec3d{mid_x, water_at(place, mid_x, static_cast<double>(y) + 0.5, mid_z).value_or(top) - kWaterline, mid_z};
    }
    if (hull_blocked(*world, mid_x, top, mid_z)) return std::nullopt;
    return Vec3d{mid_x, top, mid_z};
}

Vec3d beside(const Boat& boat) {
    const Vec3d at = boat.at();
    if (const World* const world = boat.place().world()) {
        for (const float side : {-1.4f, 1.4f}) {
            const Vec3d spot = at + static_cast<Vec3d>(turned({side, 0.6f, 0}, boat.s.yaw));
            const Pos feet{java::floor_long(spot.x), java::floor_long(spot.y), java::floor_long(spot.z)};
            if (!world->solid(world->block(feet)) && !world->solid(world->block({feet.x, feet.y + 1, feet.z}))) return spot;
        }
    }
    return {at.x, at.y + kHigh + 0.1, at.z};
}

Boat* as_boat(Entity* e) { return dynamic_cast<Boat*>(e); }
Boat& boat_of(Entity& e) {
    Boat* const boat = as_boat(&e);
    if (boat == nullptr) throw Error("it is no boat");
    return *boat;
}
const Boat& boat_of(const Entity& e) {
    const Boat* const boat = dynamic_cast<const Boat*>(&e);
    if (boat == nullptr) throw Error("it is no boat");
    return *boat;
}

// ---- The boat -------------------------------------------------------------------------------------------------------------------------------

Boat::Boat(const sbg_entity_desc& desc, float yaw) : sbg_entity(desc), last_(at()) {
    s.type = SBG_DINGHY;
    const sbg_entity_type& t = type();
    s.width = t.width;
    s.height = t.height;
    s.length = t.length;
    s.health = s.max_health = SBG_BOAT_HITS;
    s.yaw = yaw;
    b.since_hit = kHitSeconds;
    b.player[0] = b.player[1] = -1;
    seats = std::make_unique<BoatSeats>(*this);
}

void Boat::restored(const saves::EntityRecord& from) {
    put({from.position[0], from.position[1], from.position[2]});
    last_ = at();
    s.yaw = from.rotation[1];
    set_hits(java::round(SBG_BOAT_HITS - from.health));
    s.age = from.age;
    blobs = from.blobs.text();
}

int32_t Boat::tick(float seconds) {
    s.age += seconds;
    b.since_hit += seconds;
    // Whoever rows it moves it himself.
    if (b.player[SBG_BOAT_ROWER] < 0) {
        b.left = b.right = 0;
        row(0, 0, 1, seconds);
    }
    if (seconds > 0) {
        const auto way = static_cast<float>(java::hypot(s.x - last_.x, s.z - last_.z));
        b.speed += (way / seconds - b.speed) * kSmooth;
        last_ = at();
    }
    return SBG_LIVED_MOVED;
}

void Boat::oars(float left, float right) {
    b.left = oar(left);
    b.right = oar(right);
}

// The oars are all that drives it: their mean pulls it along, their difference turns it.
void Boat::row(float left, float right, float power, float seconds) {
    const World* const world = place().world();
    if (world == nullptr || seconds <= 0) return;
    const std::optional<double> surface = water_at(place(), s.x, s.y, s.z);
    const bool afloat = surface && *surface - kWaterline > s.y - 0.5;
    s.submersion = afloat ? 1.0f : 0.0f;
    s.in_water = afloat ? 1 : 0;
    const float grip = afloat ? 1.0f : s.on_ground != 0 ? kOnLand : 0.0f;

    s.yaw = s.yaw - turn_right(left, right) * kTurn * grip * seconds;
    const double heading = java::to_radians(s.yaw);
    const float push = thrust(left, right) * kPush * power * grip * seconds;
    s.vx += static_cast<float>(-java::sin(heading)) * push;
    s.vz += static_cast<float>(-java::cos(heading)) * push;

    const auto drag = static_cast<float>(java::exp(-(afloat ? kWaterDrag : kLandDrag) * seconds));
    s.vx *= drag;
    s.vz *= drag;

    if (afloat) {
        const double goal = *surface - kWaterline;
        s.vy += static_cast<float>(((goal - s.y) * kSpring - s.vy * kDamping) * seconds);
        const cp_fluid_sample current = water_around(place(), s.x, s.y, s.z, kHigh, kHalf * 2.0f * 0.5f);
        if (current.flow_samples != 0) {
            s.vx += current.flow_x * seconds;
            s.vy += current.flow_y * seconds;
            s.vz += current.flow_z * seconds;
        }
    } else {
        s.vy += kFall * seconds;
    }

    s.on_ground = 0;
    move_x(*world, seconds);
    move_z(*world, seconds);
    move_y(*world, seconds);
}

void Boat::move_x(const World& world, float seconds) {
    const double to = s.x + s.vx * seconds;
    if (hull_blocked(world, to, s.y, s.z)) {
        s.vx = 0;
    } else {
        s.x = to;
    }
}

void Boat::move_z(const World& world, float seconds) {
    const double to = s.z + s.vz * seconds;
    if (hull_blocked(world, s.x, s.y, to)) {
        s.vz = 0;
    } else {
        s.z = to;
    }
}

void Boat::move_y(const World& world, float seconds) {
    const double to = s.y + s.vy * seconds;
    if (s.vy < 0) {
        if (const auto floor = floor_under(world, s.x, to, s.y, s.z)) {
            s.y = *floor + kGap;
            s.vy = 0;
            s.on_ground = 1;
            return;
        }
    } else if (s.vy > 0 && hull_blocked(world, s.x, to, s.z)) {
        s.vy = 0;
        return;
    }
    s.y = to;
}

void Boat::moved(const Vec3d& to, float yaw, float left, float right) {
    put(to);
    s.yaw = yaw;
    oars(left, right);
}

void Boat::show(float seconds) {
    s.age += seconds;
    if (b.rowed_here == 0) row_oars(b.stroke, b.left, b.right, seconds);
}

// ---- Who is in it ---------------------------------------------------------------------------------------------------------------------------

Entity* Boat::sitting(int32_t seat) const {
    Entity* const e = creature_[seat].get();
    return e != nullptr && e->alive() && e->carrier() == this ? e : nullptr;
}

bool Boat::free(int32_t seat) const {
    if (seat < 0 || seat >= SBG_BOAT_SEATS) throw Error("no such seat");
    return b.player[seat] < 0 && sitting(seat) == nullptr;
}

int32_t Boat::seat_of(int32_t player) const {
    for (int32_t i = 0; i < SBG_BOAT_SEATS; ++i) {
        if (player >= 0 && b.player[i] == player) return i;
    }
    return -1;
}

int32_t Boat::board(int32_t player) {
    if (const int32_t has = seat_of(player); has >= 0) return has;
    for (int32_t i = 0; i < SBG_BOAT_SEATS; ++i) {
        if (free(i)) {
            b.player[i] = player;
            return i;
        }
    }
    return -1;
}

void Boat::leave(int32_t player) {
    const int32_t i = seat_of(player);
    if (i < 0) return;
    b.player[i] = -1;
    if (i == SBG_BOAT_ROWER) b.left = b.right = 0;
}

bool Boat::take(Entity& creature) {
    if (!free(SBG_BOAT_STERN) || creature.s.riding != 0) return false;
    creature_[SBG_BOAT_STERN] = Ref(&creature);
    seat(creature, *this, SBG_BOAT_STERN);
    return true;
}

// Creatures climb out over the side.
void Boat::empty() {
    b.player[0] = b.player[1] = -1;
    for (int32_t i = 0; i < SBG_BOAT_SEATS; ++i) {
        if (Entity* const e = sitting(i)) {
            e->sit(nullptr, -1);
            e->put({s.x, s.y + 0.6, s.z});
        }
        creature_[i] = Ref();
    }
    b.left = b.right = 0;
}

// ---- Hits -----------------------------------------------------------------------------------------------------------------------------------

bool Boat::hit() {
    if (b.since_hit < kHitSeconds) return false;
    b.since_hit = 0;
    ++b.hits;
    s.health = java::min(java::max(0, static_cast<float>(SBG_BOAT_HITS - b.hits)), s.max_health);
    return b.hits >= SBG_BOAT_HITS;
}

void Boat::set_hits(int32_t hits) {
    b.hits = std::max(0, std::min(SBG_BOAT_HITS - 1, hits));
    s.health = java::min(static_cast<float>(SBG_BOAT_HITS - b.hits), s.max_health);
}

// In the boat's own frame, so that the long hull is hit where it is seen, however it lies.
float Boat::cross(const Vec3d& from, const Vec3f& direction) const {
    constexpr float kMiss = std::numeric_limits<float>::max();
    const Vec3f o = turned(static_cast<Vec3f>(from - at()), -s.yaw), d = turned(direction, -s.yaw);
    const float start[3] = {o.x, o.y, o.z}, way[3] = {d.x, d.y, d.z};
    float near = 0, far = kMiss;
    for (int i = 0; i < 3; ++i) {
        if (std::fabs(way[i]) < 1.0e-6f) {
            if (start[i] < kLow[i] || start[i] > kTop[i]) return kMiss;
            continue;
        }
        const float a = (kLow[i] - start[i]) / way[i], c = (kTop[i] - start[i]) / way[i];
        near = java::max(near, java::min(a, c));
        far = java::min(far, java::max(a, c));
        if (near > far) return kMiss;
    }
    return near;
}

// ---- As clients are told --------------------------------------------------------------------------------------------------------------------

std::string Boat::text() const {
    std::string out = std::to_string(oar_steps(b.left)) + "," + std::to_string(oar_steps(b.right));
    for (int32_t i = 0; i < SBG_BOAT_SEATS; ++i) {
        const Entity* const e = sitting(i);
        out += ';';
        if (b.player[i] >= 0) {
            out += name_of(kPlayer, b.player[i]);
        } else if (e != nullptr && e->s.network >= 0) {
            out += name_of(kEntity, e->s.network);
        } else {
            out += '-';
        }
    }
    return out;
}

void Boat::read(std::string_view text) {
    const auto parts = java::split_all(text, ';');
    const auto steps_in = [](std::string_view part) {
        const auto steps = java::parse_int(java::trim(part));
        return steps && *steps >= -128 && *steps <= 127 ? steps : std::nullopt;
    };
    if (const auto two = java::split_all(parts[0], ','); two.size() == 2 && b.rowed_here == 0) {
        const auto left = steps_in(two[0]), right = steps_in(two[1]);
        b.left = left && right ? oar_of_steps(*left) : 0.0f;
        b.right = left && right ? oar_of_steps(*right) : 0.0f;
    }
    for (int32_t i = 0; i < SBG_BOAT_SEATS; ++i) {
        const auto at = static_cast<size_t>(i) + 1;
        seats->set_name(i, at < parts.size() ? parts[at] : "-");
    }
}

}  // namespace stonebreak::vehicles
