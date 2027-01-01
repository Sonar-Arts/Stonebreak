// stonebreak/terrain_model.h
#include "game/abi.hpp"
#include "game/terrain_model/columns.hpp"
#include "game/terrain_model/pipe.hpp"
#include "game/terrain_model/text.hpp"
#include "game/terrain_model/worlds.hpp"

#include <unordered_map>

using namespace stonebreak;
using namespace stonebreak::terrain;

struct sbg_tiles {
    std::shared_ptr<TileCache> cache;
};

struct sbg_far_land {
    std::shared_ptr<FarLand> far;
};

struct sbg_tile_profiles {
    std::shared_ptr<TileCache> cache;  // to be closed and resized; none over somebody else's tiles
    Columns columns;
};

struct sbg_tile_store {
    TileStore store;
};

struct sbg_model {
    Machine machine;
    Places places{machine};
    Models models{machine, places};
    Nvrtc nvrtc{machine, places};
    Pipe pipe{machine, places, models, nvrtc};
    std::mutex mutex;
    std::vector<std::unique_ptr<sbg_tile_profiles>> profiles;  // a few words each; a generator that is closing may still have one in its hands

    explicit sbg_model(const sbg_model_host& host) : machine(host) {}
};

namespace {

// As abi::guard, and tells the reasons for having no tile apart.
template <class Body>
int32_t tiles(const Body& body) noexcept {
    try {
        return body();
    } catch (const TileError& e) {
        abi::set_error(e.what());
        return e.result();
    } catch (const std::exception& e) {
        abi::set_error(e.what());
    } catch (...) {
        abi::set_error("unknown error");
    }
    return SBG_ERROR;
}

Progress hears(sbg_model_progress_fn progress, void* user) {
    return [progress, user](double fraction) { return progress == nullptr || progress(user, fraction) != 0; };
}

std::optional<ModelRef> ref(const char* path, const char* content_id) {
    return path == nullptr ? std::nullopt : std::optional(ModelRef(path, abi::view(content_id)));
}

// Tiles that stay their host's.
class HostTiles : public TileSource {
public:
    HostTiles(sbg_tile_at_fn at, void* user) : at_(at), user_(user) {}
    TileRef tile(int32_t x, int32_t z) override {
        const sbg_tile* t = at_ == nullptr ? nullptr : at_(user_, x, z);
        if (t == nullptr) throw failed("no tile for (" + std::to_string(x) + "," + std::to_string(z) + ")");
        return TileRef::shared(static_cast<const Tile*>(t));
    }

private:
    const sbg_tile_at_fn at_;
    void* const user_;
};

std::shared_ptr<TileSource> source(const sbg_tile_source& from) {
    if (from.tiles != nullptr) return from.tiles->cache;
    return std::make_shared<HostTiles>(from.at, from.user);
}

// Fetches a host has not answered.
class Fetches {
public:
    int64_t add(std::shared_ptr<TileAsk> ask) {
        const std::lock_guard lock(mutex_);
        open_.emplace(++last_, std::move(ask));
        return last_;
    }
    std::shared_ptr<TileAsk> take(int64_t request) {
        const std::lock_guard lock(mutex_);
        const auto at = open_.find(request);
        if (at == open_.end()) return nullptr;
        std::shared_ptr<TileAsk> ask = std::move(at->second);
        open_.erase(at);
        return ask;
    }

private:
    std::mutex mutex_;
    int64_t last_ = 0;
    std::unordered_map<int64_t, std::shared_ptr<TileAsk>> open_;
};
Fetches& fetches = *new Fetches;  // never ends: a thread may still answer when the process does

void say(const Verdict& v, sbg_machine& out) {
    thread_local std::string gpu, reason;
    gpu = v.specs.gpu.value_or("");
    reason = v.reason;
    out = {v.specs.gpu ? gpu.c_str() : nullptr, v.specs.vram_mib, v.specs.ram_mib, v.specs.cpus, v.enough, v.enough ? nullptr : reason.c_str()};
}

void say(const Models::Choice& c, sbg_model_choice& out) {
    thread_local Models::Choice last;
    last = c;
    out = {last.path.c_str(), last.notice ? last.notice->c_str() : nullptr, last.own, 0};
}

// "name=text" a line.
std::map<std::string, std::string> pairs(const char* text) {
    std::map<std::string, std::string> out;
    for (const std::string_view line : lines(abi::view(text))) {
        const size_t at = line.find('=');
        if (at != std::string_view::npos) out[std::string(line.substr(0, at))] = line.substr(at + 1);
    }
    return out;
}

int32_t profile_fill(void* user, int64_t cx, int64_t cz, void* profile) {
    const int32_t result = tiles([&] {
        static_cast<sbg_tile_profiles*>(user)->columns.fill(cx, cz, *static_cast<sbw_column_profile*>(profile));
        return 1;
    });
    return result == 1 ? 1 : 0;
}
void profile_resize(void* user, int32_t keep, int32_t most) {
    auto* p = static_cast<sbg_tile_profiles*>(user);
    if (p->cache == nullptr) return;
    p->cache->keep(keep);
    p->cache->grow(most);
}
void profile_close(void* user) {
    abi::guard(SBG_ERROR, [&] {
        if (auto* p = static_cast<sbg_tile_profiles*>(user); p->cache != nullptr) p->cache->close();
        return SBG_OK;
    });
}
void say(sbg_tile_profiles* p, sbg_profiles* out) { abi::need(out, "profiles") = {p, profile_fill, profile_resize, profile_close}; }

std::shared_ptr<TileCache> cache_of(sbg_model& m, int64_t seed, int32_t lod, int32_t priority, int32_t scale, int32_t layout, int32_t curve, int32_t keep) {
    if (keep == 0) keep = static_cast<int32_t>(m.machine.number("stonebreak.tgmpipe.maxCachedTiles", 64));
    return std::make_shared<TileCache>(m.pipe.fetch(world_number(scale, layout, curve)), seed, lod, priority, SBG_TILE_SIZE, keep);
}

}  // namespace

