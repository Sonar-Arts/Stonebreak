// Seats: who holds on to whom and for how long, seats of a script's, what is refused, and the player of this machine with no Java around. That all moves as
// it did in Java is for BoatParityTest and SeatsParityTest. Meant to be run under the address sanitizer as well.
//   game_vehicles_test <the engine's library>
#include "check.hpp"

#include "stonebreak/player.h"
#include "stonebreak/vehicles.h"

#include <cfloat>
#include <cmath>
#include <map>
#include <memory>
#include <string>
#include <vector>

namespace {

// Everybody's host: it writes down what it hears, and its birds have a seat under them.
struct Host {
    std::vector<std::string> heard;
    std::map<int64_t, sbg_entity*> all;
    bool fails = false;
    sbg_entity_host functions{};
    sbg_entities_host of_list{};
    sbg_place* place = nullptr;

    static Host& of(void* user) { return *static_cast<Host*>(user); }

    Host() {
        functions.user = of_list.user = this;
        functions.update = [](void*, int64_t, float) { return int32_t{SBG_LIVED_MOVED}; };
        functions.shown = [](void*, int64_t, float) { return int32_t{SBG_OK}; };
        functions.seat = [](void* u, int64_t who, int32_t seat, sbg_seat* out) {
            if (of(u).fails) return int32_t{SBG_ERROR};
            const sbg_entity_state& s = *sbg_entity_values(of(u).all.at(who));
            *out = {s.x, s.y - 1 - seat, s.z, s.yaw, 0};
            return int32_t{SBG_OK};
        };
        functions.sat = [](void* u, int64_t who, int64_t vehicle, int32_t seat) {
            of(u).heard.push_back(std::to_string(who) + " in " + std::to_string(vehicle) + " at " + std::to_string(seat));
            return int32_t{SBG_OK};
        };
        functions.follow = [](void* u, int64_t who, int32_t how) {
            of(u).heard.push_back((how == SBG_FOLLOW_AGAIN ? "again " : "now ") + std::to_string(who));
            return int32_t{SBG_OK};
        };
        of_list.joined = of_list.left = [](void*, int64_t) { return int32_t{SBG_OK}; };
        of_list.moved = [](void*, float) { return int32_t{SBG_OK}; };
        of_list.let_go = [](void*, int64_t) { return int32_t{SBG_OK}; };
    }
    Host(const Host&) = delete;
    Host& operator=(const Host&) = delete;
    ~Host() {
        while (!all.empty()) drop(all.begin()->first);
        sbg_place_destroy(place);
    }

