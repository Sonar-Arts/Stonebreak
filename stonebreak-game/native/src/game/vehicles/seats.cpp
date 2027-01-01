#include "game/vehicles/seats.hpp"

#include "game/java.hpp"
#include "stonebreak/player.h"

namespace stonebreak::living {

// Here, where what it may own is known.
Entity::~Entity() {
    if (carrier_ != nullptr) carrier_->drop();
}

// A boat and the creature in it hold on to each other, in a list or not. What ends that is the boat's maker: he has it as long as he has the riders, so
// nobody asks for them any more.
void Entity::let_go() {
    if (seats) seats->forget();
    drop();
}

void Entity::sit(Entity* vehicle, int32_t seat) {
    if (seat < 0) vehicle = nullptr;
    if (vehicle != nullptr) {
        if (seat >= vehicles::seats_of(*vehicle).count()) throw Error("no such seat");
        vehicle->hold();
    }
    s.riding = vehicle != nullptr ? 1 : 0;
    s.seat = vehicle != nullptr ? seat : -1;
    if (Entity* const before = std::exchange(carrier_, vehicle)) before->drop();
}

}  // namespace stonebreak::living

namespace stonebreak::vehicles {

// ---- Seats ----------------------------------------------------------------------------------------------------------------------------------

Seats::Seats(Entity& body, int32_t count, bool captor) : body_(body), captor_(captor), names_(static_cast<size_t>(count), "-") {}

Seats& seats_of(Entity& e) {
    if (!e.seats) throw Error("it has no seats");
    return *e.seats;
}
const Seats& seats_of(const Entity& e) {
    if (!e.seats) throw Error("it has no seats");
    return *e.seats;
}

size_t Seats::place(int32_t seat) const {
    if (seat < 0 || seat >= count()) throw Error("no such seat");
    return static_cast<size_t>(seat);
}

sbg_seat Seats::at(int32_t seat) const {
    place(seat);
    return where(seat);
}

sbg_seat Seats::where(int32_t seat) const {
    const sbg_entity_host& host = body_.host();
    if (host.seat == nullptr) throw Error("its host does not say where its seats are");
    sbg_seat out{};
    living::asked(host.seat(host.user, body_.who(), seat, &out));
    return out;
}

const std::string& Seats::name(int32_t seat) const { return names_[place(seat)]; }
void Seats::set_name(int32_t seat, std::string_view name) { names_[place(seat)] = name; }

int32_t Seats::seat_naming(int32_t player) const {
    if (player < 0) return -1;
    for (int32_t i = 0; i < count(); ++i) {
        if (number_in(name(i), kPlayer) == player) return i;
    }
    return -1;
}

// A player hangs by his whole length under a captor, and sits on a bench.
float Seats::player_offset() const { return captor_ ? -SBG_PLAYER_HEIGHT : -SBG_SIT_DROP; }

// Creatures stand on a bench: their position is their hip, a leg over their feet.
float Seats::offset(const Entity& rider) const {
    if (rider.figure()) return player_offset();
    const float leg = rider.creature() ? rider.s.leg_height : 0.0f;
    return captor_ ? leg - rider.s.height : leg;
}

bool Seats::beyond(const Vec3d& p) const {
    const sbg_seat grip = at(0);
    return distance_squared({grip.x, grip.y, grip.z}, p) > SBG_CAPTIVE_RANGE * SBG_CAPTIVE_RANGE;
}

int32_t number_in(std::string_view name, char kind) {
    if (name.size() < 2 || name[0] != kind) return -1;
    return java::parse_int(name.substr(1)).value_or(-1);
}

std::string name_of(char kind, int32_t number) { return kind + std::to_string(number); }

void seat(Entity& rider, Entity& vehicle, int32_t seat) {
    rider.sit(&vehicle, seat);
    const sbg_entity_host& host = rider.host();
    if (host.sat != nullptr) living::asked(host.sat(host.user, rider.who(), vehicle.who(), seat));
}

// ---- The tick -------------------------------------------------------------------------------------------------------------------------------

namespace {

void carry(std::span<const Ref> all) {
    for (const Ref& rider : all) {
        Entity* const vehicle = rider->carrier();
        if (vehicle == nullptr) continue;
        if (!vehicle->alive() || !rider->alive()) {
            rider->sit(nullptr, -1);
            continue;
        }
        const Seats& seats = seats_of(*vehicle);
        const sbg_seat seat = seats.at(rider->s.seat);
        rider->put({seat.x, seat.y + seats.offset(*rider), seat.z});
        rider->s.vx = rider->s.vy = rider->s.vz = 0;
        // A figure's yaw is where its player looks; its body is turned by the seat where it is drawn.
        if (!rider->figure()) rider->s.yaw = seat.yaw;
    }
}

bool over(const double a[6], const double b[6]) { return a[0] < b[3] && a[3] > b[0] && a[1] < b[4] && a[4] > b[1] && a[2] < b[5] && a[5] > b[2]; }

void climb_in(Entity& vehicle, std::span<const Ref> all) {
    double hull[6];
    vehicle.box(hull);
    for (const Ref& e : all) {
        if (!e->creature() || e->figure() || !e->alive() || e->s.riding != 0 || e->s.shadow != 0 || e->water_animal()) continue;
        double body[6];
        e->box(body);
        if (over(hull, body) && vehicle.seats->take(*e)) return;
    }
}

bool named(const Entity& vehicle, const Entity& rider) {
    const int32_t seat = rider.s.seat;
    if (!vehicle.alive() || seat < 0 || seat >= vehicle.seats->count()) return false;
    const std::string& name = vehicle.seats->name(seat);
    return rider.figure() ? number_in(name, kPlayer) == rider.s.player : number_in(name, kEntity) == rider.s.network;
}

// Who a name stands for among those here. A decoy only looks like a player, and the player of this machine sits down by himself.
Entity* who_is(const std::string& name, std::span<const Ref> all, int32_t me) {
    if (const int32_t entity = number_in(name, kEntity); entity != -1) {
        for (const Ref& e : all) {
            if (e->s.network == entity && e->alive()) return e.get();
        }
        return nullptr;
    }
    const int32_t player = number_in(name, kPlayer);
    if (player == -1 || player == me) return nullptr;
    for (const Ref& e : all) {
        if (e->s.type == SBG_REMOTE_PLAYER && e->s.player == player) return e.get();
    }
    return nullptr;
}

}  // namespace

void serve(std::span<const Ref> all) {
    for (const Ref& e : all) {
        if (e->seats && e->alive() && e->s.shadow == 0 && e->seats->invites()) climb_in(*e, all);
    }
    carry(all);
}

void follow(std::span<const Ref> all, int32_t me) {
    for (const Ref& e : all) {
        if (e->carrier() != nullptr && !named(*e->carrier(), *e)) e->sit(nullptr, -1);
    }
    for (const Ref& e : all) {
        if (!e->seats || !e->alive()) continue;
        for (int32_t i = 0; i < e->seats->count(); ++i) {
            Entity* const rider = who_is(e->seats->name(i), all, me);
            if (rider != nullptr && rider->carrier() != e.get()) seat(*rider, *e, i);
        }
    }
    carry(all);
}

}  // namespace stonebreak::vehicles