// ---- Tiles ---------------------------------------------------------------------------------------------------------------------------------------

const sbg_tile* sbg_tile_make(const sbg_tile* values) {
    return abi::guard(static_cast<const sbg_tile*>(nullptr), [&]() -> const sbg_tile* { return Tile::copy(abi::need(values, "values")); });
}
const sbg_tile* sbg_tile_keep(const sbg_tile* tile) {
    if (tile != nullptr) static_cast<const Tile*>(tile)->keep();
    return tile;
}
void sbg_tile_release(const sbg_tile* tile) {
    if (tile != nullptr) static_cast<const Tile*>(tile)->release();
}

// ---- The model -----------------------------------------------------------------------------------------------------------------------------------

int32_t sbg_tile_maker_of(const void* function, sbg_tile_maker* out) {
    return abi::guard(SBG_ERROR, [&] {
        abi::need(out, "maker") = maker_of(function);
        return SBG_OK;
    });
}

sbg_model* sbg_model_create(const sbg_model_host* host) {
    return abi::guard(static_cast<sbg_model*>(nullptr), [&] { return new sbg_model(abi::need(host, "host")); });
}
void sbg_model_destroy(sbg_model* model) { delete model; }

int32_t sbg_model_ref_of(sbg_model* model, const char* path, sbg_model_ref* out) {
    return abi::guard(SBG_ERROR, [&] {
        const Models& m = abi::need(model, "model").models;
        thread_local std::string folder, id;
        const ModelRef r = m.ref_of(path == nullptr ? m.default_path() : path);
        folder = r.path;
        id = r.content_id;
        abi::need(out, "result") = {folder.c_str(), id.c_str()};
        return SBG_OK;
    });
}
int32_t sbg_model_resolve(sbg_model* model, const char* path, const char* content_id, sbg_model_choice* out) {
    return abi::guard(SBG_ERROR, [&] {
        say(abi::need(model, "model").models.resolve(ModelRef(abi::view(path), abi::view(content_id))), abi::need(out, "result"));
        return SBG_OK;
    });
}
int32_t sbg_model_use(sbg_model* model, const char* path, const char* content_id, sbg_model_choice* out) {
    return abi::guard(SBG_ERROR, [&] {
        say(abi::need(model, "model").pipe.use(ModelRef(abi::view(path), abi::view(content_id))), abi::need(out, "result"));
        return SBG_OK;
    });
}
int32_t sbg_model_use_default(sbg_model* model) {
    return abi::guard(SBG_ERROR, [&] {
        abi::need(model, "model").pipe.use_default();
        return SBG_OK;
    });
}
int32_t sbg_model_problem(sbg_model* model, const char* path, char* out, int32_t cap) {
    return abi::guard(SBG_ERROR, [&] { return abi::give(abi::need(model, "model").models.problem(std::string(abi::view(path))), out, cap); });
}
int32_t sbg_model_place(sbg_model* model, int32_t which, char* out, int32_t cap) {
    return abi::guard(SBG_ERROR, [&] {
        sbg_model& m = abi::need(model, "model");
        const std::string text = which == SBG_MODEL_PATH      ? m.pipe.model_path()
                                 : which == SBG_MODEL_EXPORT  ? files::text(m.pipe.launcher().exported())
                                 : which == SBG_MODEL_PROJECT ? files::text(m.places.project())
                                 : which == SBG_MODEL_LOGS    ? files::text(m.places.logs())
                                 : which == SBG_MODEL_TOOLS   ? files::text(m.places.tools())
                                 : which == SBG_MODEL_KERNELS ? files::text(m.places.kernels())
                                 : which == SBG_MODEL_TILES   ? files::text(m.places.tiles())
                                 : which == SBG_MODEL_LABEL   ? m.pipe.label()
                                                              : throw Error("no such place");
        return abi::give(std::string_view(text), out, cap);
    });
}
int32_t sbg_model_machine(sbg_model* model, sbg_machine* out) {
    return abi::guard(SBG_ERROR, [&] {
        say(abi::need(model, "model").machine.verdict(), abi::need(out, "result"));
        return SBG_OK;
    });
}

