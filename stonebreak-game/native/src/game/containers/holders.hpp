// What a block that holds items has inside, one class for each way of holding. Any thread may call them; the plain structs can also be read without.
#pragma once

#include "game/block_state.hpp"
#include "game/containers/smelter.hpp"
#include "game/inventory.hpp"
#include "game/world/positions.hpp"
#include "stonebreak/containers.h"

#include <array>
#include <memory>
#include <mutex>
#include <optional>
#include <string>
#include <string_view>
#include <utility>
#include <vector>

struct sbg_holder {};

namespace stonebreak {

class Holder : public sbg_holder, public std::enable_shared_from_this<Holder> {
public:
    Holder(const Content& content, int32_t what, const Pos& at, size_t slots) : pos(at), kind(what), content_(content), slots_(slots), view_(slots) {}
    virtual ~Holder() = default;
    Holder(const Holder&) = delete;
    Holder& operator=(const Holder&) = delete;

    const Pos pos;
    const int32_t kind;

    virtual std::string state() const = 0;
    virtual void read(TextView state) = 0;

    std::span<const sbg_slot> view() const { return view_; }
    ItemStack get(int32_t slot) const;
    void set(int32_t slot, ItemStack stack);
    int32_t fill(ItemStack from, bool apply);
    int32_t last() const;
    bool empty() const { return last() < 0; }
    std::vector<ItemStack> stacks() const;
    void clear();

    void sent(int32_t number);
    virtual void echo(TextView state, int32_t ack);
    std::optional<std::string> corrected();

    void watch(sbg_holder_changed_fn changed, void* user);

    // For holders on the other side of the C API.
    sbg_holder* keep();
    void drop();

protected:
    // The caller holds the lock.
    void put(size_t slot, ItemStack stack);
    std::string slots_text() const;
    bool takes_slots(int32_t ack);  // an echo's; remembers what it will correct

    void tell() const;  // without the lock

    const Content& content_;
    mutable std::mutex mutex_;
    std::vector<ItemStack> slots_;

private:
    std::vector<sbg_slot> view_;  // the same numbers
    int32_t sent_ = 0;
    int32_t acked_ = 0;
    std::optional<std::string> corrected_;
    sbg_holder_changed_fn changed_ = nullptr;
    void* user_ = nullptr;
    int32_t kept_ = 0;
    std::shared_ptr<Holder> self_;
};

// Rows of slots that only change when somebody puts things in: "chest:grid=<stack>|<stack>|...".
class Grid final : public Holder {
public:
    Grid(const Content& content, int32_t what, const Pos& at);

    static std::string_view prefix(int32_t what);

    std::string state() const override;
    void read(TextView state) override;
    void echo(TextView state, int32_t ack) override;

private:
    void read_locked(TextView state);
};

// When clients hear of a furnace, by its state of every tick. What is inside and whether it burns they hear at once; the progress, which changes all the
// time, only now and then, and when it stops.
class ProgressEcho {
public:
    static constexpr int32_t kEvery = 5;  // ticks; under a pixel of the screen's arrow and flame

    bool due(const std::string& fresh);
    void sent(std::string state);

private:
    std::optional<std::string> sent_;
    std::optional<std::string> last_tick_;
    int32_t since_ = 0;
};

// "furnace:state=Lit;ing=<stack>;fuel=<stack>;out=<stack>;burn=<ticks>;burnTotal=<ticks>;cook=<ticks>"
class Furnace final : public Holder {
public:
    static constexpr std::string_view kPrefix = "furnace:";

    Furnace(const Content& content, const Pos& at) : Holder(content, SBG_FURNACE, at, SBG_FURNACE_SLOTS) {}

    std::string state() const override;
    void read(TextView state) override;
    void echo(TextView state, int32_t ack) override;

    void tick(const Smelter& smelter);
    void put_out();  // empty and cold

    bool echo_due(const std::string& fresh);
    void echoed(std::string state);

    const sbg_furnace& shown() const { return shown_; }

private:
    enum { kIngredient = 0, kFuel = 1, kOutput = 2 };
    struct Parsed {
        std::array<ItemStack, SBG_FURNACE_SLOTS> slots;
        int32_t burning = 0, burn_total = 0, cooked = 0;
    };
    Parsed parse(TextView state) const;
    void show(int32_t burning, int32_t burn_total, int32_t cooked, bool cooking);
    void finish(const sbg_smelt& recipe);

    sbg_furnace shown_{};
    ProgressEcho echo_;
};

// "campfire:state=Lit[;cook=<item>@<seconds>,...][;camp=...]": by spot, and an empty one before others is 0@0, so that food keeps its stone when
// a neighbour comes off.
class Fire final : public Holder {
public:
    static constexpr std::string_view kPrefix = "campfire:";

    Fire(const Content& content, const Pos& at) : Holder(content, SBG_CAMPFIRE, at, 0) {}

    std::string state() const override;
    void read(TextView state) override;

    bool cook(const Smelter* smelter, int32_t item);
    std::vector<ItemStack> tick(const Smelter* smelter, float seconds);  // what is done
    std::vector<ItemStack> food() const;  // still on it

    // An old world kept a goblin camp in the state. Taking it leaves none.
    std::optional<std::string> take_camp();

    const sbg_fire_spot* spots() const { return spots_.data(); }

private:
    std::array<sbg_fire_spot, SBG_FIRE_SPOTS> spots_{};
    std::optional<std::string> camp_;
};

bool accepts(const Content& content, int32_t kind, int32_t item);
std::shared_ptr<Holder> make_holder(const Content& content, int32_t kind, const Pos& at);

}  // namespace stonebreak
