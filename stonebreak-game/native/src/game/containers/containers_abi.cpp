// stonebreak/containers.h
#include "game/abi.hpp"
#include "game/containers/containers.hpp"
#include "game/handle.hpp"

#include <algorithm>
#include <utility>

using namespace stonebreak;
using abi::give;
using abi::guard;
using abi::maybe;
using abi::need;

namespace {

const Content& of(sbg_content* c) { return need(c, "content").content; }
Smelter& of(sbg_smelter* s) { return *need(s, "smelter").it; }
const Smelter& of(const sbg_smelter* s) { return *need(s, "smelter").it; }
Holder& of(sbg_holder* h) { return static_cast<Holder&>(need(h, "holder")); }
const Holder& of(const sbg_holder* h) { return static_cast<const Holder&>(need(h, "holder")); }
Containers& of(sbg_containers* c) { return need(c, "containers").it; }
const Containers& of(const sbg_containers* c) { return need(c, "containers").it; }

template <class Act>
int32_t doing(const Act& act) {
    return guard(SBG_ERROR, [&] {
        act();
        return SBG_OK;
    });
}

}  // namespace

int32_t sbg_dictionaries(sbg_content* content, sbg_member_fn member, void* user) {
    return doing([&] { dictionaries::each(of(content), [&](const std::string& name, int32_t item) { member(user, name.c_str(), item); }); });
}

// ---- smelting ---------------------------------------------------------------------------------------------------------------------------

sbg_smelter* sbg_smelter_create(sbg_content* content) {
    return guard(nullptr, [&] { return new sbg_smelter{std::make_shared<Smelter>(of(content))}; });
}
void sbg_smelter_destroy(sbg_smelter* smelter) { delete smelter; }
int32_t sbg_smelter_load(sbg_smelter* smelter, int32_t counts[2]) {
    return doing([&] {
        const Smelter::Counts n = of(smelter).load();
        if (counts != nullptr) {
            counts[0] = n.recipes;
            counts[1] = n.fuels;
        }
    });
}
int32_t sbg_smelter_add(sbg_smelter* smelter, const sbg_smelt* recipe) {
    return guard(SBG_ERROR, [&] { return of(smelter).add(need(recipe, "recipe")) ? 1 : 0; });
}
int32_t sbg_smelter_count(const sbg_smelter* smelter) {
    return guard(SBG_ERROR, [&] { return of(smelter).count(); });
}
const sbg_smelt* sbg_smelter_recipe(const sbg_smelter* smelter, int32_t index) {
    return guard(nullptr, [&] { return of(smelter).recipe(index); });
}
int32_t sbg_smelter_find(const sbg_smelter* smelter, int32_t item) { return smelter == nullptr ? SBG_NONE : smelter->it->find(item); }
int32_t sbg_smelter_burns(sbg_smelter* smelter, int32_t item, int32_t ticks) {
    return doing([&] { of(smelter).burns(item, ticks); });
}
int32_t sbg_smelter_burn_ticks(const sbg_smelter* smelter, int32_t item) { return smelter == nullptr ? 0 : smelter->it->burn_ticks(item); }

// ---- holders ----------------------------------------------------------------------------------------------------------------------------

sbg_holder* sbg_holder_create(sbg_content* content, int32_t kind, int32_t x, int32_t y, int32_t z) {
    return guard(nullptr, [&] { return make_holder(of(content), kind, {x, y, z})->keep(); });
}
void sbg_holder_drop(sbg_holder* holder) {
    if (holder != nullptr) of(holder).drop();
}
int32_t sbg_holder_state(const sbg_holder* holder, char* out, int32_t cap) {
    return guard(SBG_ERROR, [&] { return give(std::string_view(of(holder).state()), out, cap); });
}
int32_t sbg_holder_read(sbg_holder* holder, const char* state) {
    return doing([&] { of(holder).read(maybe(state)); });
}
int32_t sbg_holder_slots(const sbg_holder* holder, const sbg_slot** out) {
    return guard(SBG_ERROR, [&] {
        const auto slots = of(holder).view();
        if (out != nullptr) *out = slots.data();
        return static_cast<int32_t>(slots.size());
    });
}
int32_t sbg_holder_slot_state(const sbg_holder* holder, int32_t slot, char* out, int32_t cap) {
    return guard(SBG_ERROR, [&] { return give(of(holder).get(slot).state, out, cap); });
}
int32_t sbg_holder_set(sbg_holder* holder, int32_t slot, const sbg_stack* stack) {
    return doing([&] { of(holder).set(slot, stacks::of(need(stack, "stack"))); });
}
int32_t sbg_holder_fill(sbg_holder* holder, const sbg_stack* from, int32_t apply) {
    return guard(SBG_ERROR, [&] { return of(holder).fill(stacks::of(need(from, "stack")), apply != 0); });
}
int32_t sbg_holder_accepts(sbg_content* content, int32_t kind, int32_t item) {
    return guard(SBG_ERROR, [&] { return accepts(of(content), kind, item) ? 1 : 0; });
}
int32_t sbg_holder_last(const sbg_holder* holder) {
    return guard(SBG_ERROR, [&] { return of(holder).last(); });
}
void sbg_holder_sent(sbg_holder* holder, int32_t number) {
    if (holder != nullptr) of(holder).sent(number);
}
int32_t sbg_holder_echo(sbg_holder* holder, const char* state, int32_t ack) {
    return doing([&] { of(holder).echo(maybe(state), ack); });
}
int32_t sbg_holder_corrected(sbg_holder* holder, char* out, int32_t cap) {
    return guard(SBG_ERROR, [&] { return give(of(holder).corrected(), out, cap); });
}
void sbg_holder_watch(sbg_holder* holder, sbg_holder_changed_fn changed, void* user) {
    if (holder != nullptr) of(holder).watch(changed, user);
}
const sbg_furnace* sbg_holder_furnace(const sbg_holder* holder) {
    const auto* f = holder == nullptr ? nullptr : dynamic_cast<const Furnace*>(&of(holder));
    return f == nullptr ? nullptr : &f->shown();
}
const sbg_fire_spot* sbg_holder_fire(const sbg_holder* holder) {
    const auto* f = holder == nullptr ? nullptr : dynamic_cast<const Fire*>(&of(holder));
    return f == nullptr ? nullptr : f->spots();
}