// ---- Setup ---------------------------------------------------------------------------------------------------------------------------------------

const char* sbg_setup_title(int32_t step) { return Setup::title(step); }
int32_t sbg_setup_start(sbg_model* model) {
    return abi::guard(SBG_ERROR, [&] {
        abi::need(model, "model").pipe.setup().start();
        return SBG_OK;
    });
}
int32_t sbg_setup_retry(sbg_model* model) {
    return abi::guard(SBG_ERROR, [&] {
        abi::need(model, "model").pipe.setup().retry();
        return SBG_OK;
    });
}
int32_t sbg_setup_get(sbg_model* model, sbg_setup* out) {
    return abi::guard(SBG_ERROR, [&] {
        thread_local Setup::Snapshot last;
        last = abi::need(model, "model").pipe.setup().snapshot();
        sbg_setup& o = abi::need(out, "result");
        o.outcome = last.outcome;
        o.work_needed = last.work_needed;
        o.elapsed_ms = last.elapsed_ms;
        o.activity = last.activity.c_str();
        o.message = last.message ? last.message->c_str() : nullptr;
        for (size_t i = 0; i < SBG_STEPS; i++) o.steps[i] = {last.steps[i].detail.c_str(), last.steps[i].fraction, last.steps[i].status, 0};
        return SBG_OK;
    });
}
int32_t sbg_setup_shows(sbg_model* model) {
    return abi::guard(SBG_ERROR, [&] { return abi::need(model, "model").pipe.setup().shows() ? 1 : 0; });
}
int32_t sbg_setup_wait(sbg_model* model, sbg_model_progress_fn progress, void* user) {
    return tiles([&] {
        abi::need(model, "model").pipe.setup().wait(hears(progress, user));
        return SBG_OK;
    });
}

// ---- The pipeline --------------------------------------------------------------------------------------------------------------------------------

int32_t sbg_model_start(sbg_model* model, sbg_model_progress_fn progress, void* user) {
    return tiles([&] {
        abi::need(model, "model").pipe.start(hears(progress, user));
        return SBG_OK;
    });
}
int32_t sbg_model_stop(sbg_model* model) {
    return abi::guard(SBG_ERROR, [&] {
        abi::need(model, "model").pipe.stop();
        return SBG_OK;
    });
}
int32_t sbg_model_prestart(sbg_model* model, const char* path, const char* content_id) {
    return abi::guard(SBG_ERROR, [&] {
        abi::need(model, "model").pipe.prestart(ref(path, content_id));
        return SBG_OK;
    });
}
int32_t sbg_model_prestart_forget(sbg_model* model) {
    return abi::guard(SBG_ERROR, [&] {
        abi::need(model, "model").pipe.prestart_forget();
        return SBG_OK;
    });
}
int32_t sbg_model_is_shut_down(sbg_model* model) { return model != nullptr && model->pipe.is_shut_down() ? 1 : 0; }