    void stand(int32_t flags) {
        sbg_place_host h{};
        h.user = this;
        h.nanos = [](void*) { return int64_t{0}; };
        place = sbg_place_create(nullptr, flags, &h);
    }
    sbg_entity* make(int64_t who, int32_t type, double x = 0, double y = 64, double z = 0) {
        sbg_entity_desc d{};
        d.host = &functions;
        d.place = place;
        d.who = who;
        d.x = x;
        d.y = y;
        d.z = z;
        d.type = type;
        d.as = type == SBG_DINGHY ? 0 : SBG_AS_CREATURE;
        return all[who] = type == SBG_DINGHY ? sbg_boat_create(&d, 0) : sbg_entity_create(&d);
    }
    void drop(int64_t who) {
        sbg_entity_drop(all.at(who));
        all.erase(who);
    }
};

std::string boat_text(const sbg_entity* boat) {
    return text([&](char* out, int32_t cap) { return sbg_boat_text(boat, out, cap); });
}

void who_holds_on_to_whom() {
    Host h;
    h.stand(0);
    sbg_entity* const boat = h.make(1, SBG_DINGHY);
    sbg_entity* const cow = h.make(2, SBG_COW);
    sbg_entity_values(cow)->network = 31;
    CHECK(sbg_boat_take(boat, cow) == 1 && h.heard == std::vector<std::string>{"2 in 1 at 1"});
    CHECK(sbg_vehicle_of(cow) == 1 && sbg_entity_values(cow)->riding == 1 && sbg_entity_values(cow)->seat == SBG_BOAT_STERN);
    CHECK(sbg_boat_take(boat, h.make(3, SBG_SHEEP)) == 0);
    // Whoever made the cow lets go of it; in the boat it sits all the same.
    h.drop(2);
    CHECK(sbg_boat_free(boat, SBG_BOAT_STERN) == 0 && boat_text(boat) == "0,0;-;e31");
    // And both are gone with the boat.
    h.drop(1);

    // The other way round: the boat's maker is done with it, and who sat in it stays where the boat was.
    sbg_entity* const second = h.make(4, SBG_DINGHY, 5);
    sbg_entity* const sheep = h.all.at(3);
    CHECK(sbg_boat_take(second, sheep) == 1);
    h.drop(4);
    CHECK(sbg_vehicle_of(sheep) == 4);
    CHECK(sbg_vehicles_serve(&sheep, 1) == SBG_OK && sbg_entity_values(sheep)->x == 5);
    CHECK(sbg_vehicle_sit(sheep, nullptr, -1) == SBG_OK && sbg_vehicle_of(sheep) == SBG_NONE && sbg_entity_values(sheep)->riding == 0);

    // One that moves over to another vehicle has left the first.
    sbg_entity* const a = h.make(5, SBG_DINGHY);
    sbg_entity* const b = h.make(6, SBG_DINGHY);
    CHECK(sbg_boat_take(a, sheep) == 1 && sbg_vehicle_sit(sheep, b, SBG_BOAT_ROWER) == SBG_OK);
    CHECK(sbg_boat_free(a, SBG_BOAT_STERN) == 1 && sbg_vehicle_of(sheep) == 6);
}

void a_scripts_seats() {
    Host h;
    h.stand(0);
    sbg_entity* const bird = h.make(1, SBG_DIRE_VULTURE, 10, 90, 10);
    sbg_entity* const cow = h.make(2, SBG_COW);
    CHECK(sbg_vehicle_sit(cow, bird, 0) == SBG_ERROR && std::string(sbg_last_error()).find("no seats") != std::string::npos);
    CHECK(sbg_vehicle_make(bird, 0, 1) == SBG_ERROR);
    CHECK(sbg_vehicle_make(bird, 2, 1) == SBG_OK && sbg_vehicle_make(bird, 2, 1) == SBG_ERROR);
    CHECK(sbg_vehicle_sit(cow, bird, 2) == SBG_ERROR && sbg_entity_values(cow)->riding == 0);
    CHECK(sbg_vehicle_sit(cow, bird, 1) == SBG_OK);
    sbg_entity* const all[] = {bird, cow};
    sbg_entity_values(bird)->yaw = 33;
    CHECK(sbg_vehicles_serve(all, 2) == SBG_OK);
    const sbg_entity_state& c = *sbg_entity_values(cow);
    CHECK(c.x == 10 && c.yaw == 33 && std::fabs(c.y - (88 + c.leg_height - c.height)) < 1e-4);  // it hangs there by its back
    CHECK(sbg_vehicle_player_offset(bird) == -SBG_PLAYER_HEIGHT && sbg_vehicle_beyond(bird, 10, 89 + 33, 10) == 1 && sbg_vehicle_beyond(bird, 10, 89 + 31, 10) == 0);
    // What its host cannot say ends the tick, and the cow is where it was.
    h.fails = true;
    sbg_entity_values(bird)->x = 20;
    CHECK(sbg_vehicles_serve(all, 2) == SBG_ERROR && c.x == 10 && c.riding == 1);
    h.fails = false;
    // Nobody is carried by the dead.
    sbg_entity_values(bird)->alive = 0;
    CHECK(sbg_vehicles_serve(all, 2) == SBG_OK && c.x == 10 && c.riding == 0 && c.seat == -1);
}

void what_is_refused() {
    Host h;
    h.stand(0);
    sbg_entity* const cow = h.make(1, SBG_COW);
    sbg_entity* const boat = h.make(2, SBG_DINGHY);
    CHECK(sbg_boat_values(cow) == nullptr && sbg_boat_values(nullptr) == nullptr && sbg_boat_values(boat) != nullptr);
    CHECK(sbg_boat_hit(cow) == SBG_ERROR && sbg_boat_board(nullptr, 1) == SBG_ERROR && sbg_boat_free(boat, 2) == SBG_ERROR && sbg_boat_free(boat, -1) == SBG_ERROR);
    const double from[3] = {0, 70, 0};
    const float down[3] = {0, -1, 0};
    CHECK(sbg_boat_cross(cow, from, down) == FLT_MAX && std::fabs(sbg_boat_cross(boat, from, down) - 5.35f) < 1e-4f && sbg_boat_cross(boat, nullptr, down) == FLT_MAX);
    CHECK(sbg_vehicle_name_set(boat, 2, "p1") == SBG_ERROR && sbg_vehicle_name_set(cow, 0, "p1") == SBG_ERROR && sbg_boat_read(boat, nullptr) == SBG_ERROR);
    CHECK(sbg_boat_row(boat, 1, 1, 1, 0.05f) == SBG_OK && sbg_entity_values(boat)->x == 0);  // in no world it stays where it is
    sbg_seat seat;
    CHECK(sbg_vehicle_seat(boat, 7, &seat) == SBG_ERROR && sbg_vehicle_seat(boat, 1, nullptr) == SBG_ERROR && sbg_vehicle_seat(boat, 1, &seat) == SBG_OK);
    CHECK(sbg_boat_take(boat, boat) == 1);  // nobody does, but it must not go on for ever
    CHECK(sbg_boat_empty(boat) == SBG_OK && sbg_entity_values(boat)->riding == 0);
}

sbg_riding step(sbg_rider* rider, const std::vector<sbg_entity*>& all, int32_t me, int32_t dead = 0) {
    const sbg_rider_now now = {me, dead, 10};
    sbg_riding out{};
    CHECK(sbg_rider_step_among(rider, all.data(), static_cast<int32_t>(all.size()), &now, 0.06f, &out) == SBG_OK);
    return out;
}

void the_player_of_this_machine() {
    Host h;
    h.stand(SBG_PLACE_SHOWN);
    sbg_entity* const boat = h.make(1, SBG_DINGHY);
    sbg_entity* const bird = h.make(2, SBG_DIRE_VULTURE, 0, 90);
    sbg_vehicle_make(bird, 1, 1);
    const std::vector<sbg_entity*> all = {boat, bird};
    const std::unique_ptr<sbg_rider, void (*)(sbg_rider*)> rider(sbg_rider_create(), sbg_rider_destroy);

    CHECK(sbg_rider_ask(rider.get(), boat) == SBG_NONE && sbg_rider_ask(rider.get(), nullptr) == SBG_NONE);  // the server does not know it
    sbg_entity_values(boat)->network = 50;
    CHECK(sbg_rider_ask(rider.get(), bird) == SBG_NONE);
    CHECK(sbg_rider_ask(rider.get(), boat) == 50 && step(rider.get(), all, 7).did == 0);
    sbg_boat_read(boat, "0,0;p7;-");
    sbg_riding r = step(rider.get(), all, 7);
    CHECK(r.did == (SBG_RIDER_SITS | SBG_RIDER_REPORTS) && r.vehicle == 50 && sbg_rider_boat(rider.get()) == 1 && sbg_boat_values(boat)->rowed_here == 1);
    CHECK(r.at[1] == 64 + static_cast<double>(0.406f) - static_cast<double>(SBG_SIT_DROP));

    // A captor takes him out of it, and the server has the boat again from where it is.
    h.heard.clear();
    sbg_vehicle_name_set(bird, 0, "p7");
    r = step(rider.get(), all, 7);
    CHECK(r.did == (SBG_RIDER_SEIZED | SBG_RIDER_HANGS) && sbg_rider_boat(rider.get()) == SBG_NONE && sbg_rider_captor(rider.get()) == 2);
    CHECK((h.heard == std::vector<std::string>{"again 1", "now 2"}) && sbg_boat_values(boat)->rowed_here == 0);
    CHECK(sbg_rider_ask(rider.get(), boat) == SBG_NONE);
    CHECK(sbg_rider_moved(rider.get(), 0, 80, 0) == 0 && sbg_rider_moved(rider.get(), 0, 10, 0) == 1 && sbg_rider_escape(rider.get()) == 0);
    CHECK((step(rider.get(), all, 7).did & SBG_RIDER_CARRIED) == 0);  // the seat still names him, which is old
    sbg_vehicle_name_set(bird, 0, "-");
    step(rider.get(), all, 7);

    // The seat he was taken from is not believed for a while either; then he gets in again, and out.
    for (int i = 0; i < 30; ++i) step(rider.get(), all, 7);
    CHECK(sbg_rider_ask(rider.get(), boat) == 50 && step(rider.get(), all, 7).did == (SBG_RIDER_SITS | SBG_RIDER_REPORTS));
    sbg_riding out{};
    CHECK(sbg_rider_leave(rider.get(), &out) == SBG_OK && out.did == (SBG_RIDER_LEAVES | SBG_RIDER_STANDS) && out.vehicle == 50);
    CHECK(sbg_rider_leave(rider.get(), &out) == SBG_OK && out.did == 0);

    // Saved in a boat: he waits for it, then asks.
    for (int i = 0; i < 30; ++i) step(rider.get(), all, 7);
    const double there[3] = {1, 64, 0};
    sbg_rider_resume(rider.get(), there);
    CHECK(step(rider.get(), {bird}, 7).did == SBG_RIDER_WAITS);
    r = step(rider.get(), all, 7);
    CHECK((r.did & SBG_RIDER_ASKS) != 0 && (r.did & SBG_RIDER_SITS) != 0);
    CHECK(step(rider.get(), all, 7, 1).did == (SBG_RIDER_LEAVES | SBG_RIDER_STANDS));  // the dead sit nowhere
    const sbg_rider_now now = {7, 0, 10};
    CHECK(sbg_rider_step(nullptr, nullptr, &now, 0.1f, &out) == SBG_ERROR && sbg_rider_step(rider.get(), nullptr, nullptr, 0.1f, &out) == SBG_ERROR);
    CHECK(sbg_rider_step(rider.get(), nullptr, &now, 0.1f, &out) == SBG_OK && out.did == 0);
}

// The tick of a list does both halves: of a server, and of a client.
void in_a_list() {
    for (const int32_t flags : {0, int32_t{SBG_PLACE_SHOWN}}) {
        Host h;
        h.stand(flags);
        const std::unique_ptr<sbg_entities, void (*)(sbg_entities*)> list(sbg_entities_create(h.place, &h.of_list), sbg_entities_destroy);
        sbg_entity* const boat = h.make(1, SBG_DINGHY);
        sbg_entity* const cow = h.make(2, SBG_COW, 0.5, 65);
        sbg_entity* const fish = h.make(3, SBG_COW, 200);
        for (sbg_entity* e : {boat, cow, fish}) sbg_entities_add(list.get(), e);
        sbg_entity_values(cow)->network = 31;
        if (flags != 0) {
            for (sbg_entity* e : {boat, cow, fish}) sbg_entity_values(e)->shadow = 1;
            sbg_entities_me(list.get(), 7);
            sbg_boat_read(boat, "0,0;p7;e31");
        }
        CHECK(sbg_entities_tick(list.get(), 0.05f) == SBG_OK);
        CHECK(sbg_vehicle_of(cow) == 1 && sbg_vehicle_of(fish) == SBG_NONE && sbg_entity_values(cow)->z == static_cast<double>(0.84f));
        if (flags == 0) {
            const double from[3] = {0, 70, 0.3};
            const float down[3] = {0, -1, 0};
            float at = 0;
            CHECK(sbg_boats_cross(list.get(), from, down, 9, &at) == 1 && at > 5 && at < 6 && sbg_boats_cross(list.get(), from, down, 2, &at) == SBG_NONE);
            double spot[3];
            CHECK(sbg_boats_spot(list.get(), 0, 0, 0, spot) == 0);  // in no world is no room
        }
    }
}

void oars() {
    const auto of = [](int32_t keys) {
        float out[2];
        sbg_oars_of_keys(keys, out);
        return std::to_string(sbg_oar_steps(out[0])) + "," + std::to_string(sbg_oar_steps(out[1]));
    };
    CHECK(of(0) == "0,0" && of(SBG_KEY_FORWARD) == "2,2" && of(SBG_KEY_FORWARD | SBG_KEY_RIGHT) == "2,1" && of(SBG_KEY_RIGHT) == "2,0" && of(SBG_KEY_LEFT) == "0,2");
    CHECK(of(SBG_KEY_BACKWARD | SBG_KEY_RIGHT) == "-1,-2" && of(SBG_KEY_BACKWARD | SBG_KEY_LEFT) == "-2,-1" && of(15) == "0,0");
    CHECK(sbg_oar(NAN) == 0 && sbg_oar(3) == 1 && sbg_oar_of_steps(-9) == -1);
    sbg_stroke s{};
    float turn[3];
    CHECK(sbg_stroke_turn(&s, 0, turn) == 0);
    sbg_stroke_step(&s, 1, 0, 0.1f);
    CHECK(sbg_stroke_turn(&s, 0, turn) == 1 && sbg_stroke_turn(&s, 1, turn) == 0 && sbg_stroke_turn(&s, 2, turn) == 0 && sbg_stroke_turn(nullptr, 0, turn) == 0);
}

}  // namespace

int main(int argc, char** argv) {
    oars();
    who_holds_on_to_whom();
    a_scripts_seats();
    what_is_refused();
    the_player_of_this_machine();
    if (argc > 1) {
        CHECK(sbg_engine(engine_at(argv[1])) == SBG_OK);
        if (failures == 0) in_a_list();
    }
    return report();
}
