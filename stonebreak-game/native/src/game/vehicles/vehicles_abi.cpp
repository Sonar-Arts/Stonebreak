// stonebreak/vehicles.h; the oars' part is in oars.cpp.
#include "game/abi.hpp"
#include "game/living/entities.hpp"
#include "game/vehicles/rider.hpp"

#include <limits>
#include <vector>

using namespace stonebreak;
using namespace stonebreak::vehicles;
using abi::guard;
using abi::need;

struct sbg_rider : Rider {};

namespace {

Entity& of(sbg_entity* e) { return need(e, "entity"); }
const Entity& of(const sbg_entity* e) { return need(e, "entity"); }
Boat& boat(sbg_entity* e) { return boat_of(of(e)); }
const Boat& boat(const sbg_entity* e) { return boat_of(of(e)); }

template <class Body>
int32_t done(const Body& body) {
    return guard(SBG_ERROR, [&] {
        body();
        return SBG_OK;
    });
}

std::vector<Ref> listed(sbg_entity* const* all, int32_t count) {
    std::vector<Ref> out;
    for (int32_t i = 0; i < count; ++i) out.emplace_back(&of(all[i]));
    return out;
}

int32_t give(const std::string& text, char* out, int32_t cap) { return abi::give(std::string_view(text), out, cap); }
int32_t seat_or_none(int32_t seat) { return seat < 0 ? SBG_NONE : seat; }

int32_t step(sbg_rider* rider, const std::vector<Ref>& all, const sbg_rider_now* now, float seconds, sbg_riding* out) {
    need(out, "room for the answer") = {};
    need(rider, "rider").step(all, need(now, "state of the rider"), seconds, *out);
    return SBG_OK;
}

}  // namespace

// ---- Seats ----------------------------------------------------------------------------------------------------------------------------------

int32_t sbg_vehicle_make(sbg_entity* entity, int32_t count, int32_t captor) {
    return done([&] {
        Entity& e = of(entity);
        if (count < 1) throw Error("a vehicle has a seat at least");
        if (e.seats) throw Error("it has its seats already");
        e.seats = std::make_unique<Seats>(e, count, captor != 0);
    });
}
int32_t sbg_vehicle_sit(sbg_entity* rider, sbg_entity* vehicle, int32_t seat) {
    return done([&] { of(rider).sit(vehicle, seat); });
}
int64_t sbg_vehicle_of(const sbg_entity* rider) { return rider == nullptr || rider->carrier() == nullptr ? int64_t{SBG_NONE} : rider->carrier()->who(); }
int32_t sbg_vehicle_seat(const sbg_entity* vehicle, int32_t seat, sbg_seat* out) {
    return done([&] { need(out, "room for the answer") = seats_of(of(vehicle)).at(seat); });
}
float sbg_vehicle_player_offset(const sbg_entity* vehicle) {
    return guard(0.0f, [&] { return seats_of(of(vehicle)).player_offset(); });
}
int32_t sbg_vehicle_beyond(const sbg_entity* captor, double x, double y, double z) {
    return guard(SBG_ERROR, [&] { return seats_of(of(captor)).beyond({x, y, z}) ? 1 : 0; });
}
int32_t sbg_vehicle_name_set(sbg_entity* vehicle, int32_t seat, const char* name) {
    return done([&] { seats_of(of(vehicle)).set_name(seat, abi::view(name)); });
}
int32_t sbg_vehicle_name(const sbg_entity* vehicle, int32_t seat, char* out, int32_t cap) {
    return guard(SBG_ERROR, [&] { return give(seats_of(of(vehicle)).name(seat), out, cap); });
}
int32_t sbg_seat_name_write(int32_t kind, int32_t number, char* out, int32_t cap) {
    return guard(SBG_ERROR, [&] { return give(kind == SBG_SEAT_EMPTY ? "-" : name_of(kind == SBG_SEAT_PLAYER ? kPlayer : kEntity, number), out, cap); });
}
int32_t sbg_seat_name_read(const char* name, int32_t kind) { return number_in(abi::view(name), kind == SBG_SEAT_PLAYER ? kPlayer : kEntity); }

int32_t sbg_vehicles_serve(sbg_entity* const* all, int32_t count) {
    return done([&] { serve(listed(all, count)); });
}
int32_t sbg_vehicles_follow(sbg_entity* const* all, int32_t count, int32_t me) {
    return done([&] { follow(listed(all, count), me); });
}

// ---- The dinghy -----------------------------------------------------------------------------------------------------------------------------