int32_t sbg_model_namespace(sbg_model* model, int32_t scale, int32_t layout, int32_t curve, char* out, int32_t cap) {
    return abi::guard(SBG_ERROR, [&] { return abi::give(abi::need(model, "model").pipe.tile_namespace(world_number(scale, layout, curve)), out, cap); });
}
int32_t sbg_model_status(sbg_model* model, char* out, int32_t cap) {
    return tiles([&] { return abi::give(std::string_view(abi::need(model, "model").pipe.status()), out, cap); });
}
int32_t sbg_model_vram(sbg_model* model, int64_t now_ms, sbg_vram* out) {
    return abi::guard(SBG_ERROR, [&] {
        const auto v = abi::need(model, "model").pipe.vram(now_ms);
        if (v) abi::need(out, "result") = *v;
        return v ? SBG_OK : SBG_NONE;
    });
}
int32_t sbg_vram_parse(const char* status, sbg_vram* out) {
    return abi::guard(SBG_ERROR, [&] {
        const auto v = read_vram(abi::view(status));
        if (v) abi::need(out, "result") = *v;
        return v ? SBG_OK : SBG_NONE;
    });
}
int64_t sbg_model_wait_more(sbg_model* model, int64_t quiet_ms, int64_t waited_ms, int64_t most_ms) {
    return model == nullptr ? 0 : model->pipe.wait_more(quiet_ms, waited_ms, most_ms);
}

// ---- Worlds --------------------------------------------------------------------------------------------------------------------------------------

int32_t sbg_tile_world(int32_t scale, int32_t layout, int32_t curve) { return world_number(scale, layout, curve); }
int32_t sbg_tile_world_config(int32_t scale, int32_t layout, int32_t curve, char* out, int32_t cap) {
    return abi::guard(SBG_ERROR, [&] { return abi::give(std::string_view(world_config(scale, layout, curve)), out, cap); });
}
int32_t sbg_beach(int32_t scale, int32_t curve, sbg_tile_rule* out) {
    return abi::guard(SBG_ERROR, [&] {
        const sbg_tile_rule b = beach(scale, curve);
        sbg_tile_rule& o = abi::need(out, "result");
        o.beach_reach = b.beach_reach;
        o.beach_band = b.beach_band;
        o.across = b.across;
        return SBG_OK;
    });
}
int32_t sbg_tile_biome(int32_t biome, int32_t height, int32_t sea, int32_t beach_band) { return biome_of(biome, height, sea, beach_band); }
int32_t sbg_tile_shade(const sbg_tile_rule* rule, int32_t mapped, int32_t biome, int64_t x, int64_t z, sbg_sea_fn sea, void* user) {
    return abi::guard(SBG_ERROR, [&] { return shaded(abi::need(rule, "rule"), mapped, biome, x, z, [&](int64_t px, int64_t pz) { return sea(user, px, pz) != 0; }); });
}
int32_t sbg_clear_of_sea(int64_t x, int64_t z, sbg_sea_fn sea, void* user) {
    return abi::guard(SBG_ERROR, [&] { return clear_of_sea(x, z, [&](int64_t px, int64_t pz) { return sea(user, px, pz) != 0; }) ? 1 : 0; });
}

// ---- The tiles of a world ------------------------------------------------------------------------------------------------------------------------

int32_t sbg_lod_priority(int64_t blocks) { return lod_priority(blocks); }

