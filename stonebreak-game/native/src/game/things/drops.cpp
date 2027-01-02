// What lies about until somebody takes it, and how it gets there.
//
// A drop is a small box with its place in the middle. The engine sweeps it through the blocks once a tick: it falls through flowers, torches and water,
// lies on snow and treads as high as they are, slides up them along the ground as a player does, and stops at walls. The bounce, and what happens when a
// block is put onto it, which no sweep undoes, are here.
#include "game/things/thing.hpp"

#include "game/drops.hpp"
#include "game/halves.hpp"
#include "game/inventory.hpp"
#include "game/java_math.hpp"
#include "game/living/types.hpp"
#include "game/world_rules.hpp"
#include "stonebreak/player.h"

#include <algorithm>
#include <array>
#include <cmath>
#include <numbers>
#include <optional>
#include <string>

namespace stonebreak::things {

namespace {

constexpr float kStays = 300.0f;  // seconds
constexpr float kWait = 0.5f;     // or whoever throws one has it back in the same tick
constexpr float kMerge = 2.0f;
constexpr float kGravity = 12.0f;
constexpr float kAir = 0.995f;
constexpr float kGround = 0.9f;
constexpr float kBounce = 0.4f;
constexpr float kRestSpeed = 0.2f;

constexpr uint32_t kMask = SBG_STOPS_MOB;

[[noreturn]] void failed(const char* what) { throw Error(std::string(what) + ": " + cp_last_error()); }

// Nothing of the cell is in a drop's way.
bool open(cp_world* physics, const Cell& c) {
    const living::Origin o(physics);
    const double x = static_cast<double>(c[0] - static_cast<int64_t>(o.x)), z = static_cast<double>(c[2] - static_cast<int64_t>(o.z));
    return cp_cell_top(physics, c[0], c[1], c[2], x, z, x + 1.0, z + 1.0, kMask) <= 0;
}

template <size_t N>
std::optional<Vec3d> nearest_open(cp_world* physics, const std::array<Cell, N>& cells, const Vec3d* near) {
    int32_t best = 0;
    if (physics != nullptr) {
        double from[3];
        if (near != nullptr) {
            const living::Origin o(physics);
            give({near->x - o.x, near->y - o.y, near->z - o.z}, from);
        }
        best = cp_nearest_open_cell(physics, cells[0].data(), static_cast<int32_t>(N), near == nullptr ? nullptr : from, kMask);
    }
    if (best < 0) return std::nullopt;
    const Cell& c = cells[static_cast<size_t>(best)];
    return Vec3d{static_cast<double>(c[0]) + 0.5, static_cast<double>(c[1]) + 0.5, static_cast<double>(c[2]) + 0.5};
}

// The cell itself first, the sides, below, and above last: what comes out there climbs through whatever stands on the block.
std::optional<Vec3d> spawn_cell(cp_world* physics, const Cell& c, const Vec3d* near) {
    const auto [x, y, z] = c;
    return nearest_open<7>(physics, {{{x, y, z}, {x + 1, y, z}, {x - 1, y, z}, {x, y, z + 1}, {x, y, z - 1}, {x, y - 1, z}, {x, y + 1, z}}}, near);
}

// Out of a block, on the side it came from. Above only when that is all there is: all four sides are as near from a place straight below.
std::optional<Vec3d> way_out(cp_world* physics, const Cell& c, const Vec3d* near) {
    const auto [x, y, z] = c;
    if (const auto side = nearest_open<5>(physics, {{{x + 1, y, z}, {x - 1, y, z}, {x, y, z + 1}, {x, y, z - 1}, {x, y - 1, z}}}, near)) return side;
    return nearest_open<1>(physics, {{{x, y + 1, z}}}, near);
}

Cell cell_of(const Vec3d& p) { return {java::floor_long(p.x), java::floor_long(p.y), java::floor_long(p.z)}; }

double within(double v, double low, double high) { return std::min(high, std::max(v, low)); }

class Drop final : public Thing {
public:
    Drop(const sbg_entity_desc& desc, const sbg_thing_host& host, const Content& content, const sbg_stack& stack)
        : Thing(desc, host, &content), block_(desc.type == SBG_BLOCK_DROP), stacked_(stack.count), state_(stacks::of(stack).state) {
        if (desc.type != SBG_BLOCK_DROP && desc.type != SBG_ITEM_DROP) throw Error("not a kind of drop");
        v.item = stack.item;
        v.count = stack.count;
        v.left = kStays;
        v.wait = kWait;
        v.phase = static_cast<float>(next_double() * std::numbers::pi * 2.0);
        const sbg_entity_type& t = type();
        s.health = s.max_health = t.max_health;
        size(t.width, t.height, t.length);
        s.vx = static_cast<float>(next_double() - 0.5) * 2.0f;
        s.vy = 2.0f;
        s.vz = static_cast<float>(next_double() - 0.5) * 2.0f;
    }

