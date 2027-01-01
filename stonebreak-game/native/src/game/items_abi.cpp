// stonebreak/items.h
#include "game/abi.hpp"
#include "game/handle.hpp"
#include "game/inventory.hpp"
#include "game/items.hpp"

#include <algorithm>
#include <span>

using namespace stonebreak;
using abi::give;
using abi::guard;
using abi::need;

struct sbg_inventory {
    Inventory it;
};

namespace {

const Content& of(sbg_content* c) { return need(c, "content").content; }

std::optional<std::string> state_of(const char* s) { return s == nullptr ? std::nullopt : std::optional<std::string>(s); }

// The slots of a caller, and the states they point to: what a state is moved to gets the pointer it came from.
struct Borrowed {
    std::vector<ItemStack> stacks;
    std::vector<const char*> pointers;

    Borrowed(const sbg_stack* from, int32_t count) {
        for (int32_t i = 0; i < count; i++) {
            stacks.push_back(stacks::of(from[i]));
            pointers.push_back(from[i].state);
        }
    }
    const char* pointer(const std::optional<std::string>& state) const {
        if (!state) return nullptr;
        const auto it = std::find_if(pointers.begin(), pointers.end(), [&](const char* p) { return p != nullptr && *state == p; });
        return it == pointers.end() ? nullptr : *it;
    }
    sbg_stack plain(const ItemStack& s) const { return {s.item, s.count, pointer(s.state)}; }
};

template <class Act>
int32_t changing(sbg_inventory* inventory, sbg_slot_change* change, const Act& act) {
    return guard(SBG_ERROR, [&] {
        sbg_slot_change c{0, -1, -1};
        const int32_t result = act(need(inventory, "inventory").it, c);
        if (change != nullptr) *change = c;
        return result;
    });
}

int32_t rolled(const std::vector<sbg_rolled>& from, sbg_rolled* out, int32_t cap) {
    std::copy_n(from.begin(), std::min(from.size(), static_cast<size_t>(std::max(0, cap))), out);
    return static_cast<int32_t>(from.size());
}

template <class To>
int32_t maybe_write(const std::optional<To>& made, To* out) {
    if (made && out != nullptr) *out = *made;
    return made ? 1 : 0;
}

}  // namespace

// ---- stacks -------------------------------------------------------------------------------------------------------------------------

int32_t sbg_stack_most(sbg_content* content, int32_t item) {
    return guard(SBG_ERROR, [&] { return stacks::most(of(content), item); });
}
int32_t sbg_stack_states_match(sbg_content* content, int32_t item, const char* a, const char* b) {
    return guard(SBG_ERROR, [&] { return stacks::states_match(of(content), item, state_of(a), state_of(b)) ? 1 : 0; });
}
int32_t sbg_stack_state(sbg_content* content, int32_t item, const char* state, char* out, int32_t cap) {
    return guard(SBG_ERROR, [&] {
        if (state != nullptr) return give(std::string_view(state), out, cap);
        const char* usual = of(content).block(item) != nullptr ? nullptr : of(content).default_state(item);
        return usual == nullptr ? SBG_NONE : give(std::string_view(usual), out, cap);
    });
}
int32_t sbg_stack_encode(sbg_content* content, const sbg_stack* stack, char* out, int32_t cap) {
    return guard(SBG_ERROR, [&] { return give(std::string_view(stacks::encode(of(content), stacks::of(need(stack, "stack")))), out, cap); });
}
int32_t sbg_stack_decode(sbg_content* content, const char* text, sbg_stack* out, char* state, int32_t cap) {
    return guard(SBG_ERROR, [&] {
        const ItemStack s = stacks::decode(of(content), abi::view(text));
        need(out, "stack") = {s.item, s.count, s.state ? state : nullptr};
        if (s.state && give(std::string_view(*s.state), state, cap) >= cap) throw Error("the state is longer than its room");
        return SBG_OK;
    });
}
int32_t sbg_stacks_fill(sbg_content* content, sbg_stack* slots, int32_t count, sbg_stack* from) {
    return guard(SBG_ERROR, [&] {
        Borrowed all(slots, count);
        ItemStack moving = stacks::of(need(from, "stack"));
        const bool moved = stacks::fill(of(content), all.stacks, moving);
        for (int32_t i = 0; i < count; i++) {
            const ItemStack& s = all.stacks[static_cast<size_t>(i)];
            const bool was_empty = slots[i].count <= 0 || slots[i].item == 0;
            if (was_empty && !s.empty()) {
                slots[i] = {s.item, s.count, from->state};
            } else if (!was_empty) {
                slots[i].count = s.count;
            }
        }
        from->count = moving.count;
        return moved ? 1 : 0;
    });
}
int32_t sbg_stacks_sort(sbg_content* content, sbg_stack* slots, int32_t count) {
    return guard(SBG_ERROR, [&] {
        Borrowed all(slots, count);
        stacks::sort(of(content), all.stacks);
        for (int32_t i = 0; i < count; i++) slots[i] = all.plain(all.stacks[static_cast<size_t>(i)]);
        return SBG_OK;
    });
}