sbg_tiles* sbg_tiles_create(sbg_model* model, int64_t seed, int32_t lod, int32_t priority, int32_t scale, int32_t layout, int32_t curve, int32_t keep) {
    return abi::guard(static_cast<sbg_tiles*>(nullptr),
                      [&] { return new sbg_tiles{cache_of(abi::need(model, "model"), seed, lod, priority, scale, layout, curve, keep)}; });
}
sbg_tiles* sbg_tiles_create_from(sbg_tile_fetch_fn fetch, sbg_tile_unwanted_fn unwanted, void* user, int64_t seed, int32_t lod, int32_t priority, int32_t size, int32_t keep) {
    return abi::guard(static_cast<sbg_tiles*>(nullptr), [&] {
        if (fetch == nullptr) throw Error("no fetch");
        const TileFetch ask_host = [=](const std::shared_ptr<TileAsk>& ask, int64_t s, int32_t x, int32_t z, int32_t l, int32_t p) {
            const int64_t request = fetches.add(ask);
            fetch(user, request, s, x, z, l, p);
            ask->then([=](const TileAsk&) {
                if (fetches.take(request) != nullptr && unwanted != nullptr) unwanted(user, request);  // decided by somebody else
            });
        };
        return new sbg_tiles{std::make_shared<TileCache>(ask_host, seed, lod, priority, size, keep)};
    });
}
void sbg_tile_answer(int64_t request, const sbg_tile* tile) {
    abi::guard(SBG_ERROR, [&] {
        if (const auto ask = fetches.take(request)) {
            if (tile == nullptr) ask->refuse(failed("no tile"));
            else ask->answer(TileRef::shared(static_cast<const Tile*>(tile)));
        }
        return SBG_OK;
    });
}
void sbg_tile_refuse(int64_t request, int32_t result, const char* why) {
    abi::guard(SBG_ERROR, [&] {
        if (const auto ask = fetches.take(request)) ask->refuse({result == SBG_TILE_CANCELLED ? SBG_TILE_CANCELLED : SBG_TILE_FAILED, std::string(abi::view(why))});
        return SBG_OK;
    });
}

void sbg_tiles_close(sbg_tiles* t) {
    abi::guard(SBG_ERROR, [&] {
        abi::need(t, "tiles").cache->close();
        return SBG_OK;
    });
}
void sbg_tiles_destroy(sbg_tiles* t) {
    if (t == nullptr) return;
    sbg_tiles_close(t);
    delete t;
}

int32_t sbg_tiles_get(sbg_tiles* t, int32_t x, int32_t z, const sbg_tile** out) {
    return tiles([&] {
        abi::need(out, "result") = abi::need(t, "tiles").cache->tile(x, z).give();
        return SBG_OK;
    });
}
int32_t sbg_tiles_ask(sbg_tiles* t, int32_t x, int32_t z, sbg_tile_done_fn done, void* user) {
    return tiles([&] {
        if (done == nullptr) throw Error("nobody to tell");
        abi::need(t, "tiles").cache->ask(x, z)->then([done, user](const TileAsk& a) {
            if (a.failure()) done(user, a.failure()->result(), nullptr, a.failure()->what());
            else done(user, SBG_OK, TileRef(a.tile()).give(), nullptr);
        });
        return SBG_OK;
    });
}
void sbg_tiles_keep(sbg_tiles* t, int32_t keep) {
    if (t != nullptr) t->cache->keep(keep);
}
void sbg_tiles_grow(sbg_tiles* t, int32_t most) {
    if (t != nullptr) t->cache->grow(most);
}
int32_t sbg_tiles_kept(sbg_tiles* t) { return t == nullptr ? 0 : t->cache->kept(); }

void sbg_tiles_defer(int32_t priority) {
    abi::guard(SBG_ERROR, [&] {
        Deferred::begin(priority, nullptr);
        return SBG_OK;
    });
}
void sbg_tiles_defer_end(void) { Deferred::end(); }

// ---- What is read out of them --------------------------------------------------------------------------------------------------------------------

int32_t sbg_tile_column_get(const sbg_tile_source* from, const sbg_tile_rule* rule, int32_t x, int32_t z, sbg_tile_column* out) {
    return tiles([&] {
        const std::shared_ptr<TileSource> s = source(abi::need(from, "tiles"));
        const TileRef t = s->tile(x, z);
        const size_t at = t->at(x, z);
        const auto value = [&](const int16_t* plane) -> int32_t { return plane == nullptr ? -1 : plane[at]; };
        abi::need(out, "result") = {ground(t->height[at]), rule == nullptr ? t->biome[at] : biome_at(*s, *rule, x, z), t->water[at], value(t->river_floor), value(t->river_roof),
                                    value(t->river_flow)};
        return SBG_OK;
    });
}
int32_t sbg_tile_is_sea(const sbg_tile_source* from, int32_t lod, int64_t x, int64_t z) {
    return tiles([&] { return is_sea(*source(abi::need(from, "tiles")), lod, x, z) ? 1 : 0; });
}