    int32_t tick(float seconds) override {
        live(seconds);
        return SBG_LIVED_MOVED;
    }

    bool keep(saves::EntityRecord& to) override {
        auto& kept = to.values;
        const auto whole = [](int32_t n) { return saves::SavedValue{SBG_VALUE_WHOLE, n, 0, {}}; };
        if (block_) {
            const sbg_block* const b = content().block(v.item);
            if (b == nullptr) throw Error("a drop of a block that there is not");
            kept["blockType"] = {SBG_VALUE_TEXT, 0, 0, b->name};
        } else {
            if (stacked_ <= 0 || v.item == content().blocks.AIR) {
                log::warn("An item drop without an item is saved");
                return true;
            }
            kept["itemId"] = whole(v.item);
            kept["isBlockType"] = {SBG_VALUE_FLAG, content().block(v.item) != nullptr ? 1 : 0, 0, {}};
            kept["itemCount"] = whole(stacked_);
            if (state_) kept["itemState"] = {SBG_VALUE_TEXT, 0, 0, *state_};  // a full bucket is full again
        }
        kept["despawnTimer"] = {SBG_VALUE_REAL, 0, v.left, {}};
        kept["stackCount"] = whole(v.count);
        return true;
    }

    void restored(const saves::EntityRecord& from) override {
        Entity::restored(from);
        const auto value = [&](std::string_view name) {
            const auto it = from.values.find(name);
            return it == from.values.end() ? saves::SavedValue{} : it->second;
        };
        v.count = std::max(1, value("stackCount").whole);
        v.left = value("despawnTimer").real;
    }

    sbg_drop_state v{};

    ItemStack stack() const { return {v.item, v.count, block_ ? std::nullopt : state_}; }

private:
    void live(float seconds);
    void move(float seconds);
    void free(cp_world* physics, const Vec3d& before);
    void merge();
    bool same_kind(const Drop& o) const {
        return block_ == o.block_ && v.item == o.v.item && (block_ || stacks::states_match(content(), v.item, state_, o.state_));
    }