// ---- inventories --------------------------------------------------------------------------------------------------------------------

sbg_inventory* sbg_inventory_create(sbg_content* content) {
    return guard(nullptr, [&] { return new sbg_inventory{Inventory(of(content))}; });
}
void sbg_inventory_destroy(sbg_inventory* inventory) { delete inventory; }
const sbg_slot* sbg_inventory_slots(const sbg_inventory* inventory) { return inventory == nullptr ? nullptr : inventory->it.view(); }
int32_t sbg_inventory_state(const sbg_inventory* inventory, int32_t slot, char* out, int32_t cap) {
    return guard(SBG_ERROR, [&] { return give(need(inventory, "inventory").it.get(slot).state, out, cap); });
}
int32_t sbg_inventory_set(sbg_inventory* inventory, int32_t slot, const sbg_stack* stack) {
    return guard(SBG_ERROR, [&] {
        need(inventory, "inventory").it.set(slot, stacks::of(need(stack, "stack")));
        return SBG_OK;
    });
}
int32_t sbg_inventory_add(sbg_inventory* inventory, const sbg_stack* stack, int32_t apply, sbg_slot_change* change) {
    return changing(inventory, change, [&](Inventory& i, sbg_slot_change& c) { return i.add(stacks::of(need(stack, "stack")), apply != 0, c); });
}
int32_t sbg_inventory_remove(sbg_inventory* inventory, int32_t item, int32_t count, sbg_slot_change* change) {
    return changing(inventory, change, [&](Inventory& i, sbg_slot_change& c) { return i.remove(item, count, c) ? 1 : 0; });
}
int32_t sbg_inventory_count(const sbg_inventory* inventory, int32_t item) {
    return inventory == nullptr ? 0 : inventory->it.count(item);
}
int32_t sbg_inventory_selected(const sbg_inventory* inventory) { return inventory == nullptr ? 0 : inventory->it.selected(); }
int32_t sbg_inventory_select(sbg_inventory* inventory, int32_t slot) { return inventory != nullptr && inventory->it.select(slot) ? 1 : 0; }
int32_t sbg_inventory_sort(sbg_inventory* inventory, int32_t pack) {
    return guard(SBG_ERROR, [&] { return need(inventory, "inventory").it.sort(pack != 0); });
}
int32_t sbg_worn_accepts(sbg_content* content, int32_t worn, int32_t item) {
    return guard(SBG_ERROR, [&] { return worn_accepts(of(content), worn, item) ? 1 : 0; });
}
int32_t sbg_bucket_convert(sbg_inventory* inventory, const sbg_stack* held, const char* state, int32_t apply, sbg_slot_change* change) {
    return changing(inventory, change, [&](Inventory& i, sbg_slot_change& c) {
        return i.convert_bucket(held == nullptr ? ItemStack{} : stacks::of(*held), std::string(abi::view(state)), apply != 0, c) ? 1 : 0;
    });
}
int32_t sbg_starting_items(sbg_content* content, sbg_rolled* out, int32_t cap) {
    return guard(SBG_ERROR, [&] { return rolled(items::starting(of(content)), out, cap); });
}

// ---- items ------------------------------------------------------------------------------------------------------------------------------

int32_t sbg_item_find(sbg_content* content, const char* name) {
    return guard(SBG_ERROR, [&] { return items::find(of(content), abi::view(name)).value_or(SBG_NONE); });
}
int32_t sbg_item_typed_name(const char* name, char* out, int32_t cap) { return name == nullptr ? SBG_NONE : give(items::typed_name(name), out, cap); }
int32_t sbg_item_has_icon(sbg_content* content, int32_t item) {
    return guard(SBG_ERROR, [&] { return items::has_icon(of(content), item) ? 1 : 0; });
}
int32_t sbg_item_food(sbg_content* content, int32_t item, sbg_food* out) {
    return guard(SBG_ERROR, [&] { return maybe_write(items::food(of(content), item), out); });
}
int32_t sbg_item_model_of(sbg_content* content, int32_t item, sbg_item_model* out) {
    return guard(SBG_ERROR, [&] { return maybe_write(items::model(of(content), item), out); });
}
int32_t sbg_item_held_kind(sbg_content* content, int32_t item) {
    return guard(SBG_ERROR, [&] { return items::held_kind(of(content), item); });
}
const sbg_grips* sbg_grips_read(const char* json) {
    return guard(nullptr, [&]() -> const sbg_grips* { return items::read_grips(Json::parse(abi::view(json))).release(); });
}
void sbg_grips_drop(const sbg_grips* grips) { delete static_cast<const items::Grips*>(grips); }