sbg_far_land* sbg_far_land_create(void) {
    return abi::guard(static_cast<sbg_far_land*>(nullptr), [&] { return new sbg_far_land{std::make_shared<FarLand>()}; });
}
void sbg_far_land_destroy(sbg_far_land* far) { delete far; }
void sbg_far_land_open(sbg_far_land* far) {
    if (far != nullptr) far->far->open();
}
void sbg_far_land_close(sbg_far_land* far) {
    if (far != nullptr) far->far->close();
}

int32_t sbg_daedalus_columns(void* world, int32_t lod, sbg_profiles* out) {
    return abi::guard(0, [&] {
        const sbg_daedalus_world& w = abi::need(static_cast<const sbg_daedalus_world*>(world), "world");
        sbg_model& m = abi::need(w.model, "model");
        sbg_tile_rule rule = beach(w.scale, w.curve);
        rule.shade = w.shade;
        rule.seed = w.seed;
        const std::shared_ptr<TileCache> cache = cache_of(m, w.seed, lod, lod == 1 ? SBG_PRIORITY_WORLD : SBG_PRIORITY_LOD, w.scale, w.layout, w.curve, 0);
        auto p = std::unique_ptr<sbg_tile_profiles>(new sbg_tile_profiles{cache, Columns(cache, lod, rule, w.far == nullptr ? nullptr : w.far->far)});
        say(p.get(), out);
        const std::lock_guard lock(m.mutex);
        m.profiles.push_back(std::move(p));
        return 1;
    });
}

sbg_tile_profiles* sbg_tile_profiles_create(const sbg_tile_source* from, int32_t lod, const sbg_tile_rule* rule, sbg_far_land* far, sbg_profiles* out) {
    return abi::guard(static_cast<sbg_tile_profiles*>(nullptr), [&] {
        const sbg_tile_source& s = abi::need(from, "tiles");
        auto p = std::unique_ptr<sbg_tile_profiles>(
            new sbg_tile_profiles{s.tiles == nullptr ? nullptr : s.tiles->cache, Columns(source(s), lod, abi::need(rule, "rule"), far == nullptr ? nullptr : far->far)});
        say(p.get(), out);
        return p.release();
    });
}
void sbg_tile_profiles_destroy(sbg_tile_profiles* profiles) { delete profiles; }

// ---- The parts ----------------------------------------------------------------------------------------------------------------------------------

sbg_tile_store* sbg_tile_store_create(const char* root, const char* const* namespaces, int32_t count, int64_t bytes) {
    return abi::guard(static_cast<sbg_tile_store*>(nullptr), [&] {
        const std::vector<std::string> names(namespaces, namespaces + count);
        return new sbg_tile_store{TileStore(files::path(abi::view(root)), names, bytes)};
    });
}
void sbg_tile_store_destroy(sbg_tile_store* store) { delete store; }

int32_t sbg_tile_store_put(sbg_tile_store* store, int32_t world, int64_t seed, int32_t x, int32_t z, int32_t lod, const sbg_tile_file* tile) {
    return abi::guard(SBG_ERROR, [&] {
        const sbg_tile_file& t = abi::need(tile, "tile");
        TileData d;
        d.rows = t.rows;
        d.cols = t.cols;
        d.planes = t.planes;
        d.values.assign(t.values, t.values + d.cells() * static_cast<size_t>(t.planes));
        for (int32_t i = 0; i < t.channels; i++) {
            const uint8_t* plane = t.surface + d.cells() * static_cast<size_t>(i);
            d.surface.emplace_back(t.names[i], std::vector<uint8_t>(plane, plane + d.cells()));
        }
        abi::need(store, "store").store.put(world, seed, x, z, lod, d);
        return SBG_OK;
    });
}
int32_t sbg_tile_store_get(sbg_tile_store* store, int32_t world, int64_t seed, int32_t x, int32_t z, int32_t lod, int32_t planes, sbg_tile_file* out) {
    return abi::guard(SBG_ERROR, [&] {
        thread_local std::shared_ptr<const TileData> last;
        thread_local std::vector<const char*> names;
        thread_local std::vector<uint8_t> surface;
        last = abi::need(store, "store").store.get(world, seed, x, z, lod, planes);
        if (last == nullptr) return SBG_NONE;
        names.clear();
        surface.clear();
        for (const auto& [name, plane] : last->surface) {
            names.push_back(name.c_str());
            surface.insert(surface.end(), plane.begin(), plane.end());
        }
        abi::need(out, "result") = {last->rows, last->cols, last->planes, static_cast<int32_t>(names.size()), last->values.data(), names.data(), surface.data()};
        return SBG_OK;
    });
}
int32_t sbg_tile_store_stats(sbg_tile_store* store, char* out, int32_t cap) {
    return abi::guard(SBG_ERROR, [&] { return abi::give(std::string_view(abi::need(store, "store").store.stats()), out, cap); });
}
int32_t sbg_tile_namespace(const char* world_config, const char* model_id, const char* export_key, char* out, int32_t cap) {
    return abi::guard(SBG_ERROR, [&] { return abi::give(std::string_view(tile_namespace(abi::view(world_config), abi::view(model_id), abi::view(export_key))), out, cap); });
}
int32_t sbg_surface_slot(const char* name) { return surface_slot(abi::view(name)).value_or(SBG_NONE); }