    const bool block_;
    const int32_t stacked_;  // in the stack it was made of
    const std::optional<std::string> state_;
};

void Drop::live(float seconds) {
    if (!alive()) return;
    v.left -= seconds;
    if (v.left <= 0) {
        s.alive = 0;
        return;
    }
    if (v.wait > 0) v.wait -= seconds;

    s.age += seconds;
    // Only blocks drift in a current.
    if (block_ && s.in_water != 0) {
        if (cp_world* const physics = place().physics()) {
            const living::Origin o(physics);
            cp_fluid_sample water{};
            const double y = s.y - o.y;
            if (cp_fluid_measure(physics, s.x - o.x, y, s.z - o.z, s.height, s.width * 0.5f, y, s.height, SBG_FLUID_WATER, &water) != CP_OK) failed("cp_fluid_measure");
            if (water.flow_samples != 0) {
                s.vx += water.flow_x * seconds;
                s.vy += water.flow_y * seconds;
                s.vz += water.flow_z * seconds;
            }
        }
    }
    if (s.on_ground == 0 && s.in_water == 0) s.vy -= kGravity * seconds;
    s.vx *= kAir;
    s.vy *= kAir;
    s.vz *= kAir;
    move(seconds);
    if (s.on_ground != 0) {
        s.vx *= kGround;
        s.vz *= kGround;
        if (std::fabs(s.vx) < 0.005f) s.vx = 0;
        if (std::fabs(s.vz) < 0.005f) s.vz = 0;
    }

    if (v.wait <= 0 && in_world() && s.shadow == 0) {
        const int32_t taken = things().take == nullptr ? 0 : asked(things().take(things().user, who(), v.count));
        if (taken >= v.count) {
            s.alive = 0;
        } else if (taken > 0) {
            v.count -= taken;
        }
    }
    if (in_world() && alive()) merge();
    if (s.y < living::kBottom) s.alive = 0;
}

void Drop::move(float seconds) {
    cp_world* const physics = place().physics();
    if (physics == nullptr) {
        put(along(at(), seconds, {s.vx, s.vy, s.vz}));
        s.on_ground = s.in_water = 0;
        return;
    }
    const living::Origin o(physics);
    const Vec3d before = at();
    const float fall = -s.vy;

    cp_body b{};
    b.x = s.x - o.x;
    b.y = s.y - o.y;
    b.z = s.z - o.z;
    b.vx = s.vx;
    b.vy = s.vy;
    b.vz = s.vz;
    b.half_x = s.width / 2.0f;
    b.half_z = s.length / 2.0f;
    b.below = b.above = s.height / 2.0f;
    b.step_height = SBG_PLAYER_STEP;
    b.partial_step_height = SBG_PLAYER_PARTIAL_STEP;
    b.mask = kMask;
    b.flags = s.on_ground != 0 ? CP_BODY_ON_GROUND : 0U;
    if (cp_move(physics, &b, seconds) != CP_OK) failed("cp_move");

    put({b.x + o.x, b.y + o.y, b.z + o.z});
    s.vx = b.vx;
    s.vy = b.vy;
    s.vz = b.vz;
    s.on_ground = (b.flags & CP_BODY_ON_GROUND) != 0 ? 1 : 0;
    if ((b.contacts & CP_CONTACT_GROUND) != 0 && fall > 0) {
        // The tick it lands in adds its whole gravity, so bounces do not get smaller than this; at or below it the drop is at rest, or it would hop
        // there for ever.
        const float rest = java::max(kRestSpeed, kBounce * (kGravity * seconds) / (1.0f - kBounce));
        const float bounce = fall * kBounce;
        s.vy = bounce < rest ? 0.0f : bounce;
    }

    const double half_w = s.width / 2.0, half_h = s.height / 2.0, half_l = s.length / 2.0;
    const cp_aabb box = {s.x - half_w - o.x, s.y - half_h - o.y, s.z - half_l - o.z, s.x + half_w - o.x, s.y + half_h - o.y, s.z + half_l - o.z};
    if (cp_overlaps(physics, &box, kMask) == 1) free(physics, before);
    // Where it is now: gravity and the current of the next tick go by it.
    const Cell c = cell_of(at());
    s.in_water = water(c[0], c[1], c[2]) ? 1 : 0;
}

// Out of the block it is in, which the cell of its middle decides: open, and only an edge is in the next one: back into its own; lower than a whole
// block: on top of it; a whole one: out at the side it came from, at rest, and if there is none it stays.
void Drop::free(cp_world* physics, const Vec3d& before) {
    Vec3d p = at();
    const Cell c = cell_of(p);
    const double x = static_cast<double>(c[0]), y = static_cast<double>(c[1]), z = static_cast<double>(c[2]);
    const double half_w = s.width / 2.0, half_h = s.height / 2.0, half_l = s.length / 2.0;
    if (open(physics, c)) {
        put({within(p.x, x + half_w, x + 1 - half_w), within(p.y, y + half_h, y + 1 - half_h), within(p.z, z + half_l, z + 1 - half_l)});
        return;
    }
    const living::Origin o(physics);
    const float top = cp_cell_top(physics, c[0], c[1], c[2], p.x - half_w - o.x, p.z - half_l - o.z, p.x + half_w - o.x, p.z + half_l - o.z, kMask);
    if (top < 1.0f) {
        p.y = std::max(p.y, static_cast<double>(static_cast<float>(c[1]) + top) + half_h);
        put(p);
        s.vy = 0;
        s.on_ground = 1;
        return;
    }
    if (const auto out = way_out(physics, c, &before)) {
        put(*out);
        rest();
        s.on_ground = 0;
    }
}

// Others of its kind near by become part of it, so that everything lies in one drop and is taken once.
void Drop::merge() {
    const Around a = around();
    if (!a.others) return;
    const int32_t most = block_ ? 64 : stacks::most(content(), v.item);
    a.others.each([&](Entity& e) {
        if (v.count >= most) return false;
        if (&e == this || e.s.type != s.type || !e.alive() || e.s.shadow != 0) return true;
        auto* const o = dynamic_cast<Drop*>(&e);
        if (o == nullptr || !same_kind(*o) || java::add(v.count, o->v.count) > most || !(distance(at(), o->at()) <= kMerge)) return true;
        v.count = java::add(v.count, o->v.count);
        v.wait = java::max(v.wait, o->v.wait);
        v.left = java::max(v.left, o->v.left);
        o->s.alive = 0;
        return true;
    });
}

// ---- Where they come from -------------------------------------------------------------------------------------------------------------------

constexpr float kScatter = 0.5f;
constexpr float kPopLow = 1.0f, kPopHigh = 3.0f;
constexpr float kSpitLow = 0.5f, kSpitHigh = 1.5f;
constexpr float kSpitUpLow = 0.25f, kSpitUpHigh = 0.6f;

void begin(const Vec3d& p, const Vec3f& v, sbg_falling& out) {
    out.x = p.x;
    out.y = p.y;
    out.z = p.z;
    out.vx = v.x;
    out.vy = v.y;
    out.vz = v.z;
}

void thrown(cp_world* physics, const Vec3d& at, const Vec3d* near, const sbg_random& random, sbg_falling& out) {
    const auto side = [&] { return static_cast<float>(next_double(random) - 0.5); };
    const auto between = [&](float low, float high) { return low + static_cast<float>(next_double(random)) * (high - low); };
    const std::optional<Vec3d> cell = near == nullptr ? std::nullopt : spawn_cell(physics, cell_of(at), near);
    if (cell) {
        Vec3f way{static_cast<float>(near->x - cell->x), 0, static_cast<float>(near->z - cell->z)};
        if (way.length_squared() < 1e-6f) {
            way.x = side();
            way.z = side();
        }
        const float speed = between(kSpitLow, kSpitHigh);
        way = way.normalized() * speed;
        const float up = between(kSpitUpLow, kSpitUpHigh);
        begin(*cell, {way.x + 0.0f, way.y + up, way.z + 0.0f}, out);
        return;
    }
    const double x = at.x + (next_double(random) - 0.5) * kScatter;
    const double z = at.z + (next_double(random) - 0.5) * kScatter;
    const float vx = side() * kPopHigh;
    const float vy = between(kPopLow, kPopHigh);
    const float vz = side() * kPopHigh;
    begin({x, at.y + 0.5f, z}, {vx, vy, vz}, out);
}

void broken(const Content& content, cp_world* physics, const Vec3d& at, int32_t block, TextView raw, int32_t tool, int32_t layers, const Vec3d* near,
            const sbg_random& random, std::vector<sbg_falling>& out) {
    if (const auto half = halves::of(content, block, raw); half && halves::full(*half)) {
        broken(content, physics, at, half->low, std::nullopt, tool, 0, near, random, out);
        broken(content, physics, at, half->high, std::nullopt, tool, 0, near, random, out);
        return;
    }
    for (const sbg_rolled& r : drops::of_broken(content, block, raw, tool, layers, random)) {
        const bool of_block = content.block(r.item) != nullptr;
        if (r.item == content.blocks.AIR || r.count <= 0) continue;
        for (int32_t i = 0; i < (of_block ? r.count : 1); ++i) {  // blocks lie about one by one
            sbg_falling f{};
            f.item = r.item;
            f.count = of_block ? 1 : r.count;
            f.block = of_block ? 1 : 0;
            thrown(physics, at, near, random, f);
            out.push_back(f);
        }
    }
}

}  // namespace

std::optional<ItemStack> drop_stack(const Entity& e) {
    const auto* const drop = dynamic_cast<const Drop*>(&e);
    return drop == nullptr ? std::nullopt : std::optional(drop->stack());
}

}  // namespace stonebreak::things

