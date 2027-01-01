#include "game/world/world.hpp"

#include "game/abi.hpp"
#include "game/cells.hpp"
#include "game/handle.hpp"
#include "game/java.hpp"
#include "game/world/plants.hpp"
#include "game/world_rules.hpp"

#include <algorithm>
#include <exception>
#include <mutex>
#include <ranges>
#include <utility>

namespace stonebreak {

namespace {

constexpr int32_t kStalagmiteReach = SBG_STALAGMITE_CELLS;
constexpr int32_t kMostSnow = 8;

TextView view(const Text& t) { return t ? TextView(*t) : std::nullopt; }
bool fits_int(const Pos& p) { return p.x == static_cast<int32_t>(p.x) && p.y == static_cast<int32_t>(p.y) && p.z == static_cast<int32_t>(p.z); }

sbg_cells cells_of(World& world) {
    sbg_cells out{};
    out.user = &world;
    out.block = [](void* user, int64_t x, int64_t y, int64_t z) { return static_cast<World*>(user)->block({x, y, z}); };
    out.state = [](void* user, int64_t x, int64_t y, int64_t z, sbg_bytes* to) {
        const Text raw = static_cast<World*>(user)->state({x, y, z});
        if (raw) to->bytes = *raw;
        return raw ? 1 : 0;
    };
    out.snow = [](void* user, int64_t x, int64_t y, int64_t z) { return static_cast<float>(static_cast<World*>(user)->snow({x, y, z})) * 0.125f; };
    out.set = [](void* user, int64_t x, int64_t y, int64_t z, int32_t block, const char* payload) {
        static_cast<World*>(user)->set({x, y, z}, block, false, payload, nullptr);
    };
    out.water = [](void* user, int64_t x, int64_t y, int64_t z) {
        const int32_t water = static_cast<World*>(user)->water({x, y, z});
        return water < 0 ? -1 : World::level(water);
    };
    return out;
}

}  // namespace

World::World(const sbg_world_desc& d)
    : flowing(*this),
      leaves(*this),
      saplings(*this, "saplings"),
      bushes(*this),
      kelp(*this),
      soil(*this),
      wheat(*this),
      handle_(abi::need(d.content, "content")),
      content_(d.content->content),
      states_(abi::need(d.states, "table of states")),
      voxels_(static_cast<cv_world*>(d.voxels)),
      min_y_(d.min_y),
      max_y_(d.max_y),
      mode_(d.mode),
      host_(d.host),
      random_(d.chance),
      cells_(cells_of(*this)) {
    if (voxels_ == nullptr) throw Error("a world needs its voxels");
    if (host_.nanos == nullptr || host_.cube == nullptr || host_.mesh == nullptr || host_.block == nullptr || host_.state == nullptr ||
        host_.happened == nullptr || host_.broken == nullptr || host_.physics == nullptr) {
        throw Error("a world needs all of its host's functions");
    }
}

void World::close() {
    closed_.store(true, std::memory_order_release);
    physics_.store(nullptr, std::memory_order_release);
    const std::unique_lock lock(cubes_mutex_);
    cubes_.clear();
}

cp_world* World::physics() const {
    cp_world* p = physics_.load(std::memory_order_acquire);
    if (p == nullptr && !closed()) {
        p = static_cast<cp_world*>(host_.physics(host_.user));
        physics_.store(p, std::memory_order_release);
    }
    return p;
}

// ---- cells ---------------------------------------------------------------------------------------------------------------------------

bool World::known(const Pos& low, const Pos& high) const {
    for (int64_t cx = low.x >> 5; cx <= high.x >> 5; cx++) {
        for (int64_t cy = low.y >> 5; cy <= high.y >> 5; cy++) {
            for (int64_t cz = low.z >> 5; cz <= high.z >> 5; cz++) {
                if (has_cube({cx, cy, cz})) continue;
                // Air is known from the top of a column up, so its lowest cell says it for all of them.
                const int64_t y = std::max(low.y, cy << 5);
                for (int64_t x = std::max(low.x, cx << 5); x <= std::min(high.x, (cx << 5) + 31); x++) {
                    for (int64_t z = std::max(low.z, cz << 5); z <= std::min(high.z, (cz << 5) + 31); z++) {
                        if (!known({x, y, z})) return false;
                    }
                }
            }
        }
    }
    return true;
}

int32_t World::set(const Pos& p, int32_t block, bool player, const char* state, int32_t* before) {
    if (closed() || !inside(p.y)) return SBG_SET_FAILED;
    // Air into known air changes nothing, so it makes no cube.
    if (mode_ == SBG_WORLD_DETACHED || (block != blocks().AIR && (mode_ == SBG_WORLD_SERVER || player))) need_cube(p.cube());
    // A plant stands in water: taking it out leaves the water.
    if (block == blocks().AIR && (rules(this->block(p)) & SBG_GROWS_IN_WATER) != 0) block = blocks().WATER;
    const int32_t previous_id = cv_set(voxels_, p.x, p.y, p.z, static_cast<uint16_t>(block));
    if (previous_id < 0) return SBG_SET_FAILED;
    const int32_t previous = content_.block(previous_id) == nullptr ? blocks().AIR : previous_id;
    const auto write_state = [&] {
        if (state != nullptr && *state != '\0') set_state(p, std::string_view(state));
    };
    if (previous == block) {
        write_state();
        return SBG_SET_SAME;
    }
    clear_cell(p, block);
    touched(SBG_TOUCHED_BLOCK, p.x, p.y, p.z);
    if (decides()) changed_cell(p, previous, block);
    write_state();
    const bool small = fits_int(p);
    if (small) host_.block(host_.user, p.x, p.y, p.z, previous, block);
    if (decides()) {
        if (small && !sweeping_torches_) {
            sweeping_torches_ = true;
            const struct Done {
                bool& flag;
                ~Done() { flag = false; }
            } done{sweeping_torches_};
            drop_torches(p, false);
        }
        plants::let_go(*this, p);
        farmland::settle(*this, p);
    }
    if (before != nullptr) *before = previous;
    return SBG_SET_CHANGED;
}

void World::changed_cell(const Pos& p, int32_t before, int32_t now) {
    flowing.changed(p, now);
    leaves.changed(p, before, now);
    saplings.changed(p, before, now);
    bushes.changed(p, before, now);
    kelp.changed(p, before, now);
    wheat.changed(p, before, now);
    soil.changed(p, before, now);
}

// What the old block kept in the cell goes, unless the new one is of the kind that has it.
void World::clear_cell(const Pos& p, int32_t now) {
    const auto clear = [&](int32_t layer) {
        if (cv_layer_get(voxels_, layer, p.x, p.y, p.z) > 0) cv_layer_set(voxels_, layer, p.x, p.y, p.z, 0);
    };
    clear(SBG_LAYER_STATE);
    {
        const std::shared_lock lock(cubes_mutex_);
        if (const auto it = cubes_.find(p.cube()); it != cubes_.end()) it->second->set_text(p.cell(), nullptr);
    }
    if (now != blocks().WATER) clear(SBG_LAYER_WATER);
    if (now != blocks().SNOW) clear(SBG_LAYER_SNOW);
}

bool World::set_raw(const Pos& p, int32_t block) {
    if (closed() || !inside(p.y)) return false;
    if (mode_ == SBG_WORLD_DETACHED || (mode_ == SBG_WORLD_SERVER && block != blocks().AIR)) need_cube(p.cube());
    const int32_t before = cv_set(voxels_, p.x, p.y, p.z, static_cast<uint16_t>(block));
    if (before < 0) return false;
    if (before != block) {
        clear_cell(p, block);
        touched(SBG_TOUCHED_BLOCK, p.x, p.y, p.z);
    }
    return true;
}

bool World::set_simulated(const Pos& p, int32_t block) {
    if (!set(p, block)) return false;
    happened(SBG_HAPPENED_BLOCK, p, block);
    return true;
}

int32_t World::state_number(const Pos& p) const {
    if (closed() || !inside(p.y)) return 0;
    {
        const std::shared_lock lock(cubes_mutex_);
        if (const auto it = cubes_.find(p.cube()); it != cubes_.end() && it->second->has_text(p.cell())) return SBG_STATE_TEXT;
    }
    return std::max(0, cv_layer_get(voxels_, SBG_LAYER_STATE, p.x, p.y, p.z));
}

Text World::state(const Pos& p) const {
    if (closed() || !inside(p.y)) return std::nullopt;
    {
        const std::shared_lock lock(cubes_mutex_);
        std::string text;
        if (const auto it = cubes_.find(p.cube()); it != cubes_.end() && it->second->text(p.cell(), text)) return text;
    }
    const char* name = states_.name(cv_layer_get(voxels_, SBG_LAYER_STATE, p.x, p.y, p.z));
    return name == nullptr ? std::nullopt : Text(name);
}

Text World::own_state(const Pos& p) const {
    const Text raw = state(p);
    const TextView own = state::payload(view(raw));
    return own ? Text(*own) : std::nullopt;
}

void World::set_state(const Pos& p, TextView text) {
    if (closed() || !inside(p.y)) return;
    if (!text || text->find('^') == std::string_view::npos) {
        const Text before = state(p);
        if (const TextView meta = state::meta(view(before))) {
            const Text whole = state::compose(!text || java::blank(*text) ? std::nullopt : text, meta);
            set_raw_state(p, view(whole));
            return;
        }
    }
    set_raw_state(p, text);
}

void World::set_raw_state(const Pos& p, TextView text) {
    if (closed() || !inside(p.y)) return;
    if (mode_ == SBG_WORLD_DETACHED) need_cube(p.cube());
    if (!has_cube(p.cube())) return;
    Text raw;
    // "x^", an echo that took the meta away, is "x", and "^" is no state at all.
    if (text && !java::blank(*text)) raw = state::compose(state::payload(text), state::meta(text));
    const Text look = state::mesh_key(view(raw));
    int32_t number = states_.number(view(look));
    if (number == 0 && raw) number = states_.number(kStateTextOnly);
    const int32_t before = cv_layer_set(voxels_, SBG_LAYER_STATE, p.x, p.y, p.z, static_cast<uint16_t>(number));
    if (const CubeRef c = cube(p.cube())) {
        c->set_text(p.cell(), raw && raw != look ? &*raw : nullptr);
        if (before != number) c->touch();
    }
    touched(SBG_TOUCHED_BLOCK, p.x, p.y, p.z);
    if (fits_int(p)) host_.state(host_.user, p.x, p.y, p.z);
}

void World::set_meta(const Pos& p, const Text& before, const Text& next) {
    if (before == next || !has_cube(p.cube())) return;
    set_raw_state(p, view(next));
    happened(SBG_HAPPENED_META, p, 0);
}

void World::set_facing(const Pos& p, int32_t facing) {
    const Text raw = state(p);
    set_meta(p, raw, state::with_facing(view(raw), facing));
}

void World::set_anim(const Pos& p, TextView anim) {
    if (anim && !state::storable(*anim)) throw Error("not an animation state: " + std::string(*anim));
    const Text raw = state(p);
    set_meta(p, raw, state::with(view(raw), "anim", anim));
}

int32_t water_of(int32_t stored) {
    if (stored <= 0) return SBG_WATER_SOURCE;
    if (const int32_t river = (stored >> 5) & 0xF; river > 0) return SBG_WATER_RIVER + river - 1;
    return (stored & 8) != 0 ? SBG_WATER_FALLING : stored & 7;
}

int32_t water_stored(int32_t water) {
    if (water <= SBG_WATER_SOURCE) return 0;
    if (water > SBG_WATER_RIVER + 7) throw Error("water value " + std::to_string(water));
    if (water >= SBG_WATER_RIVER) return (water - SBG_WATER_RIVER + 1) << 5;
    return water;  // flowing, and falling is its own bit
}

float water_height(int32_t level) {
    constexpr float kMost = 0.875f, kLeast = 0.0625f;
    const float height = level == SBG_WATER_SOURCE || level == SBG_WATER_FALLING ? kMost : static_cast<float>(8 - level) * kMost / 8.0f;
    return std::max(kLeast, std::min(kMost, height));
}

int32_t World::water(const Pos& p) const {
    const int32_t id = stored(p);
    if (id == blocks().SEAWEED || id == blocks().KELP) return SBG_WATER_SOURCE;
    if (id != blocks().WATER) return -1;
    const int32_t raw = cv_layer_get(voxels_, SBG_LAYER_WATER, p.x, p.y, p.z);
    return raw < 0 ? -1 : water_of(raw);
}

bool World::set_water(const Pos& p, int32_t water) {
    if (closed() || !inside(p.y)) return false;
    if (cv_layer_set(voxels_, SBG_LAYER_WATER, p.x, p.y, p.z, static_cast<uint16_t>(water_stored(water))) < 0) return false;
    touched(SBG_TOUCHED_WATER, p.x, p.y, p.z);
    return true;
}

int32_t World::snow(const Pos& p) const {
    if (closed() || !inside(p.y)) return 1;
    return std::clamp(cv_layer_get(voxels_, SBG_LAYER_SNOW, p.x, p.y, p.z), 1, kMostSnow);
}

void World::set_snow(const Pos& p, int32_t layers) {
    if (layers < 0 || layers > kMostSnow) throw Error("Snow layers must be between 1 and 8");
    if (closed() || !inside(p.y)) return;
    const int32_t before = cv_layer_set(voxels_, SBG_LAYER_SNOW, p.x, p.y, p.z, static_cast<uint16_t>(layers));
    if (before < 0 || before == layers) return;
    touched(SBG_TOUCHED_CELL, p.x, p.y, p.z);
    if (const CubeRef c = cube(p.cube())) c->touch();
    if (fits_int(p)) happened(SBG_HAPPENED_SNOW, p, layers);
}

std::vector<Pos> World::drop_torches(const Pos& p, bool gone) {
    std::vector<Pos> out;
    for (const Cell& c : torch::loose(content_, Cells(&cells_), p.x, p.y, p.z, gone)) {
        const Pos at{c[0], c[1], c[2]};
        broken(static_cast<double>(at.x) + 0.5, static_cast<double>(at.y) + 0.5, static_cast<double>(at.z) + 0.5, blocks().TORCH_PLACED, std::nullopt);
        set(at, blocks().AIR);
        happened(SBG_HAPPENED_BLOCK, at, blocks().AIR);
        out.push_back(at);
    }
    return out;
}

void physics_touched(cp_world* physics, int32_t what, int64_t x, int64_t y, int64_t z) {
    if (physics == nullptr) return;
    switch (what) {
        case SBG_TOUCHED_BLOCK:
            // The neighbours, whose water flows by it, and the cells a stalagmite can share with it.
            cp_invalidate_box(physics, x - 1, y - kStalagmiteReach, z - 1, x + 2, y + kStalagmiteReach + 1, z + 2);
            return;
        case SBG_TOUCHED_WATER: cp_invalidate_box(physics, x - 1, y, z - 1, x + 2, y + 1, z + 2); return;
        case SBG_TOUCHED_CELL: cp_invalidate_cell(physics, x, y, z); return;
        case SBG_TOUCHED_CUBE: cp_invalidate_box(physics, (x << 5) - 1, (y << 5) - 1, (z << 5) - 1, (x << 5) + 33, (y << 5) + 33, (z << 5) + 33); return;
        default: return;
    }
}

void World::touched(int32_t what, int64_t x, int64_t y, int64_t z) const { physics_touched(physics_.load(std::memory_order_acquire), what, x, y, z); }

// ---- cubes ---------------------------------------------------------------------------------------------------------------------------

World::CubeRef World::cube(const CubePos& c) const {
    {
        const std::shared_lock lock(cubes_mutex_);
        if (const auto it = cubes_.find(c); it != cubes_.end()) return it->second;
    }
    if (mode_ != SBG_WORLD_DETACHED || !has_cube(c)) return nullptr;
    const std::unique_lock lock(cubes_mutex_);
    return cubes_.try_emplace(c, std::make_shared<Cube>(c)).first->second;
}

World::CubeRef World::need_cube(const CubePos& c) {
    if (closed()) return nullptr;
    const int64_t low = c.y << 5;
    if (!has_cube(c) && low + 32 > min_y_ && low < max_y_) {
        bool free = mode_ == SBG_WORLD_DETACHED;
        if (!free) {
            int64_t least = 0, most = 0, sky = 0;
            free = cv_top_range(voxels_, c.x, c.z, &least, &most, &sky) == CV_OK && low >= most;
        }
        if (free && cv_cube_create(voxels_, c.x, c.y, c.z, static_cast<uint16_t>(blocks().AIR)) >= 0) {
            CubeRef made;
            {
                const std::unique_lock lock(cubes_mutex_);
                made = cubes_.try_emplace(c, std::make_shared<Cube>(c)).first->second;
            }
            touched(SBG_TOUCHED_CUBE, c.x, c.y, c.z);
            if (mode_ == SBG_WORLD_CLIENT) tell(SBG_CUBE_PREDICTED, c);
            return made;
        }
    }
    return cube(c);
}

std::vector<World::CubeRef> World::cubes() const {
    std::vector<CubeRef> out;
    {
        const std::shared_lock lock(cubes_mutex_);
        out.reserve(cubes_.size());
        for (const auto& [at, c] : cubes_) out.push_back(c);
    }
    std::ranges::sort(out, {}, [](const CubeRef& c) { return c->pos; });
    return out;
}

void World::each_state(const Cube& cube, const StateVisit& visit) const {
    if (closed()) return;
    thread_local std::vector<uint16_t> buffer(size_t{2} * CV_CUBE_CELLS);
    const CubePos& c = cube.pos;
    const int64_t n = cv_layer_scan(voxels_, SBG_LAYER_STATE, c.x, c.y, c.z, buffer.data(), buffer.data() + CV_CUBE_CELLS, CV_CUBE_CELLS);
    std::map<uint16_t, std::string> texts = cube.texts();
    // Their own copy: a visit may change cells.
    std::vector<std::pair<uint16_t, std::string>> found;
    for (int64_t i = 0; i < n; i++) {
        const uint16_t cell = buffer[static_cast<size_t>(i)];
        if (const auto it = texts.find(cell); it != texts.end()) {
            found.emplace_back(cell, std::move(it->second));
            texts.erase(it);
        } else if (const char* name = states_.name(buffer[static_cast<size_t>(CV_CUBE_CELLS + i)]); name != nullptr) {
            found.emplace_back(cell, name);
        }
    }
    for (auto& [cell, text] : texts) found.emplace_back(cell, std::move(text));
    for (const auto& [cell, text] : found) visit(Pos::in(c, cell), text);
}

void World::each_own_state(const Cube& cube, const StateVisit& visit) const {
    each_state(cube, [&](const Pos& p, const std::string& raw) {
        if (const TextView own = state::payload(std::string_view(raw))) visit(p, std::string(*own));
    });
}

void World::begin(const CubeRef& c) {
    if (decides()) {
        flowing.installed(c->pos);
        leaves.installed(c->pos);
        saplings.installed(*c);
        bushes.resume(*c);
        kelp.installed(*c);
        wheat.resume(*c);
        soil.installed(*c);
    }
    if (keepers_ != nullptr) keepers_->installed(*c);
    tell(SBG_CUBE_INSTALLED, c->pos);
}

void World::installed(const CubePos& c) {
    CubeRef ref;
    {
        const std::unique_lock lock(cubes_mutex_);
        ref = cubes_.try_emplace(c, std::make_shared<Cube>(c)).first->second;
    }
    std::string bytes(4096, '\0');
    for (;;) {
        const int64_t n = cv_cube_get_blob(voxels_, c.x, c.y, c.z, reinterpret_cast<uint8_t*>(bytes.data()), static_cast<int64_t>(bytes.size()));
        if (n >= 0) {
            bytes.resize(static_cast<size_t>(n));
            break;
        }
        if (n == CV_ERR_MISSING || static_cast<size_t>(-n) <= bytes.size()) {
            bytes.clear();
            break;
        }
        bytes.resize(static_cast<size_t>(-n));
    }
    ref->read(bytes);
    touched(SBG_TOUCHED_CUBE, c.x, c.y, c.z);
    begin(ref);
}

void World::save_plants(const CubePos& c) {
    saplings.save(c);
    bushes.save(c);
    kelp.save(c);
    wheat.save(c);
}

void World::write_down(Cube& c) {
    if (!decides()) return;
    std::string bytes;
    if (c.take(bytes)) {
        cv_cube_set_blob(voxels_, c.pos.x, c.pos.y, c.pos.z, reinterpret_cast<const uint8_t*>(bytes.data()), static_cast<int64_t>(bytes.size()));
    }
}

void World::leaving(const CubePos& c) {
    const CubeRef ref = cube(c);
    if (!ref) return;
    tell(SBG_CUBE_LEAVING, c);
    if (keepers_ != nullptr) keepers_->leaving(*ref);
    if (decides()) save_plants(c);
    tell(SBG_CUBE_PENDING, c);
    write_down(*ref);
}

void World::stays(const CubePos& c) {
    const CubeRef ref = cube(c);
    if (!ref) return;
    if (keepers_ != nullptr) keepers_->stays(*ref);
    tell(SBG_CUBE_STAYS, c);
}

void World::gone(const CubePos& c) {
    CubeRef ref;
    {
        const std::unique_lock lock(cubes_mutex_);
        if (const auto it = cubes_.find(c); it != cubes_.end()) {
            ref = std::move(it->second);
            cubes_.erase(it);
        }
    }
    touched(SBG_TOUCHED_CUBE, c.x, c.y, c.z);
    if (!ref) return;
    if (decides()) {
        flowing.gone(c);
        leaves.gone(c);
        saplings.gone(c);
        bushes.gone(c);
        kelp.gone(c);
        wheat.gone(c);
        soil.gone(c);
    }
    if (keepers_ != nullptr) keepers_->gone(c);
    tell(SBG_CUBE_GONE, c);
}

void World::changed(const CubePos& c) {
    touched(SBG_TOUCHED_CUBE, c.x, c.y, c.z);
    const CubeRef ref = cube(c);
    if (!ref) return;
    // The generator writes wild bushes after their cube has come.
    if (decides()) bushes.resume(*ref);
    tell(SBG_CUBE_CHANGED, c);
}

void World::stream(cv_stream* stream, const cv_budget& budget) {
    if (closed() || stream == nullptr) return;
    const cv_event* events = nullptr;
    const int32_t n = cv_stream_tick(stream, &budget, &events);
    if (n < 0) throw Error("the stream: " + std::to_string(n));
    for (const cv_event& e : std::span(events, static_cast<size_t>(n))) {
        const CubePos c{e.cx, e.cy, e.cz};
        // One that fails is no reason to miss the others.
        try {
            switch (e.type) {
                case CV_EV_INSTALLED: installed(c); break;
                case CV_EV_UNLOAD_PENDING: leaving(c); break;
                case CV_EV_UNLOAD_CANCELLED: stays(c); break;
                case CV_EV_UNLOADED: gone(c); break;
                case CV_EV_CHANGED: changed(c); break;
                case CV_EV_REMESHED:
                    if (e.mesh >= 0) host_.mesh(host_.user, e.mesh);
                    break;
                case CV_EV_COLUMN_READY: tell(SBG_COLUMN_READY, {c.x, 0, c.z}); break;
                case CV_EV_COLUMN_UNREADY: tell(SBG_COLUMN_UNREADY, {c.x, 0, c.z}); break;
                default: break;
            }
        } catch (const std::exception& x) {
            log::error("Stream event " + std::to_string(e.type) + " at (" + std::to_string(c.x) + ", " + std::to_string(c.y) + ", " + std::to_string(c.z) +
                       ") failed: " + x.what());
        }
    }
}

void World::reload(const CubePos& c) {
    if (cube(c)) {
        leaving(c);
        gone(c);
    }
    if (has_cube(c)) installed(c);
}

void World::settle() {
    std::vector<CubePos> loaded;
    for (const CubeRef& c : cubes()) {
        loaded.push_back(c->pos);
        c->set_section(Bushes::kSection, nullptr);  // the timers that wild bushes got in the order the land came
        write_down(*c);
        gone(c->pos);
    }
    random_.restart();
    for (const CubePos& c : loaded) installed(c);
}

void World::flush(bool closing) {
    if (closed()) return;
    for (const CubeRef& c : cubes()) {
        if (!closing) {
            if (keepers_ != nullptr) keepers_->flush(*c);
            if (decides()) save_plants(c->pos);
            tell(SBG_CUBE_SAVING, c->pos);
        }
        write_down(*c);
    }
}

void World::tick(float seconds) {
    flowing.tick(seconds);
    leaves.tick(seconds);
    saplings.tick(seconds);
    bushes.tick(seconds);
    kelp.tick(seconds);
    soil.tick(seconds);
    wheat.tick(seconds);
}

}  // namespace stonebreak