int32_t sbg_nvrtc_verify(const char* folder, const char* pins) {
    return abi::guard(SBG_ERROR, [&] { return verify(files::path(abi::view(folder)), pairs(pins)) ? 1 : 0; });
}
int32_t sbg_nvrtc_unpack(const char* wheel, const char* folder, const char* pins) {
    return abi::guard(SBG_ERROR, [&] {
        unpack(files::path(abi::view(wheel)), files::path(abi::view(folder)), pairs(pins));
        return SBG_OK;
    });
}
int32_t sbg_nvrtc_wheel(const char* os, const char* arch, char* out, int32_t cap) {
    return abi::guard(SBG_ERROR, [&] {
        const std::optional<Wheel> w = wheel_for(abi::view(os), abi::view(arch));
        if (!w) return static_cast<int32_t>(SBG_NONE);
        std::string text = w->library + "\n" + w->url + "\n" + w->sha256 + "\n" + std::to_string(w->size);
        for (const auto& [name, sha] : w->files) text += "\n" + name + "=" + sha;
        return abi::give(std::string_view(text), out, cap);
    });
}

int32_t sbg_setup_fingerprint(const char* all, const char* facts, const char* stamp, const char* write, char* out, int32_t cap) {
    return abi::guard(SBG_ERROR, [&] {
        std::map<std::string, std::optional<files::Path>> paths;
        for (const auto& [role, path] : pairs(all)) paths[role] = path.empty() ? std::nullopt : std::optional(files::path(path));
        const Fingerprint f = Fingerprint::of(paths, pairs(facts), stamp == nullptr ? properties::Map() : Fingerprint::read(files::path(stamp)));
        if (write != nullptr) f.write(files::path(write));
        std::string text = f.value;
        for (const auto& [role, part] : f.parts) text += "\npart." + role + "=" + part;
        for (const auto& [role, record] : f.records) text += "\nfile." + role + "=" + record;
        return abi::give(std::string_view(text), out, cap);
    });
}

int32_t sbg_machine_judge(const char* smi, int64_t ram_mib, int32_t cpus, sbg_machine* out) {
    return abi::guard(SBG_ERROR, [&] {
        Specs s;
        s.ram_mib = ram_mib;
        s.cpus = cpus;
        pick_gpu(lines(abi::view(smi)), s);
        say(judge(s), abi::need(out, "result"));
        return SBG_OK;
    });
}

int64_t sbg_model_setting(sbg_model* model, int32_t which) {
    return abi::guard(int64_t{SBG_ERROR}, [&]() -> int64_t {
        const Launcher& l = abi::need(model, "model").pipe.launcher();
        switch (which) {
            case SBG_LANES: return l.lanes();
            case SBG_HOST_CACHE_BYTES: return l.host_cache_bytes();
            case SBG_POOL_KEEP_BYTES: return l.pool_keep_bytes();
            case SBG_DISK_CACHE_BYTES: return l.disk_cache_bytes();
            default: throw Error("no such setting");
        }
    });
}
int32_t sbg_lanes_for(int64_t vram_mib, int64_t ram_mib) { return lanes_for(vram_mib, ram_mib); }
int64_t sbg_host_cache_for(int64_t ram_mib) { return host_cache_for(ram_mib); }