using namespace stonebreak;
using namespace stonebreak::things;
using abi::guard;
using abi::need;

sbg_entity* sbg_drop_create(const sbg_entity_desc* desc, const sbg_thing_host* host, sbg_content* content, const sbg_stack* stack) {
    return guard(nullptr, [&]() -> sbg_entity* {
        return new Drop(need(desc, "description"), need(host, "host of the thing"), need(content, "content").content, need(stack, "stack"));
    });
}
sbg_drop_state* sbg_drop_values(sbg_entity* e) {
    auto* const drop = dynamic_cast<Drop*>(e);
    return drop == nullptr ? nullptr : &drop->v;
}

int32_t sbg_drop_thrown(void* physics, const double at[3], const double near[3], const sbg_random* random, sbg_falling* out) {
    return guard(SBG_ERROR, [&] {
        const Vec3d to = near == nullptr ? Vec3d{} : doubles(near);
        thrown(static_cast<cp_world*>(physics), doubles(&need(at, "place")), near == nullptr ? nullptr : &to, need(random, "dice"), need(out, "room for the answer"));
        return SBG_OK;
    });
}

int32_t sbg_drops_broken(sbg_content* content, void* physics, const double at[3], int32_t block, const char* raw, int32_t tool, int32_t layers, const double near[3],
                         const sbg_random* random, sbg_falling* out, int32_t cap) {
    return guard(SBG_ERROR, [&] {
        const Vec3d to = near == nullptr ? Vec3d{} : doubles(near);
        std::vector<sbg_falling> all;
        broken(need(content, "content").content, static_cast<cp_world*>(physics), doubles(&need(at, "place")), block, abi::maybe(raw), tool, layers,
               near == nullptr ? nullptr : &to, need(random, "dice"), all);
        std::copy_n(all.begin(), std::min(all.size(), static_cast<size_t>(std::max(cap, 0))), out);
        return static_cast<int32_t>(all.size());
    });
}

int32_t sbg_drop_cell(void* physics, const int64_t cell[3], int32_t inside, const double near[3], double out[3]) {
    return guard(SBG_ERROR, [&] {
        need(cell, "cell");
        const Vec3d to = near == nullptr ? Vec3d{} : doubles(near);
        const auto found = (inside != 0 ? way_out : spawn_cell)(static_cast<cp_world*>(physics), {cell[0], cell[1], cell[2]}, near == nullptr ? nullptr : &to);
        if (found) give(*found, &need(out, "room for the answer"));
        return found ? 1 : 0;
    });
}