// ---- a world's ------------------------------------------------------------------------------------------------------------------------

sbg_containers* sbg_containers_create(sbg_content* content, sbg_world* world, const sbg_smelter* smelter, const sbg_containers_host* host) {
    return guard(nullptr, [&] {
        return new sbg_containers{{of(content), world, smelter == nullptr ? nullptr : smelter->it, host == nullptr ? sbg_containers_host{} : *host}};
    });
}
int32_t sbg_containers_attach(sbg_containers* containers) {
    return doing([&] { of(containers).attach(); });
}
void sbg_containers_close(sbg_containers* containers) {
    if (containers != nullptr) containers->it.close();
}
void sbg_containers_destroy(sbg_containers* containers) { delete containers; }

int32_t sbg_containers_tick(sbg_containers* containers, float seconds) {
    return doing([&] { of(containers).tick(seconds); });
}
int32_t sbg_containers_cube(sbg_containers* containers, int32_t what, int64_t cx, int64_t cy, int64_t cz) {
    return doing([&] {
        Containers& all = of(containers);
        const CubePos at{cx, cy, cz};
        if (what == SBG_CUBE_GONE) {
            all.gone(at);
            return;
        }
        const World::CubeRef cube = all.cube(at);
        if (!cube) return;
        switch (what) {
            case SBG_CUBE_INSTALLED: all.installed(*cube); return;
            case SBG_CUBE_LEAVING: all.leaving(*cube); return;
            case SBG_CUBE_STAYS: all.stays(*cube); return;
            case SBG_CUBE_SAVING: all.flush(*cube); return;
            default: throw Error("nothing happens to holders then: " + std::to_string(what));
        }
    });
}
int32_t sbg_containers_freeze(sbg_containers* containers) {
    return doing([&] { of(containers).freeze(); });
}

const int64_t* sbg_containers_versions(const sbg_containers* containers) { return containers == nullptr ? nullptr : containers->it.versions(); }
int32_t sbg_containers_list(const sbg_containers* containers, int32_t kind, sbg_held_at* out, int32_t cap) {
    return guard(SBG_ERROR, [&] {
        const auto all = of(containers).all(kind);
        for (size_t i = 0; out != nullptr && i < std::min(all.size(), static_cast<size_t>(std::max(0, cap))); i++) {
            const Pos& p = all[i]->pos;
            out[i] = {all[i].get(), static_cast<int32_t>(p.x), static_cast<int32_t>(p.y), static_cast<int32_t>(p.z), 0};
        }
        return static_cast<int32_t>(all.size());
    });
}
sbg_holder* sbg_containers_get(sbg_containers* containers, int32_t kind, int32_t x, int32_t y, int32_t z, int32_t make) {
    return guard(nullptr, [&]() -> sbg_holder* {
        const auto holder = make != 0 ? of(containers).need(kind, {x, y, z}) : of(containers).find(kind, {x, y, z});
        return holder ? holder->keep() : nullptr;
    });
}

int32_t sbg_containers_placed(sbg_containers* containers, int32_t kind, int32_t x, int32_t y, int32_t z) {
    return doing([&] { of(containers).placed(kind, {x, y, z}); });
}
int32_t sbg_containers_broken(sbg_containers* containers, int32_t kind, int32_t x, int32_t y, int32_t z, const double near[3]) {
    return doing([&] { of(containers).broken(kind, {x, y, z}, near); });
}
int32_t sbg_containers_persist(sbg_containers* containers, int32_t kind, int32_t x, int32_t y, int32_t z) {
    return doing([&] { of(containers).persist(kind, {x, y, z}); });
}
int32_t sbg_containers_echo(sbg_containers* containers, int32_t kind, int32_t x, int32_t y, int32_t z, const char* state, int32_t ack) {
    return doing([&] { of(containers).need(kind, {x, y, z})->echo(maybe(state), ack); });
}
int32_t sbg_containers_cook(sbg_containers* containers, int32_t x, int32_t y, int32_t z, int32_t item) {
    return guard(SBG_ERROR, [&] { return of(containers).cook({x, y, z}, item) ? 1 : 0; });
}

int32_t sbg_chest_view(sbg_containers* containers, int32_t x, int32_t y, int32_t z, int32_t player, int32_t open) {
    return doing([&] { of(containers).view_chest({x, y, z}, player, open != 0); });
}
int32_t sbg_chest_leave(sbg_containers* containers, int32_t player) {
    return doing([&] { of(containers).leave_chests(player); });
}
int32_t sbg_chest_viewers(const sbg_containers* containers, int32_t x, int32_t y, int32_t z) {
    return guard(SBG_ERROR, [&] { return of(containers).viewers({x, y, z}); });
}
