#include "game/terrain_model/launcher.hpp"

#include "game/java.hpp"
#include "game/java_math.hpp"
#include "game/json.hpp"
#include "game/terrain_model/text.hpp"
#include "game/terrain_model/worlds.hpp"

#include <algorithm>
#include <cstdlib>

namespace stonebreak::terrain {

namespace {

// Entries the driver has; with two cards the second is the terrain's, the first draws the game.
size_t cards() {
    try {
        return std::max<size_t>(1, files::list("/proc/driver/nvidia/gpus").size());
    } catch (const Error&) {
        return 1;
    }
}

}  // namespace

// A second lane takes about 2.5 GB of the card's memory and as much of the machine's as the first.
int32_t lanes_for(int64_t vram_mib, int64_t ram_mib) { return vram_mib >= 16384 && ram_mib >= 48 * 1024 - 1024 ? 2 : 1; }

int64_t host_cache_for(int64_t ram_mib) {
    constexpr int64_t least = int64_t{512} << 20, most = int64_t{2048} << 20;
    return ram_mib <= 0 ? least : std::clamp((ram_mib << 20) / 32, least, most);
}

int64_t parse_bytes(const std::string& s) {
    std::string t = java::upper(java::trim(s));
    int64_t unit = 1;
    if (!t.empty()) unit = t.back() == 'K' ? int64_t{1} << 10 : t.back() == 'M' ? int64_t{1} << 20 : t.back() == 'G' ? int64_t{1} << 30 : 1;
    if (unit != 1) t.pop_back();
    const std::optional<double> n = java::parse_double(t);
    if (!n) throw Error(java::trim(t).empty() ? "empty String" : "For input string: \"" + t + "\"");
    return java::to_long(*n * static_cast<double>(unit));
}

files::Path Launcher::exported() const {
    if (const auto set = machine_.filled("stonebreak.terrain.nativeDir")) return files::path(*set);
    return models_.folder(model()) / "native";
}

int32_t Launcher::device() const {
    std::string d(java::trim(machine_.property("stonebreak.tgmpipe.device", "auto")));
    if (d == "auto" || d == "cuda") {
        const char* set = std::getenv("TERRAIN_SLM_DEVICE");
        d = set != nullptr && !java::blank(set) ? set : cards() > 1 ? "cuda:1" : "cuda:0";
    }
    if (!d.starts_with("cuda:")) throw failed("native terrain needs a CUDA device, got " + d);
    const std::optional<int32_t> n = java::parse_int(std::string_view(d).substr(5));
    if (!n) throw failed("For input string: \"" + d.substr(5) + "\"");
    return *n;
}

int64_t Launcher::megabytes(const std::string& property, int64_t otherwise) const {
    const std::optional<std::string> v = machine_.filled(property);
    if (!v) return otherwise;
    const std::optional<int64_t> n = parse_long(java::trim(*v));
    if (!n) log::warn("ignoring -D" + property + "=" + *v + " (not a number of MiB)");
    return n.value_or(otherwise);
}

int32_t Launcher::lanes() const {
    const std::string v(java::trim(machine_.property("stonebreak.terrain.lanes", "auto")));
    if (!java::equals_ignore_case(v, "auto")) {
        if (const auto n = java::parse_int(v)) return std::clamp(*n, 1, 8);
    }
    const Specs& s = machine_.verdict().specs;
    return lanes_for(s.vram_mib, s.ram_mib);
}

int64_t Launcher::host_cache_bytes() const {
    const int64_t older = megabytes("stonebreak.tgmpipe.pinnedMb", -1);
    const int64_t mb = megabytes("stonebreak.terrain.hostCacheMb", older);
    return mb >= 0 ? static_cast<int64_t>(static_cast<uint64_t>(mb) << 20) : host_cache_for(machine_.verdict().specs.ram_mib);
}

int64_t Launcher::pool_keep_bytes() const {
    return static_cast<int64_t>(static_cast<uint64_t>(std::max<int64_t>(1, megabytes("stonebreak.terrain.poolHostKeepMb", 128))) << 20);
}

int64_t Launcher::disk_cache_bytes() const { return parse_bytes(machine_.property("stonebreak.tgmpipe.diskCache", "8G")); }

Launcher::Opened Launcher::open() const {
    sbg_tile_maker functions;
    try {
        functions = machine_.maker();
    } catch (const Error& e) {
        throw failed(std::string("native terrain unavailable: ") + e.what());
    }
    models_.need(model());
    const std::optional<files::Path> engine = machine_.engine();
    if (!engine) throw failed("the Cenda engine library is not loaded");
    Maker::Options o;
    o.engine = *engine;
    o.folder = exported();
    std::string key;
    try {
        const Json k = Json::parse_first(files::read(o.folder / "manifest.json").value_or(""))["export_key"];
        key = k.null() ? "" : k.as_text();
    } catch (const Error&) {
        throw failed("unreadable native manifest in " + files::text(o.folder));
    }
    o.nvrtc = nvrtc_.locate([](const std::string&) {}, [](const std::string&, double) {});
    o.device = device();
    o.kernels = places_.kernels();
    o.host_cache_bytes = host_cache_bytes();
    o.pool_keep_bytes = pool_keep_bytes();
    log::info("native terrain host memory: window caches " + std::to_string(o.host_cache_bytes >> 20) + " MiB, pinned pool reserve " +
              std::to_string(o.pool_keep_bytes >> 20) + " MiB per lane");
    try {
        return {std::make_unique<Maker>(functions, o), key, o.device};
    } catch (const Error& e) {
        throw failed(std::string("native terrain failed to open: ") + e.what());
    }
}

std::shared_ptr<Service> Launcher::start() const {
    const auto began = std::chrono::steady_clock::now();
    Opened o = open();
    try {
        o.maker->set_lanes(lanes());  // before the warm-up, which makes ready what each of them needs
        o.maker->warm_up();
        Service::Settings s;
        s.express = !java::equals_ignore_case(java::trim(machine_.property("stonebreak.terrain.expressLane", "on")), "off");
        s.trim_seconds = machine_.number("stonebreak.terrain.idleTrimSeconds", 5);
        s.release_seconds = machine_.number("stonebreak.terrain.idleReleaseSeconds", 120);
        s.log_seconds = machine_.number("stonebreak.terrain.memLog", 0);
        const std::string info = o.maker->info();
        std::shared_ptr<Service> service = Service::start(std::move(o.maker), world_configs(), places_.tiles(), disk_cache_bytes(), o.export_key, s);
        const auto ms = std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - began).count();
        log::info("native terrain ready in " + std::to_string(ms) + " ms on cuda:" + std::to_string(o.device) + ": " + info);
        return service;
    } catch (const TileError&) {
        throw;
    } catch (const std::exception& e) {
        throw failed(std::string("native terrain failed to start: ") + e.what());
    }
}

}  // namespace stonebreak::terrain
