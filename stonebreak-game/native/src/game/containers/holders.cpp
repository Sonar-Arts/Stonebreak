#include "game/containers/holders.hpp"

#include "game/error.hpp"
#include "game/java.hpp"

#include <algorithm>
#include <utility>

namespace stonebreak {

namespace {

// The value of a "<key>=" part.
std::optional<std::pair<std::string_view, std::string_view>> key_value(std::string_view part) {
    const size_t eq = part.find('=');
    if (eq == std::string_view::npos) return std::nullopt;
    return std::pair(part.substr(0, eq), part.substr(eq + 1));
}

ItemStack clamped(const Content& content, ItemStack s) {
    if (s.empty()) return {};
    s.count = std::min(s.count, stacks::most(content, s.item));
    return s;
}

// A plain stack of a number, which may be nobody's any more.
ItemStack one(const Content& content, int32_t item) {
    if (content.block(item) == nullptr && content.item(item) == nullptr) return {};
    return item == content.blocks.AIR ? ItemStack{} : ItemStack{item, 1, std::nullopt};
}

}  // namespace

// ---- all of them ------------------------------------------------------------------------------------------------------------------------

void Holder::put(size_t slot, ItemStack stack) {
    slots_[slot] = std::move(stack);
    view_[slot] = {slots_[slot].item, slots_[slot].count};
}

ItemStack Holder::get(int32_t slot) const {
    const std::lock_guard lock(mutex_);
    if (slot < 0 || static_cast<size_t>(slot) >= slots_.size()) throw Error("no such slot: " + std::to_string(slot));
    return slots_[static_cast<size_t>(slot)];
}

void Holder::set(int32_t slot, ItemStack stack) {
    const std::lock_guard lock(mutex_);
    if (slot < 0 || static_cast<size_t>(slot) >= slots_.size()) throw Error("no such slot: " + std::to_string(slot));
    put(static_cast<size_t>(slot), std::move(stack));
}

int32_t Holder::fill(ItemStack from, bool apply) {
    if (from.empty()) return 0;
    if (!accepts(content_, kind, from.item)) return from.count;
    const std::lock_guard lock(mutex_);
    std::vector<ItemStack> slots = slots_;
    stacks::fill(content_, slots, from);
    for (size_t i = 0; apply && i < slots.size(); i++) put(i, std::move(slots[i]));
    return from.count;
}

int32_t Holder::last() const {
    const std::lock_guard lock(mutex_);
    for (size_t i = slots_.size(); i-- > 0;) {
        if (!slots_[i].empty()) return static_cast<int32_t>(i);
    }
    return SBG_NONE;
}

std::vector<ItemStack> Holder::stacks() const {
    const std::lock_guard lock(mutex_);
    return slots_;
}

void Holder::clear() {
    const std::lock_guard lock(mutex_);
    for (size_t i = 0; i < slots_.size(); i++) put(i, {});
}

std::string Holder::slots_text() const {
    std::string out;
    for (const ItemStack& s : slots_) {
        if (&s != &slots_.front()) out += '|';
        out += stacks::encode(content_, s);
    }
    return out;
}

void Holder::sent(int32_t number) {
    const std::lock_guard lock(mutex_);
    sent_ = number;
}

bool Holder::takes_slots(int32_t ack) {
    if (ack == SBG_NO_ACK) ack = acked_;
    acked_ = std::max(acked_, ack);
    if (ack < sent_) return false;
    if (!corrected_) corrected_ = slots_text();
    return true;
}

void Holder::echo(TextView, int32_t) { throw Error("nobody corrects a fire"); }

std::optional<std::string> Holder::corrected() {
    const std::lock_guard lock(mutex_);
    return std::exchange(corrected_, std::nullopt);
}

void Holder::watch(sbg_holder_changed_fn changed, void* user) {
    const std::lock_guard lock(mutex_);
    changed_ = changed;
    user_ = user;
}

void Holder::tell() const {
    sbg_holder_changed_fn changed = nullptr;
    void* user = nullptr;
    {
        const std::lock_guard lock(mutex_);
        changed = changed_;
        user = user_;
    }
    if (changed != nullptr) changed(user);
}

sbg_holder* Holder::keep() {
    const std::lock_guard lock(mutex_);
    if (kept_++ == 0) self_ = shared_from_this();
    return this;
}

void Holder::drop() {
    std::shared_ptr<Holder> last;  // goes after the lock
    const std::lock_guard lock(mutex_);
    if (kept_ > 0 && --kept_ == 0) last = std::move(self_);
}

// ---- grids ------------------------------------------------------------------------------------------------------------------------------

namespace {

size_t grid_slots(int32_t kind) { return kind == SBG_CHEST ? SBG_CHEST_SLOTS : kind == SBG_MEAT_RACK ? SBG_RACK_SLOTS : 9; }

}  // namespace

Grid::Grid(const Content& content, int32_t what, const Pos& at) : Holder(content, what, at, grid_slots(what)) {}

std::string_view Grid::prefix(int32_t what) { return what == SBG_CHEST ? "chest:" : what == SBG_MEAT_RACK ? "meat_rack:" : "workbench:"; }

std::string Grid::state() const {
    const std::lock_guard lock(mutex_);
    return std::string(prefix(kind)) + "grid=" + slots_text();
}

void Grid::read_locked(TextView state) {
    constexpr std::string_view key = "grid=";
    std::vector<std::string_view> parts;
    if (state && state->starts_with(prefix(kind))) {
        for (const std::string_view part : java::split(state->substr(prefix(kind).size()), ';')) {
            if (!part.starts_with(key)) continue;
            parts = java::split_all(part.substr(key.size()), '|');
            break;
        }
    }
    for (size_t i = 0; i < slots_.size(); i++) put(i, i < parts.size() ? clamped(content_, stacks::decode(content_, parts[i])) : ItemStack{});
}

void Grid::read(TextView state) {
    const std::lock_guard lock(mutex_);
    read_locked(state);
}

void Grid::echo(TextView state, int32_t ack) {
    const std::lock_guard lock(mutex_);
    if (takes_slots(ack)) read_locked(state);
}

// ---- furnaces ---------------------------------------------------------------------------------------------------------------------------

std::string Furnace::state() const {
    const std::lock_guard lock(mutex_);
    std::string out(kPrefix);
    out += shown_.burning > 0 ? "state=Lit" : "state=Unlit";
    out += ";ing=" + stacks::encode(content_, slots_[kIngredient]);
    out += ";fuel=" + stacks::encode(content_, slots_[kFuel]);
    out += ";out=" + stacks::encode(content_, slots_[kOutput]);
    out += ";burn=" + std::to_string(shown_.burning);
    out += ";burnTotal=" + std::to_string(shown_.burn_total);
    out += ";cook=" + std::to_string(shown_.cooked);
    return out;
}

Furnace::Parsed Furnace::parse(TextView state) const {
    Parsed out;
    if (!state || !state->starts_with(kPrefix)) return out;
    const auto number = [](std::string_view s) { return java::parse_int(java::trim(s)).value_or(0); };
    for (const std::string_view part : java::split(state->substr(kPrefix.size()), ';')) {
        const auto pair = key_value(part);
        if (!pair) continue;
        const auto& [key, value] = *pair;
        if (key == "ing") out.slots[kIngredient] = stacks::decode(content_, value);
        else if (key == "fuel") out.slots[kFuel] = stacks::decode(content_, value);
        else if (key == "out") out.slots[kOutput] = stacks::decode(content_, value);
        else if (key == "burn") out.burning = number(value);
        else if (key == "burnTotal") out.burn_total = number(value);
        else if (key == "cook") out.cooked = number(value);
    }
    return out;
}

void Furnace::show(int32_t burning, int32_t burn_total, int32_t cooked, bool cooking) {
    shown_ = {burning, burn_total, cooked, cooking ? 1 : 0, static_cast<float>(cooked) / static_cast<float>(SBG_SMELT_TICKS),
              burning <= 0 || burn_total <= 0 ? 0.0f : std::min(1.0f, static_cast<float>(burning) / static_cast<float>(burn_total))};
}

void Furnace::read(TextView state) {
    Parsed p = parse(state);
    const std::lock_guard lock(mutex_);
    for (size_t i = 0; i < p.slots.size(); i++) put(i, std::move(p.slots[i]));
    show(p.burning, p.burn_total, p.cooked, false);
}

void Furnace::echo(TextView state, int32_t ack) {
    Parsed p = parse(state);
    {
        const std::lock_guard lock(mutex_);
        if (takes_slots(ack)) {
            for (size_t i = 0; i < p.slots.size(); i++) put(i, std::move(p.slots[i]));
        }
        show(p.burning, p.burn_total, p.cooked, p.cooked > 0);
    }
    tell();
}

void Furnace::finish(const sbg_smelt& recipe) {
    const ItemStack made{recipe.output, recipe.output_count, std::nullopt};
    ItemStack out = slots_[kOutput];
    if (out.empty()) {
        put(kOutput, made);
    } else if (const int32_t most = stacks::most(content_, out.item); !made.empty() && stacks::same(content_, out, made) && out.count < most) {
        out.count += std::min(most - out.count, made.count);
        put(kOutput, std::move(out));
    }  // else there is no room, and it is lost
    ItemStack left = slots_[kIngredient];
    left.count--;
    put(kIngredient, left.count <= 0 ? ItemStack{} : std::move(left));
}

void Furnace::tick(const Smelter& smelter) {
    bool changed = false;
    {
        const std::lock_guard lock(mutex_);
        auto [burning, burn_total, cooked, before, progress, part] = shown_;
        const bool was_lit = burning > 0;
        const sbg_smelt* recipe = smelter.of(slots_[kIngredient]);
        if (burning <= 0 && recipe != nullptr && !slots_[kFuel].empty()) {
            if (const int32_t ticks = smelter.burn_ticks(slots_[kFuel].item); ticks > 0) {
                ItemStack fuel = slots_[kFuel];
                fuel.count--;
                put(kFuel, fuel.count <= 0 ? ItemStack{} : std::move(fuel));
                burning = burn_total = ticks;
            }
        }
        const bool cooking = recipe != nullptr && burning > 0;
        if (cooking) {
            cooked = java::add(cooked, 1);
            if (cooked >= SBG_SMELT_TICKS) {
                cooked = 0;
                finish(*recipe);
            }
        } else if (recipe == nullptr) {
            cooked = 0;
        }
        if (burning > 0 && --burning == 0) burn_total = 0;
        show(burning, burn_total, cooked, cooking);
        changed = cooking || was_lit;
    }
    if (changed) tell();
}

void Furnace::put_out() {
    clear();
    const std::lock_guard lock(mutex_);
    show(0, 0, 0, false);
}

bool Furnace::echo_due(const std::string& fresh) {
    const std::lock_guard lock(mutex_);
    return echo_.due(fresh);
}

void Furnace::echoed(std::string state) {
    const std::lock_guard lock(mutex_);
    echo_.sent(std::move(state));
}

bool ProgressEcho::due(const std::string& fresh) {
    if (sent_ == fresh) {
        last_tick_ = fresh;
        return false;
    }
    const bool settled = last_tick_ == fresh;
    last_tick_ = fresh;
    if (settled || ++since_ >= kEvery || !sent_) return true;
    // Up to the progress: what is inside and whether it burns.
    constexpr std::string_view progress = ";burn=";
    const size_t cut = fresh.find(progress);
    return cut == std::string::npos || sent_->compare(0, cut + progress.size(), fresh, 0, cut + progress.size()) != 0;
}

void ProgressEcho::sent(std::string state) {
    last_tick_ = state;
    sent_ = std::move(state);
    since_ = 0;
}

// ---- fires ------------------------------------------------------------------------------------------------------------------------------

std::string Fire::state() const {
    const std::lock_guard lock(mutex_);
    std::string out = std::string(kPrefix) + "state=Lit";
    size_t used = spots_.size();
    while (used > 0 && spots_[used - 1].item == 0) used--;
    for (size_t i = 0; i < used; i++) {
        out += i == 0 ? ";cook=" : ",";
        const sbg_fire_spot& s = spots_[i];
        out += s.item == 0 ? "0@0" : std::to_string(s.item) + "@" + java::to_string(static_cast<float>(java::round(s.seconds * 10)) / 10.0f);
    }
    if (camp_) out += ";camp=" + *camp_;
    return out;
}

void Fire::read(TextView state) {
    const std::lock_guard lock(mutex_);
    spots_ = {};
    camp_.reset();
    if (!state || !state->starts_with(kPrefix)) return;
    for (const std::string_view field : java::split(state->substr(kPrefix.size()), ';')) {
        const auto pair = key_value(field);
        if (!pair) continue;
        const auto& [key, value] = *pair;
        if (key == "camp") {
            camp_ = java::blank(value) ? std::nullopt : std::optional<std::string>(value);
        } else if (key == "cook") {
            size_t spot = 0;
            for (const std::string_view entry : java::split(value, ',')) {
                const size_t at = entry.find('@');
                if (at == std::string_view::npos || spot >= spots_.size()) continue;
                const auto item = java::parse_int(entry.substr(0, at));
                if (!item) continue;
                spots_[spot].item = std::max(*item, 0);
                const auto seconds = *item > 0 ? java::parse_float(entry.substr(at + 1)) : 0.0f;
                if (!seconds) continue;  // its item stays, unless the next one takes the spot
                spots_[spot].seconds = *seconds;
                spot++;
            }
        }
    }
}

bool Fire::cook(const Smelter* smelter, int32_t item) {
    if (smelter == nullptr || smelter->of({item, 1, std::nullopt}) == nullptr) return false;
    const std::lock_guard lock(mutex_);
    for (sbg_fire_spot& s : spots_) {
        if (s.item != 0) continue;
        s = {item, 0.0f};
        return true;
    }
    return false;
}

std::vector<ItemStack> Fire::tick(const Smelter* smelter, float seconds) {
    std::vector<ItemStack> done;
    const std::lock_guard lock(mutex_);
    for (sbg_fire_spot& s : spots_) {
        if (s.item == 0) continue;
        s.seconds += seconds;
        if (s.seconds < SBG_COOK_SECONDS) continue;
        const ItemStack raw = one(content_, s.item);
        const sbg_smelt* recipe = smelter == nullptr ? nullptr : smelter->of(raw);
        done.push_back(recipe != nullptr ? ItemStack{recipe->output, recipe->output_count, std::nullopt} : raw);
        s = {0, 0.0f};
    }
    return done;
}

std::vector<ItemStack> Fire::food() const {
    std::vector<ItemStack> out;
    const std::lock_guard lock(mutex_);
    for (const sbg_fire_spot& s : spots_) {
        if (s.item != 0) out.push_back(one(content_, s.item));
    }
    return out;
}

std::optional<std::string> Fire::take_camp() {
    const std::lock_guard lock(mutex_);
    return std::exchange(camp_, std::nullopt);
}

// ---- which is which -----------------------------------------------------------------------------------------------------------------------

bool accepts(const Content& content, int32_t kind, int32_t item) {
    return kind != SBG_MEAT_RACK || (content.block(item) == nullptr && stacks::category(content, item) == SBG_CATEGORY_FOOD);
}

std::shared_ptr<Holder> make_holder(const Content& content, int32_t kind, const Pos& at) {
    switch (kind) {
        case SBG_FURNACE: return std::make_shared<Furnace>(content, at);
        case SBG_CAMPFIRE: return std::make_shared<Fire>(content, at);
        case SBG_CHEST:
        case SBG_MEAT_RACK:
        case SBG_OLD_WORKBENCH: return std::make_shared<Grid>(content, kind, at);
        default: throw Error("no such kind of holder: " + std::to_string(kind));
    }
}

}  // namespace stonebreak