// ---- mining ----------------------------------------------------------------------------------------------------------------------------

float sbg_tool_hardness(const sbg_tool* tool, const char* material, int32_t required_tier, float hardness) {
    return guard(hardness, [&] { return mining::hardness(tool, abi::view(material), required_tier, hardness); });
}
float sbg_tool_factor(const sbg_tool* tool, const char* material, int32_t required_tier) {
    return guard(1.0f, [&] { return mining::factor(tool, abi::view(material), required_tier); });
}
float sbg_item_tool_factor(sbg_content* content, int32_t item, int32_t block) {
    return guard(1.0f, [&] { return mining::factor(of(content), item, block); });
}
float sbg_item_tool_hardness(sbg_content* content, int32_t item, int32_t block, float hardness) {
    return guard(hardness, [&] { return mining::hardness(of(content), item, block, hardness); });
}
float sbg_break_seconds(sbg_content* content, int32_t item, int32_t block) {
    return guard(0.0f, [&] { return mining::seconds(of(content), item, block); });
}

// ---- dice and weapons -----------------------------------------------------------------------------------------------------------------

int32_t sbg_dice_make(int32_t count, int32_t sides, float bonus, sbg_dice* out) {
    return guard(SBG_ERROR, [&] {
        need(out, "result") = dice::make(count, sides, bonus);
        return SBG_OK;
    });
}
int32_t sbg_dice_parse(const char* notation, sbg_dice* out) {
    return guard(SBG_ERROR, [&] {
        need(out, "result") = dice::parse(abi::view(notation));
        return SBG_OK;
    });
}
int32_t sbg_dice_text(const sbg_dice* d, char* out, int32_t cap) {
    return guard(SBG_ERROR, [&] { return give(std::string_view(dice::to_string(need(d, "dice"))), out, cap); });
}
void sbg_dice_near(float average, sbg_dice* out) {
    if (out != nullptr) *out = dice::closest(average);
}
float sbg_dice_roll(const sbg_dice* d, int32_t crit, const sbg_random* random) {
    return guard(0.0f, [&] { return dice::roll(need(d, "dice"), crit != 0, need(random, "chance")); });
}
float sbg_dice_most(const sbg_dice* d, int32_t crit) { return d == nullptr ? 0 : dice::most(*d, crit != 0); }
float sbg_dice_average(const sbg_dice* d) { return d == nullptr ? 0 : dice::average(*d); }

int32_t sbg_roll_attack(const sbg_dice* d, float bonus_crit, const sbg_random* random, sbg_hit* out) {
    return guard(SBG_ERROR, [&] {
        need(out, "result") = combat::attack(need(d, "dice"), bonus_crit, need(random, "chance"));
        return SBG_OK;
    });
}
int32_t sbg_roll_spell(float average, int32_t bonus, const sbg_random* random, sbg_hit* out) {
    return guard(SBG_ERROR, [&] {
        need(out, "result") = combat::spell(average, bonus, need(random, "chance"));
        return SBG_OK;
    });
}
int32_t sbg_roll_tick(float average, int32_t bonus, const sbg_random* random, sbg_hit* out) {
    return guard(SBG_ERROR, [&] {
        need(out, "result") = combat::tick(average, bonus, need(random, "chance"));
        return SBG_OK;
    });
}
int32_t sbg_roll_save(int32_t dc, int32_t modifier, const sbg_random* random) {
    return guard(SBG_ERROR, [&] { return combat::save(dc, modifier, need(random, "chance")) ? 1 : 0; });
}
float sbg_hit_halved(float amount) { return combat::halved(amount); }

int32_t sbg_item_weapon(sbg_content* content, int32_t item, sbg_weapon_stats* out) {
    return guard(SBG_ERROR, [&] {
        const auto w = combat::weapon(of(content), item);
        if (out != nullptr) *out = w.value_or(combat::FIST);
        return w ? 1 : 0;
    });
}
int32_t sbg_item_tooltip(sbg_content* content, int32_t item, char* out, int32_t cap) {
    return guard(SBG_ERROR, [&] { return give(std::string_view(combat::tooltip(of(content), item)), out, cap); });
}
