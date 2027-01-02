// Who and what comes into a level. Each is made with the next seed of its world, also when nobody gets to see it, and after the dice that say where it
// falls: whatever is rolled here is rolled in the same order on every server.
#include "game/server/level_inside.hpp"

#include "game/java_math.hpp"
#include "game/living/types.hpp"
#include "stonebreak/vehicles.h"

#include <algorithm>
#include <array>

namespace stonebreak::server {

namespace {

constexpr size_t kMostOfABlock = 512;  // things that one block leaves
constexpr float kTossWait = 1.5f;      // seconds until somebody can pick up what was thrown away on purpose

sbg_entity* plain(const living::Ref& e) { return static_cast<sbg_entity*>(e.get()); }

void checked(int32_t result) {
    if (result < 0) throw Error(sbg_last_error());
}

void fly(living::Entity& e, const Vec3f& way) {
    e.s.vx = way.x;
    e.s.vy = way.y;
    e.s.vz = way.z;
}

}  // namespace

// ---- How one is made ------------------------------------------------------------------------------------------------------------------------

living::Ref Inside::make(int32_t type, const Vec3d& at, const Maker& maker) {
    sbg_entity_desc d{};
    d.host = &entity_host_;
    d.place = place_.get();
    d.who = next_who_++;
    d.chance = world_->random().next_entity_seed();
    d.x = at.x;
    d.y = at.y;
    d.z = at.z;
    d.type = type;
    sbg_entity* const made = maker(d);
    if (made == nullptr) throw Error(sbg_last_error());
    const std::lock_guard lock(made_mutex_);
    made_.emplace(d.who, made);
    return living::Ref(made);
}

// A maker keeps what he made as long as it is in the world: who sits in a boat is only there as long as that.
void Inside::let_go(int64_t who) {
    living::Entity* made = nullptr;
    {
        const std::lock_guard lock(made_mutex_);
        if (const auto it = made_.find(who); it != made_.end()) {
            made = it->second;
            made_.erase(it);
        }
    }
    if (made != nullptr) made->let_go();
}

sbg_random Inside::dice(const char* stream) {
    return {&world_->random().stream(stream), [](void* user, int32_t bound) { return static_cast<JavaRandom*>(user)->nextInt(bound); },
            [](void* user) { return static_cast<JavaRandom*>(user)->nextFloat(); }};
}

// ---- Drops ----------------------------------------------------------------------------------------------------------------------------------

living::Ref Inside::make_drop(int32_t type, const Vec3d& at, const ItemStack& stack) {
    const sbg_stack s{stack.item, stack.count, stack.state ? stack.state->c_str() : nullptr};
    return make(type, at, [&](const sbg_entity_desc& d) { return sbg_drop_create(&d, &thing_host_, &handle_, &s); });
}

void Inside::add_drop(int32_t type, const Vec3d& at, const ItemStack& stack, const Vec3f& way) {
    const living::Ref e = make_drop(type, at, stack);
    fly(*e, way);
    entities_->add(*e);
}

living::Ref Inside::drop(const Vec3d& at, const ItemStack& stack, const std::optional<Vec3f>& way) {
    if (stack.empty()) return {};
    const bool block = content().block(stack.item) != nullptr;
    const living::Ref e = make_drop(block ? SBG_BLOCK_DROP : SBG_ITEM_DROP, at, block ? ItemStack{stack.item, stack.count, std::nullopt} : stack);
    if (way) fly(*e, *way);
    entities_->add(*e);
    return e;
}

living::Ref Inside::toss(const Vec3d& at, const Vec3f& way, const ItemStack& stack) {
    if (stack.empty() || (content().block(stack.item) == nullptr && content().item(stack.item) == nullptr)) return {};
    const living::Ref e = drop(at, stack, way);
    sbg_drop_values(plain(e))->wait = kTossWait;
    return e;
}

// A stack stays a stack, also one of blocks.
void Inside::drop_toward(const Vec3d& at, const ItemStack& stack, const double* near) {
    if (stack.empty()) return;
    const sbg_random rolls = dice("drops");
    const double from[3] = {at.x, at.y, at.z};
    sbg_falling f{};
    checked(sbg_drop_thrown(bare_physics(), from, near, &rolls, &f));
    add_drop(SBG_ITEM_DROP, {f.x, f.y, f.z}, stack, {f.vx, f.vy, f.vz});
}

void Inside::break_block(const Vec3d& at, int32_t block, const Text& state, const ItemStack* tool, int32_t snow, const double* near) {
    if (block == world_->blocks().AIR) return;
    int32_t layers = snow;
    if (block == world_->blocks().SNOW && layers <= 0) layers = world_->snow({java::floor_long(at.x), java::floor_long(at.y), java::floor_long(at.z)});
    const sbg_random rolls = dice("drops");
    const double from[3] = {at.x, at.y, at.z};
    std::vector<sbg_falling> all(kMostOfABlock);
    const int32_t n = sbg_drops_broken(&handle_, bare_physics(), from, block, state ? state->c_str() : nullptr, tool == nullptr || tool->empty() ? 0 : tool->item, layers, near,
                                       &rolls, all.data(), static_cast<int32_t>(all.size()));
    checked(n);
    all.resize(std::min(all.size(), static_cast<size_t>(n)));
    for (const sbg_falling& f : all) {
        if (f.block != 0) {
            add_drop(SBG_BLOCK_DROP, {f.x, f.y, f.z}, {f.item, 1, std::nullopt}, {f.vx, f.vy, f.vz});
        } else {
            add_drop(SBG_ITEM_DROP, {f.x, f.y, f.z}, {f.item, f.count, std::nullopt}, {f.vx, f.vy, f.vz});
        }
    }
}

// ---- What flies, and boats ------------------------------------------------------------------------------------------------------------------

living::Ref Inside::arrow(const Vec3d& at, const Vec3f& way, int32_t player) {
    const float v[3] = {way.x, way.y, way.z};
    const living::Ref e = make(SBG_ARROW, at, [&](const sbg_entity_desc& d) { return sbg_arrow_create(&d, &thing_host_, v); });
    e->s.owner = player;
    entities_->add(*e);
    return e;
}

// A staff's: what it is like is the server's to say, so what the client sent with it is not looked at.
living::Ref Inside::fire_bolt(const Vec3d& at, const Vec3f& way, int32_t player, const std::vector<float>&) {
    sbg_bolt_desc b{};
    b.direction[0] = way.x;
    b.direction[1] = way.y;
    b.direction[2] = way.z;
    b.speed = 25.0f;
    b.seconds = 5.0f;
    b.dice = {2, 6, 1};
    const living::Ref e = make(SBG_FIRE_BOLT, at, [&](const sbg_entity_desc& d) { return sbg_bolt_create(&d, &thing_host_, &handle_, &b); });
    e->s.owner = player;
    entities_->add(*e);
    return e;
}

living::Ref Inside::bobber(const Vec3d& at, const Vec3f& way, int32_t player) {
    const float v[3] = {way.x, way.y, way.z};
    const living::Ref e = make(SBG_BOBBER, at, [&](const sbg_entity_desc& d) { return sbg_bobber_create(&d, &thing_host_, &handle_, v); });
    e->s.owner = player;
    entities_->add(*e);
    return e;
}

living::Ref Inside::dinghy(const Vec3d& at, float yaw) {
    if (!ready_for(at)) return {};
    const living::Ref e = make(SBG_DINGHY, at, [&](const sbg_entity_desc& d) { return sbg_boat_create(&d, yaw); });
    entities_->add(*e);
    return e;
}

// ---- Creatures, which the rules make --------------------------------------------------------------------------------------------------------

// On land that is not all there yet one would fall through the world.
bool Inside::ready_for(const Vec3d& at) const {
    const int64_t x = java::floor_long(at.x), y = java::floor_long(at.y), z = java::floor_long(at.z);
    return column_ready(x >> 5, z >> 5) && world_->known({x, y, z}) && world_->known({x, y - 1, z});
}

living::Ref Inside::creature(int32_t type, int32_t look, const Vec3d& at) {
    if (rules_.h.spawn == nullptr || !ready_for(at)) return {};
    const double where[3] = {at.x, at.y, at.z};
    int64_t who = SBG_NONE;
    if (!rules_.yes(rules_.h.spawn, type, look, where, &who)) return {};
    const living::Ref e = entities_->named(who);
    if (e) e->make_room(*world_->cells());
    return e;
}

living::Ref Inside::spawn_creature(int32_t type, const Vec3d& at) {
    if (rules_.h.spawn == nullptr || !ready_for(at)) return {};
    const sbg_entity_type* const kind = living::type_of(type);
    const int32_t look = type == SBG_COW && kind != nullptr ? world_->random().stream("variants").nextInt(kind->look_count) : 0;
    return creature(type, look, at);
}

}  // namespace stonebreak::server
