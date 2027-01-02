#include "game/containers/containers.hpp"

#include "game/block_state.hpp"
#include "game/error.hpp"

#include <utility>

namespace stonebreak {

namespace {

constexpr const char* kLidOpen = "Open";
constexpr const char* kLidClosed = "Closed";

// Holders are kept by plain ints, as are the clients' messages about them.
Pos checked(const Pos& p) {
    if (p.x != static_cast<int32_t>(p.x) || p.y != static_cast<int32_t>(p.y) || p.z != static_cast<int32_t>(p.z)) throw Error("integer overflow");
    return p;
}

std::shared_ptr<Grid> new_grid(const Content& content, int32_t kind, const Pos& p) { return std::make_shared<Grid>(content, kind, p); }

}  // namespace

Containers::Containers(const Content& content, World* world, std::shared_ptr<const Smelter> smelter, const sbg_containers_host& host)
    : content_(content), world_(world), smelter_(std::move(smelter)), host_(host) {}

void Containers::attach() {
    open_world().keep(this);
    attached_ = true;
}

void Containers::close() {
    closed_ = true;
    World* const w = world_.exchange(nullptr);
    if (w != nullptr && attached_) w->keep(nullptr);
}

World& Containers::open_world() const {
    World* const w = world();
    if (w == nullptr) throw Error("these have no world");
    return *w;
}

// ---- the host -----------------------------------------------------------------------------------------------------------------------------

void Containers::changed(int32_t kind, const Pos& p, const std::string& state) const {
    if (closed_ || host_.changed == nullptr) return;
    host_.changed(host_.user, kind, static_cast<int32_t>(p.x), static_cast<int32_t>(p.y), static_cast<int32_t>(p.z), state.c_str());
}

void Containers::drop(const Pos& p, double up, const ItemStack& s, const double* near) const {
    if (closed_ || host_.drop == nullptr || s.empty()) return;
    const sbg_stack stack{s.item, s.count, s.state ? s.state->c_str() : nullptr};
    host_.drop(host_.user, static_cast<double>(p.x) + 0.5, static_cast<double>(p.y) + up, static_cast<double>(p.z) + 0.5, &stack, near);
}

void Containers::camps(int32_t what, const CubePos& c) const {
    if (!closed_ && host_.camps != nullptr) host_.camps(host_.user, what, c.x, c.y, c.z);
}

void Containers::camp(const Pos& p, const char* old) const {
    if (closed_ || host_.camp == nullptr) return;
    host_.camp(host_.user, static_cast<int32_t>(p.x), static_cast<int32_t>(p.y), static_cast<int32_t>(p.z), old);
}

// ---- into the world ----------------------------------------------------------------------------------------------------------------------

// Whether it is another state than before.
bool Containers::write(const Pos& p, const std::string& state) {
    World* const w = world();
    if (w == nullptr || !w->loaded(p) || w->own_state(p) == state) return false;
    w->set_state(p, std::string_view(state));
    return true;
}

void Containers::announce(Furnace& f, const std::string& state) {
    f.echoed(state);
    changed(SBG_FURNACE, f.pos, state);
}

void Containers::write_fire(const Fire& f) {
    World* const w = world();
    if (w == nullptr) return;
    const std::string state = f.state();
    const Text before = w->own_state(f.pos);
    w->set_state(f.pos, std::string_view(state));
    if (before != state) changed(SBG_CAMPFIRE, f.pos, state);
}

// ---- cubes --------------------------------------------------------------------------------------------------------------------------------

void Containers::installed(Cube& cube) {
    if (open_world().decides()) find_fires(cube);
    find_furnaces(cube);
    find_grids(cube, SBG_CHEST);
    if (open_world().decides()) lower_lids(cube);
    find_grids(cube, SBG_MEAT_RACK);
}

void Containers::stays(Cube& cube) {
    if (open_world().decides()) find_fires(cube);
}

void Containers::find_fires(Cube& cube) {
    std::vector<std::shared_ptr<Fire>> found;
    open_world().each_own_state(cube, [&](const Pos& p, const std::string& state) {
        if (!state.starts_with(Fire::kPrefix)) return;
        auto fire = std::make_shared<Fire>(content_, checked(p));
        fire->read(std::string_view(state));
        fires_.replace(fire);
        found.push_back(std::move(fire));
    });
    // The camps the cube has kept itself come first.
    camps(SBG_CAMPS_COME, cube.pos);
    if (host_.camp == nullptr) return;  // nobody knows camps: an old one stays in its fire
    for (const auto& fire : found) {
        if (const auto old = fire->take_camp()) camp(fire->pos, old->c_str());
    }
}

void Containers::find_furnaces(const Cube& cube) {
    open_world().each_own_state(cube, [&](const Pos& p, const std::string& state) {
        if (!state.starts_with(Furnace::kPrefix)) return;
        // One that is known stays the same: a client gets cubes again while somebody looks into it.
        auto furnace = furnaces_.find(checked(p));
        if (furnace) {
            furnace->echo(std::string_view(state), SBG_NO_ACK);
        } else {
            auto made = std::make_shared<Furnace>(content_, p);
            made->read(std::string_view(state));
            furnace = furnaces_.add(made);
        }
        furnace->echoed(state);  // clients get it with the cube
    });
}

void Containers::find_grids(const Cube& cube, int32_t kind) {
    open_world().each_own_state(cube, [&](const Pos& p, const std::string& state) {
        if (!state.starts_with(Grid::prefix(kind))) return;
        if (const auto known = grids(kind).find(checked(p))) {
            known->echo(std::string_view(state), SBG_NO_ACK);
            return;
        }
        const auto made = new_grid(content_, kind, p);
        made->read(std::string_view(state));
        grids(kind).add(made);
    });
}

// A lid that was up when the world was saved: nobody looks into a chest that has just come.
void Containers::lower_lids(const Cube& cube) {
    World& w = open_world();
    w.each_state(cube, [&](const Pos& p, const std::string& raw) {
        if (state::get(std::string_view(raw), "anim") == kLidOpen && w.block(p) == content_.blocks.CHEST && viewers(checked(p)) == 0) w.set_anim(p, kLidClosed);
    });
}

void Containers::freeze(Cube& cube) {
    camps(SBG_CAMPS_LEAVE, cube.pos);
    for (const auto& fire : fires_.in(cube.pos)) write_fire(*fire);
}

void Containers::freeze() {
    World& w = open_world();
    if (!w.decides()) return;
    for (const World::CubeRef& cube : w.cubes()) freeze(*cube);
}

void Containers::keep_grids(const CubePos& cube, int32_t kind) {
    World& w = open_world();
    for (const auto& grid : grids(kind).in(cube)) {
        const Text there = w.own_state(grid->pos);
        // Not over another block's that is there by now.
        if (there ? !there->starts_with(Grid::prefix(kind)) : grid->empty()) continue;
        if (const std::string now = grid->state(); there != now) w.set_state(grid->pos, std::string_view(now));
    }
}

void Containers::leaving(Cube& cube) {
    if (open_world().decides()) freeze(cube);
    for (const auto& furnace : furnaces_.in(cube.pos)) write(furnace->pos, furnace->state());
    keep_grids(cube.pos, SBG_CHEST);
    keep_grids(cube.pos, SBG_MEAT_RACK);
}

void Containers::flush(Cube& cube) {
    World& w = open_world();
    for (const auto& furnace : furnaces_.in(cube.pos)) write(furnace->pos, furnace->state());
    keep_grids(cube.pos, SBG_CHEST);
    keep_grids(cube.pos, SBG_MEAT_RACK);
    if (!w.decides()) return;
    for (const auto& fire : fires_.in(cube.pos)) {
        const Text there = w.own_state(fire->pos);
        if (there && there->starts_with(Fire::kPrefix)) write_fire(*fire);
    }
    camps(SBG_CAMPS_SAVE, cube.pos);
}

void Containers::gone(const CubePos& cube) {
    if (open_world().decides()) fires_.remove(cube);
    furnaces_.remove(cube);
    chests_.remove(cube);
    racks_.remove(cube);
}

// ---- time ---------------------------------------------------------------------------------------------------------------------------------

void Containers::tick(float seconds) {
    tick_furnaces();
    tick_fires(seconds);
}

void Containers::tick_furnaces() {
    if (smelter_ == nullptr) return;
    for (auto f = furnaces_.first(); f; f = furnaces_.after(f->pos)) {
        f->tick(*smelter_);
        // Written every tick, so that a save has it: a server may never unload the cube.
        const std::string state = f->state();
        write(f->pos, state);
        if (f->echo_due(state)) announce(*f, state);
    }
}

void Containers::tick_fires(float seconds) {
    World* const w = world();
    if (w == nullptr) return;
    for (auto f = fires_.first(); f; f = fires_.after(f->pos)) {
        if (!w->loaded(f->pos)) continue;  // it goes with its cube
        if (w->block(f->pos) != content_.blocks.CAMPFIRE) {
            fire_out(f->pos);
            continue;
        }
        const std::vector<ItemStack> done = f->tick(smelter_.get(), seconds);
        if (done.empty()) continue;
        // It hops off, for a player or a goblin to pick up.
        for (const ItemStack& food : done) drop(f->pos, 0.6, food, nullptr);
        write_fire(*f);
    }
}

// ---- blocks -----------------------------------------------------------------------------------------------------------------------------

std::vector<std::shared_ptr<Holder>> Containers::all(int32_t kind) const {
    const auto plain = [](const auto& all) { return std::vector<std::shared_ptr<Holder>>(all.begin(), all.end()); };
    switch (kind) {
        case SBG_FURNACE: return plain(furnaces_.all());
        case SBG_CHEST:
        case SBG_MEAT_RACK: return plain(grids(kind).all());
        case SBG_CAMPFIRE: return plain(fires_.all());
        default: throw Error("a world has no such holders: " + std::to_string(kind));
    }
}

std::shared_ptr<Holder> Containers::find(int32_t kind, const Pos& p) const {
    switch (kind) {
        case SBG_FURNACE: return furnaces_.find(p);
        case SBG_CHEST:
        case SBG_MEAT_RACK: return grids(kind).find(p);
        case SBG_CAMPFIRE: return fires_.find(p);
        default: throw Error("a world has no such holders: " + std::to_string(kind));
    }
}

std::shared_ptr<Holder> Containers::need(int32_t kind, const Pos& p) {
    if (auto known = find(kind, p)) return known;
    if (kind == SBG_CAMPFIRE) throw Error("a fire is placed, not looked for");
    if (kind == SBG_FURNACE) return furnaces_.add(std::make_shared<Furnace>(content_, p));
    return grids(kind).add(new_grid(content_, kind, p));
}

void Containers::placed(int32_t kind, const Pos& p) {
    if (kind == SBG_CAMPFIRE) {
        const auto fire = std::make_shared<Fire>(content_, p);
        if (fires_.replace(fire)) camp(p, nullptr);
        write_fire(*fire);
        return;
    }
    if (kind == SBG_CHEST) {
        const std::lock_guard lock(viewers_mutex_);
        viewers_.erase(p);
    }
    // One that is known stays the same, as somebody may look into it, and a chest or a rack is emptied: a client is never told that one broke.
    if (kind != SBG_FURNACE) {
        if (const auto known = find(kind, p)) known->clear();
    }
    need(kind, p);
    persist(kind, p);
}

void Containers::persist(int32_t kind, const Pos& p) {
    if (kind == SBG_FURNACE) {
        const auto furnace = furnaces_.find(p);
        if (!furnace) return;
        if (const std::string state = furnace->state(); write(p, state)) announce(*furnace, state);
        return;
    }
    const auto holder = find(kind, p);
    if (!holder) return;
    if (const std::string state = holder->state(); write(p, state)) changed(kind, p, state);
}

void Containers::broken(int32_t kind, const Pos& p, const double* near) {
    if (kind == SBG_CAMPFIRE) {
        fire_out(p);
        return;
    }
    if (kind == SBG_FURNACE) {
        const auto furnace = furnaces_.take(p);
        if (!furnace) return;
        for (const ItemStack& s : furnace->stacks()) drop(p, 0.5, s, nullptr);
        furnace->put_out();
        return;
    }
    if (kind == SBG_CHEST) {
        const std::lock_guard lock(viewers_mutex_);
        viewers_.erase(p);
    }
    const auto grid = grids(kind).take(p);
    if (!grid) return;
    for (const ItemStack& s : grid->stacks()) drop(p, 0.5, s, near);
    grid->clear();
}

void Containers::fire_out(const Pos& p) {
    const auto fire = fires_.take(p);
    if (!fire) return;
    for (const ItemStack& food : fire->food()) drop(p, 0.5, food, nullptr);
    camp(p, nullptr);
}

bool Containers::cook(const Pos& p, int32_t item) {
    const auto fire = fires_.find(p);
    if (!fire || !fire->cook(smelter_.get(), item)) return false;
    write_fire(*fire);
    return true;
}

// ---- lids -------------------------------------------------------------------------------------------------------------------------------

void Containers::view_chest(const Pos& p, int32_t player, bool open) {
    World* const w = world();
    if (w == nullptr || w->block_there(p) != content_.blocks.CHEST) return;
    bool moves = false;
    {
        const std::lock_guard lock(viewers_mutex_);
        if (open) {
            std::set<int32_t>& who = viewers_[p];
            moves = who.insert(player).second && who.size() == 1;
        } else if (const auto it = viewers_.find(p); it != viewers_.end() && it->second.erase(player) > 0 && it->second.empty()) {
            viewers_.erase(it);
            moves = true;
        }
    }
    if (moves) w->set_anim(p, open ? kLidOpen : kLidClosed);
}

void Containers::leave_chests(int32_t player) {
    std::vector<Pos> left;
    {
        const std::lock_guard lock(viewers_mutex_);
        for (auto it = viewers_.begin(); it != viewers_.end();) {
            if (it->second.erase(player) > 0 && it->second.empty()) {
                left.push_back(it->first);
                it = viewers_.erase(it);
            } else {
                ++it;
            }
        }
    }
    World* const w = world();
    for (const Pos& p : left) {
        if (w != nullptr && w->block_there(p) == content_.blocks.CHEST) w->set_anim(p, kLidClosed);
    }
}

int32_t Containers::viewers(const Pos& p) const {
    const std::lock_guard lock(viewers_mutex_);
    const auto it = viewers_.find(p);
    return it == viewers_.end() ? 0 : static_cast<int32_t>(it->second.size());
}

}  // namespace stonebreak