sbg_entity* sbg_boat_create(const sbg_entity_desc* desc, float yaw) {
    return guard(nullptr, [&]() -> sbg_entity* { return new Boat(need(desc, "description"), yaw); });
}
sbg_boat* sbg_boat_values(sbg_entity* entity) {
    Boat* const boat = as_boat(entity);
    return boat == nullptr ? nullptr : &boat->b;
}
int32_t sbg_boat_row(sbg_entity* e, float left, float right, float power, float seconds) {
    return done([&] {
        Boat& b = boat(e);
        b.oars(left, right);
        b.row(b.b.left, b.b.right, power, seconds);
    });
}
float sbg_boat_power(int32_t strength) { return power_of(strength); }
int32_t sbg_boat_moved(sbg_entity* e, double x, double y, double z, float yaw, float left, float right) {
    return done([&] { boat(e).moved({x, y, z}, yaw, left, right); });
}
int32_t sbg_boat_show(sbg_entity* e, float seconds) {
    return done([&] { boat(e).show(seconds); });
}
int32_t sbg_boat_board(sbg_entity* e, int32_t player) {
    return guard(SBG_ERROR, [&] { return seat_or_none(boat(e).board(player)); });
}
int32_t sbg_boat_leave(sbg_entity* e, int32_t player) {
    return done([&] { boat(e).leave(player); });
}
int32_t sbg_boat_take(sbg_entity* e, sbg_entity* creature) {
    return guard(SBG_ERROR, [&] { return boat(e).take(of(creature)) ? 1 : 0; });
}
int32_t sbg_boat_empty(sbg_entity* e) {
    return done([&] { boat(e).empty(); });
}
int32_t sbg_boat_free(const sbg_entity* e, int32_t seat) {
    return guard(SBG_ERROR, [&] { return boat(e).free(seat) ? 1 : 0; });
}
int32_t sbg_boat_seat_of(const sbg_entity* e, int32_t player) {
    return guard(SBG_ERROR, [&] { return seat_or_none(boat(e).seat_of(player)); });
}
int32_t sbg_boat_hit(sbg_entity* e) {
    return guard(SBG_ERROR, [&] { return boat(e).hit() ? 1 : 0; });
}
int32_t sbg_boat_hits_set(sbg_entity* e, int32_t hits) {
    return done([&] { boat(e).set_hits(hits); });
}
int32_t sbg_boat_text(const sbg_entity* e, char* out, int32_t cap) {
    return guard(SBG_ERROR, [&] { return give(boat(e).text(), out, cap); });
}
int32_t sbg_boat_read(sbg_entity* e, const char* text) {
    return done([&] {
        need(text, "text");
        boat(e).read(text);
    });
}

float sbg_boat_cross(const sbg_entity* e, const double from[3], const float direction[3]) {
    return guard(std::numeric_limits<float>::max(), [&] {
        need(from, "start");
        need(direction, "direction");
        return boat(e).cross({from[0], from[1], from[2]}, {direction[0], direction[1], direction[2]});
    });
}
int64_t sbg_boats_cross(sbg_entities* all, const double from[3], const float direction[3], float most, float* at) {
    return guard(int64_t{SBG_ERROR}, [&] {
        need(from, "start");
        need(direction, "direction");
        int64_t who = SBG_NONE;
        for (const Ref& e : need(all, "entities").all(false)) {
            const Boat* const b = as_boat(e.get());
            if (b == nullptr || !b->alive()) continue;
            if (const float t = b->cross({from[0], from[1], from[2]}, {direction[0], direction[1], direction[2]}); t < most) {
                most = t;
                who = b->who();
            }
        }
        if (at != nullptr) *at = most;
        return who;
    });
}
int32_t sbg_boats_spot(sbg_entities* all, int64_t x, int64_t y, int64_t z, double out[3]) {
    return guard(SBG_ERROR, [&] {
        need(out, "room for the answer");
        const auto spot = spot_on(need(all, "entities").place(), x, y, z);
        if (!spot) return 0;
        out[0] = spot->x;
        out[1] = spot->y;
        out[2] = spot->z;
        return 1;
    });
}

// ---- The player of this machine -------------------------------------------------------------------------------------------------------------

sbg_rider* sbg_rider_create() {
    return guard(nullptr, [] { return new sbg_rider; });
}
void sbg_rider_destroy(sbg_rider* rider) { delete rider; }

int32_t sbg_rider_step(sbg_rider* rider, sbg_entities* all, const sbg_rider_now* now, float seconds, sbg_riding* out) {
    return guard(SBG_ERROR, [&] { return step(rider, all == nullptr ? std::vector<Ref>() : all->all(false), now, seconds, out); });
}
int32_t sbg_rider_step_among(sbg_rider* rider, sbg_entity* const* all, int32_t count, const sbg_rider_now* now, float seconds, sbg_riding* out) {
    return guard(SBG_ERROR, [&] { return step(rider, listed(all, count), now, seconds, out); });
}
void sbg_rider_keys(sbg_rider* rider, int32_t keys) {
    if (rider != nullptr) rider->keys(keys);
}
int32_t sbg_rider_ask(sbg_rider* rider, sbg_entity* boat) {
    return guard(SBG_ERROR, [&] { return seat_or_none(need(rider, "rider").ask(boat)); });
}
int32_t sbg_rider_leave(sbg_rider* rider, sbg_riding* out) {
    return done([&] {
        need(out, "room for the answer") = {};
        need(rider, "rider").leave(*out);
    });
}
void sbg_rider_resume(sbg_rider* rider, const double at[3]) {
    if (rider != nullptr) rider->resume(at == nullptr ? std::nullopt : std::optional(Vec3d{at[0], at[1], at[2]}));
}
int32_t sbg_rider_escape(sbg_rider* rider) {
    return guard(SBG_ERROR, [&] { return need(rider, "rider").escape() ? 1 : 0; });
}
int32_t sbg_rider_moved(sbg_rider* rider, double x, double y, double z) {
    return guard(SBG_ERROR, [&] { return need(rider, "rider").moved({x, y, z}) ? 1 : 0; });
}
int64_t sbg_rider_boat(const sbg_rider* rider) { return rider == nullptr || rider->boat() == nullptr ? int64_t{SBG_NONE} : rider->boat()->who(); }
int64_t sbg_rider_captor(const sbg_rider* rider) { return rider == nullptr || rider->captor() == nullptr ? int64_t{SBG_NONE} : rider->captor()->who(); }
int32_t sbg_rider_seat(const sbg_rider* rider) { return rider == nullptr ? -1 : rider->seat(); }
