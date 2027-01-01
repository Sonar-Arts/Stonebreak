#include "game/world/growth.hpp"

#include "game/generation/trees.hpp"
#include "game/java.hpp"
#include "game/world/plants.hpp"
#include "game/world/world.hpp"

#include <algorithm>
#include <array>
#include <deque>
#include <optional>
#include <unordered_set>
#include <utility>

namespace stonebreak {

namespace {

constexpr int32_t kMinute = 60 * 20;
constexpr int32_t kSaveTicks = 20;
constexpr int32_t kRetryTicks = 10 * 20;

using Timers = LinkedMap<Pos, int32_t>;

void put(std::string& to, uint32_t v, int bytes) {
    for (int i = bytes - 1; i >= 0; i--) to += static_cast<char>(v >> (8 * i));
}

// Takes the section away when nothing grows there.
void write_timers(const World& world, const CubePos& at, std::string_view section, const std::vector<std::pair<uint16_t, int32_t>>& timers) {
    const World::CubeRef cube = world.cube(at);
    if (!cube) return;
    if (timers.empty()) {
        cube->set_section(section, nullptr);
        return;
    }
    std::string bytes;
    put(bytes, static_cast<uint32_t>(timers.size()), 4);
    for (const auto& [cell, ticks] : timers) {
        put(bytes, cell, 2);
        put(bytes, static_cast<uint32_t>(ticks), 4);
    }
    const std::string_view view = bytes;
    cube->set_section(section, &view);
}

// Nothing of a section that ends too soon.
std::vector<std::pair<uint16_t, int32_t>> read_timers(const Cube& cube, std::string_view section) {
    std::string bytes;
    if (!cube.section(section, bytes)) return {};
    const auto number = [&](size_t at, size_t n) {
        uint32_t v = 0;
        for (size_t i = 0; i < n; i++) v = (v << 8) | static_cast<unsigned char>(bytes[at + i]);
        return v;
    };
    if (bytes.size() < 4) return {};
    const auto n = static_cast<int32_t>(number(0, 4));
    if (n <= 0 || (bytes.size() - 4) / 6 < static_cast<size_t>(n)) return {};
    std::vector<std::pair<uint16_t, int32_t>> out;
    for (size_t i = 0; i < static_cast<size_t>(n); i++) {
        const uint32_t cell = number(4 + 6 * i, 2);
        if (cell < CV_CUBE_CELLS) out.emplace_back(static_cast<uint16_t>(cell), std::max(0, static_cast<int32_t>(number(6 + 6 * i, 4))));
    }
    return out;
}

template <class Map, class Left>
std::vector<std::pair<uint16_t, int32_t>> timers_in(const Map& all, const CubePos& c, const Left& left) {
    std::vector<std::pair<uint16_t, int32_t>> out;
    for (const auto& [p, v] : all) {
        if (p.cube() == c) out.emplace_back(p.cell(), left(v));
    }
    return out;
}

constexpr auto kSame = [](int32_t v) { return v; };

// What grows needs its whole room known, as far as the world goes.
bool area_known(const World& w, const Pos& p, int32_t radius, int32_t height) {
    return w.known({p.x - radius, std::max(w.min_y(), p.y), p.z - radius}, {p.x + radius, std::min(w.max_y() - 1, p.y + height), p.z + radius});
}

// One tick less for each; those whose time is up.
std::vector<Pos> count_down(Timers& left) {
    std::vector<Pos> due;
    for (auto& [p, ticks] : left) {
        if (--ticks <= 0) due.push_back(p);
    }
    return due;
}

std::optional<trees::Species> species(const Content& content, int32_t block) {
    const BlockNumbers& b = content.blocks;
    if (block == b.OAK_SAPLING) return trees::Species::OAK;
    if (block == b.ELM_SAPLING) return trees::Species::ELM;
    if (block == b.PINE_SAPLING) return trees::Species::PINE;
    if (block == b.CYPRESS_SAPLING) return trees::Species::CYPRESS;
    if (block == b.DRY_OAK_SAPLING) return trees::Species::DRY_OAK;
    return std::nullopt;
}

// A tree takes only room that nothing else has, and never what a player built.
bool gives_way(const Content& c, int32_t block) {
    return block == c.blocks.AIR || block == c.blocks.WATER || (c.rules(block) & SBG_LEAVES) != 0 || is_sapling(c, block) || washes_away(c, block);
}

}  // namespace

bool is_sapling(const Content& content, int32_t block) { return species(content, block).has_value(); }

// ---- saplings --------------------------------------------------------------------------------------------------------------------------

void Saplings::advance(int32_t ticks) {
    for (int32_t i = 0; i < ticks; i++) {
        now_++;
        step();
    }
}

int32_t Saplings::left(const Pos& p) const {
    const int32_t* l = left_.find(p);
    return l == nullptr ? -1 : *l;
}

void Saplings::step() {
    if (left_.empty()) return;
    LinkedSet<CubePos> touched;
    // Growing writes blocks, which comes back here and changes the timers: so after the count.
    for (const Pos& p : count_down(left_)) {
        touched.put(p.cube(), {});
        if (grow(p)) {
            left_.erase(p);
        } else if (left_.has(p)) {
            left_.put(p, kRetryTicks);
        }
    }
    if (now_ % kSaveTicks == 0) {
        for (const auto& [p, ticks] : left_) touched.put(p.cube(), {});
    }
    for (const auto& [c, nothing] : touched) persist(c);
}

void Saplings::persist(const CubePos& c) { write_timers(world_, c, section_, timers_in(left_, c, kSame)); }

void Saplings::changed(const Pos& p, int32_t before, int32_t now) {
    if (is_sapling(world_.content(), now)) {
        left_.put(p, 5 * kMinute + world_.random().stream(section_).nextInt(5 * kMinute));
        persist(p.cube());
    } else if (is_sapling(world_.content(), before) && left_.erase(p)) {
        persist(p.cube());
    }
}

void Saplings::installed(const Cube& c) {
    for (const auto& [cell, ticks] : read_timers(c, section_)) {
        const Pos p = Pos::in(c.pos, cell);
        if (is_sapling(world_.content(), world_.block(p))) left_.put(p, ticks);
    }
}

void Saplings::save(const CubePos& c) {
    const auto timers = timers_in(left_, c, kSame);
    if (!timers.empty()) write_timers(world_, c, section_, timers);
}

void Saplings::gone(const CubePos& c) {
    left_.erase_keys([&](const Pos& p) { return p.cube() == c; });
}

// What stands in a tree's way stays. Every log that is then no longer joined to the foot of the trunk is left out, and so are the leaves without a
// log: an obstacle cuts a limb off clean and leaves nothing hanging in the air.
bool Saplings::grow(const Pos& p) {
    const Content& content = world_.content();
    const auto kind = species(content, world_.block(p));
    if (!kind) return true;  // gone without a word
    const trees::Extent room = trees::extent(*kind);
    if (!is_soil(content, world_.block(p.moved(0, -1, 0))) || p.y + room.height >= world_.max_y() || !area_known(world_, p, room.reach, room.height)) return false;
    for (int32_t dy = 1; dy < room.wood; dy++) {
        if (!gives_way(content, world_.block(p.moved(0, dy, 0)))) return false;
    }
    const auto is_log = [&](int32_t block) { return (content.rules(block) & SBG_LOG) != 0; };
    constexpr trees::Cell kFoot{};
    trees::Shape free;
    // Named: older compilers let go of it before the loop begins.
    const trees::Shape tree = trees::grow(content, *kind, static_cast<int32_t>(p.x), static_cast<int32_t>(p.y), static_cast<int32_t>(p.z));
    for (const trees::Shape::Entry& e : tree.cells()) {
        const int32_t here = world_.block(p.moved(e.at.x, e.at.y, e.at.z));
        if (e.at == kFoot || (gives_way(content, here) && !is_sapling(content, here))) free.put(e.at, e.block);
    }
    trees::Shape joined;
    std::deque<trees::Cell> edge;
    const auto join = [&](const trees::Cell& at) {
        const int32_t* block = free.find(at);
        if (block == nullptr || !is_log(*block) || joined.find(at) != nullptr) return;
        joined.put(at, *block);
        edge.push_back(at);
    };
    join(kFoot);
    while (!edge.empty()) {
        const trees::Cell at = edge.front();
        edge.pop_front();
        for (const trees::Cell& d : trees::BESIDE) join({at.x + d.x, at.y + d.y, at.z + d.z});
    }
    trees::Shape kept;
    for (const trees::Shape::Entry& e : free.cells()) {
        if (!is_log(e.block) || joined.find(e.at) != nullptr) kept.put(e.at, e.block);
    }
    kept.flush_anchored(content, [&](const trees::Cell& at, int32_t block) { world_.set_simulated(p.moved(at.x, at.y, at.z), block); });
    return true;
}

// ---- kelp ------------------------------------------------------------------------------------------------------------------------------

namespace {
constexpr std::string_view kKelp = "kelp";
}

void Kelp::advance(int32_t ticks) {
    for (int32_t i = 0; i < ticks; i++) {
        now_++;
        step();
    }
}

int32_t Kelp::left(const Pos& p) const {
    const int32_t* l = left_.find(p);
    return l == nullptr ? -1 : *l;
}

void Kelp::step() {
    if (left_.empty()) return;
    for (const Pos& p : count_down(left_)) grow(p);
    if (now_ % kSaveTicks != 0) return;
    LinkedSet<CubePos> cubes;
    for (const auto& [p, ticks] : left_) cubes.put(p.cube(), {});
    for (const auto& [c, nothing] : cubes) persist(c);
}

void Kelp::grow(const Pos& tip) {
    const Pos above = tip.moved(0, 1, 0);
    if (!can_grow(tip)) {
        forget(tip);
    } else if (area_known(world_, tip, 0, 2) && world_.still_water(above)) {
        world_.set_simulated(above, world_.blocks().KELP);  // `changed` moves the timer up
    } else {
        left_.put(tip, kRetryTicks);
    }
}

// The top of a plant, with water over it and more over that; or that is not loaded, and nobody knows.
bool Kelp::can_grow(const Pos& p) const {
    if (world_.block(p) != world_.blocks().KELP) return false;
    if (!area_known(world_, p, 0, 2)) return true;
    return world_.block(p.moved(0, 1, 0)) == world_.blocks().WATER && (world_.rules(world_.block(p.moved(0, 2, 0))) & SBG_HOLDS_WATER) != 0;
}

// The way up of the kelp in a cell and in the two below leads through the cell.
void Kelp::changed(const Pos& p, int32_t before, int32_t now) {
    if (((world_.rules(before) | world_.rules(now)) & SBG_HOLDS_WATER) == 0) return;
    for (int32_t down = 0; down <= 2; down++) {
        const Pos at = p.moved(0, -down, 0);
        if (!can_grow(at)) {
            forget(at);
        } else if (!left_.has(at)) {
            left_.put(at, 45 * 20 + world_.random().stream(kKelp).nextInt(45 * 20));
            persist(at.cube());
        }
    }
}

void Kelp::forget(const Pos& p) {
    if (left_.erase(p)) persist(p.cube());
}

void Kelp::installed(const Cube& c) {
    for (const auto& [cell, ticks] : read_timers(c, kKelp)) {
        const Pos p = Pos::in(c.pos, cell);
        if (world_.block(p) == world_.blocks().KELP) left_.put(p, ticks);
    }
}

void Kelp::save(const CubePos& c) {
    if (std::any_of(left_.begin(), left_.end(), [&](const auto& e) { return e.first.cube() == c; })) persist(c);
}

void Kelp::gone(const CubePos& c) {
    left_.erase_keys([&](const Pos& p) { return p.cube() == c; });
}

void Kelp::persist(const CubePos& c) { write_timers(world_, c, kKelp, timers_in(left_, c, kSame)); }

// ---- plants with stages --------------------------------------------------------------------------------------------------------------

namespace {
constexpr int32_t kFasterEvery = 10 * 20;  // ticks of its own; a yes takes as many away
}

float StagedPlants::roll() { return world_.random().stream(section_).nextFloat(); }

void StagedPlants::advance(int32_t ticks) {
    for (int32_t i = 0; i < ticks; i++) {
        now_++;
        step();
    }
}

int32_t StagedPlants::left(const Pos& p) const {
    const Growing* g = growing_.find(p);
    return g == nullptr ? -1 : g->left;
}

void StagedPlants::step() {
    if (growing_.empty()) return;
    std::vector<Pos> due;
    for (auto& [p, g] : growing_) {
        g.left--;
        if (g.left > 0 && g.left % kFasterEvery == 0 && faster(p)) g.left -= kFasterEvery;
        if (g.left <= 0) due.push_back(p);
    }
    LinkedSet<CubePos> touched;
    for (const Pos& p : due) {
        touched.put(p.cube(), {});
        const Growing* g = growing_.find(p);
        if (g == nullptr) continue;
        if (world_.block(p) != plant()) {
            growing_.erase(p);
        } else {
            enter(p, g->stage + 1);
        }
    }
    if (now_ % kSaveTicks == 0) {
        for (const auto& [p, g] : growing_) touched.put(p.cube(), {});
    }
    for (const auto& [c, nothing] : touched) save(c);
}

void StagedPlants::enter(const Pos& p, int32_t stage) {
    const int32_t ticks = ticks_of(stage, roll());
    if (ticks == kWaits) {
        growing_.erase(p);
    } else {
        growing_.put(p, {stage, ticks});
    }
    world_.set_state(p, state_of(stage));
    world_.happened(what_, p, stage);
}

void StagedPlants::restart(const Pos& p, int32_t stage) {
    enter(p, stage);
    save(p.cube());
}

void StagedPlants::changed(const Pos& p, int32_t before, int32_t now) {
    if (now == plant()) {
        restart(p, 0);
    } else if (before == plant() && growing_.erase(p)) {
        save(p.cube());
    }
}

void StagedPlants::resume(const Cube& c) {
    const auto timers = read_timers(c, section_);
    world_.each_own_state(c, [&](const Pos& p, const std::string& state) {
        const int32_t stage = stage_of(state);
        if (stage < 0 || world_.block(p) != plant() || growing_.has(p)) return;
        const int32_t fresh = ticks_of(stage, roll());
        if (fresh == kWaits) return;
        int32_t left = fresh;
        for (const auto& [cell, ticks] : timers) {
            if (cell == p.cell()) left = ticks;
        }
        growing_.put(p, {stage, left});
    });
}

void StagedPlants::save(const CubePos& c) {
    write_timers(world_, c, section_, timers_in(growing_, c, [](const Growing& g) { return g.left; }));
}

void StagedPlants::gone(const CubePos& c) {
    growing_.erase_keys([&](const Pos& p) { return p.cube() == c; });
}

namespace {
constexpr int32_t kMatureBush = 3;
constexpr int32_t kRipeBush = 6;
}  // namespace

int32_t Bushes::plant() const { return world_.blocks().BLUEBERRY_BUSH; }

int32_t Bushes::stage_of(const std::string& state) const {
    const auto b = plants::bush(std::string_view(state));
    return b ? b->stage : -1;
}

std::string Bushes::state_of(int32_t stage) const { return plants::bush_state({stage, 0}, false); }

int32_t Bushes::ticks(int32_t stage, float roll) {
    if (stage >= kRipeBush) return kWaits;
    const float r = std::min(std::max(roll, 0.0f), 0.999999f);
    return 2 * kMinute + java::to_int(r * static_cast<float>(stage < kMatureBush ? 2 * kMinute : kMinute));
}

bool Bushes::pick(const Pos& p) {
    if (world_.block(p) != plant()) return false;
    const Text state = world_.own_state(p);
    if (!state || stage_of(*state) != kRipeBush) return false;
    restart(p, kMatureBush);
    return true;
}

int32_t Wheat::plant() const { return world_.blocks().WHEAT_CROP; }
int32_t Wheat::stage_of(const std::string& state) const { return plants::wheat_stage(std::string_view(state)); }
std::string Wheat::state_of(int32_t stage) const { return plants::wheat_state(stage); }
int32_t Wheat::ticks_of(int32_t stage, float roll) const {
    return stage == plants::kRipeWheat ? kWaits : kMinute + java::to_int(roll * static_cast<float>(kMinute));
}

namespace {
constexpr int32_t kDry = 0;
constexpr int32_t kWet = 3;

int32_t moisture_of(const Text& state) { return plants::moisture(state ? TextView(*state) : std::nullopt); }
}  // namespace

bool Wheat::faster(const Pos& p) const { return moisture_of(world_.own_state(p.moved(0, -1, 0))) == kWet; }

// ---- soil ------------------------------------------------------------------------------------------------------------------------------

namespace {
constexpr int32_t kWaterReach = 7;
constexpr int32_t kNoWater = -1;
constexpr int32_t kSoakTicks = 3 * 20;  // for each block between it and the water
constexpr int32_t kDryTicks = 10 * 20;
constexpr int32_t kLookTicks = 2 * 20;
}  // namespace

void Soil::advance(int32_t ticks) {
    for (int32_t i = 0; i < ticks; i++) {
        now_++;
        const auto turns = (soil_.size() + kLookTicks - 1) / kLookTicks;
        for (size_t n = 0; n < turns && !soil_.empty(); n++) {
            const auto [p, since] = soil_.take_first();
            if (world_.block(p) == world_.blocks().TILLED_DIRT) soil_.put(p, update(p, since));
        }
    }
}

int64_t Soil::update(const Pos& p, int64_t since) {
    const int32_t now = moisture_of(world_.own_state(p));
    const int32_t distance = to_water(p);
    const bool dries = distance == kNoWater;
    if (now == (dries ? kDry : kWet)) return now_;  // a step begins when the water changes
    if (dries && !area_known(world_, p, kWaterReach, 1)) return now_;  // the water may be in a cube that is not there yet
    if (now_ - since < (dries ? kDryTicks : kSoakTicks * distance)) return since;
    set(p, now + (dries ? -1 : 1));
    return now_;
}

void Soil::set(const Pos& p, int32_t moisture) {
    world_.set_state(p, plants::soil_state(moisture));
    world_.happened(SBG_HAPPENED_SOIL, p, moisture);
}

// The steps to the nearest source, a diagonal being one; at least 1.
int32_t Soil::to_water(const Pos& p) const {
    for (int32_t r = 0; r <= kWaterReach; r++) {
        for (int32_t dx = -r; dx <= r; dx++) {
            const int32_t stride = dx == -r || dx == r ? 1 : 2 * r;  // only the edge of the square
            for (int32_t dz = -r; dz <= r; dz += stride) {
                if (world_.still_water(p.moved(dx, 0, dz)) || world_.still_water(p.moved(dx, 1, dz))) return std::max(1, r);
            }
        }
    }
    return kNoWater;
}

void Soil::changed(const Pos& p, int32_t before, int32_t now) {
    if (now == world_.blocks().TILLED_DIRT) {
        soil_.put(p, now_);
        set(p, kDry);
    } else if (before == world_.blocks().TILLED_DIRT) {
        soil_.erase(p);
    }
}

void Soil::installed(const Cube& c) {
    world_.each_own_state(c, [&](const Pos& p, const std::string&) {
        if (world_.block(p) == world_.blocks().TILLED_DIRT && !soil_.has(p)) soil_.put(p, now_);
    });
}

void Soil::gone(const CubePos& c) {
    soil_.erase_keys([&](const Pos& p) { return p.cube() == c; });
}

}  // namespace stonebreak
