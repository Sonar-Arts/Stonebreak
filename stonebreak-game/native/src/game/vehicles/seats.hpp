// Seats: who sits where, and that he is carried there (stonebreak/vehicles.h says the rest).
#pragma once

#include "game/living/entity.hpp"
#include "stonebreak/vehicles.h"

#include <span>
#include <string>
#include <string_view>
#include <vector>

namespace stonebreak::vehicles {

using living::Entity;
using living::Ref;

class Seats {
public:
    Seats(Entity& body, int32_t count, bool captor);
    virtual ~Seats() = default;
    Seats(const Seats&) = delete;
    Seats& operator=(const Seats&) = delete;

    int32_t count() const { return static_cast<int32_t>(names_.size()); }
    bool captor() const { return captor_; }

    sbg_seat at(int32_t seat) const;
    // For a vehicle that takes on who bumps into it: whether it has room, and doing that.
    virtual bool invites() const { return false; }
    virtual bool take(Entity&) { return false; }
    virtual void forget() {}  // who sits in it

    // Who the server says is in a seat.
    const std::string& name(int32_t seat) const;
    void set_name(int32_t seat, std::string_view name);
    int32_t seat_naming(int32_t player) const;  // or -1

    float player_offset() const;
    float offset(const Entity& rider) const;
    bool beyond(const Vec3d& p) const;

protected:
    virtual sbg_seat where(int32_t seat) const;  // a script's: its host knows

    Entity& body_;

private:
    size_t place(int32_t seat) const;

    const bool captor_;
    std::vector<std::string> names_;
};

Seats& seats_of(Entity& e);
const Seats& seats_of(const Entity& e);

// What a name says: -1 when it is not of that kind.
constexpr char kPlayer = 'p', kEntity = 'e';
int32_t number_in(std::string_view name, char kind);
std::string name_of(char kind, int32_t number);

// It sits down by the rules here: its host hears of it.
void seat(Entity& rider, Entity& vehicle, int32_t seat);

// The part of a tick that is about seats.
void serve(std::span<const Ref> all);
void follow(std::span<const Ref> all, int32_t me);

}  // namespace stonebreak::vehicles
