#include "game/terrain_model/machine.hpp"

#include "game/abi.hpp"
#include "game/java.hpp"
#include "game/terrain_model/text.hpp"

struct sbg_download {
    const std::function<bool(std::string_view)>& take;
    bool stopped = false;
};

int32_t sbg_download_put(sbg_download* to, const void* data, int64_t size) {
    if (to == nullptr || to->stopped || size < 0) return SBG_ERROR;
    const bool on = stonebreak::abi::guard(false, [&] { return to->take(std::string_view(static_cast<const char*>(data), static_cast<size_t>(size))); });
    to->stopped = !on;
    return on ? SBG_OK : SBG_ERROR;
}

namespace stonebreak::terrain {

namespace {

// The networks, what they have worked out and the game's own pictures do not fit into less. There is no way without a card.
constexpr int64_t kTooLittleVram = 4096;
constexpr int64_t kLeastRam = 15 * 1024;  // a machine with 16 GB says a little less
constexpr int32_t kLeastCpus = 8;

std::string gib(int64_t mib) { return fixed(static_cast<double>(mib) / 1024.0, 1); }

}  // namespace

std::string Specs::text() const {
    return (gpu ? *gpu + " (" + std::to_string(vram_mib) + " MiB)" : std::string("no NVIDIA GPU")) + ", " + std::to_string(cpus) + " logical CPUs, " +
           (ram_mib < 0 ? std::string("unknown RAM") : gib(ram_mib) + " GiB RAM");
}

void pick_gpu(const std::vector<std::string_view>& lines, Specs& into) {
    if (lines.empty()) return;
    const std::string_view line = lines[lines.size() > 1 ? 1 : 0];
    const size_t comma = line.rfind(',');  // a name may have one too
    if (comma == std::string_view::npos) return;
    const std::string_view name = java::strip(line.substr(0, comma)), mib = java::strip(line.substr(comma + 1));
    if (name.empty() || mib.empty() || mib.find_first_not_of("0123456789") != std::string_view::npos) return;
    const std::optional<int64_t> n = parse_long(mib);
    if (!n) return;
    into.gpu = name;
    into.vram_mib = *n;
}

Verdict judge(const Specs& s) {
    std::string missing;
    const auto add = [&](const std::string& what) { missing += (missing.empty() ? "" : "; ") + what; };
    if (!s.gpu) {
        add("no NVIDIA GPU found");
    } else if (s.vram_mib <= kTooLittleVram) {
        add(*s.gpu + " has " + std::to_string(s.vram_mib) + " MiB of VRAM, needs more than " + std::to_string(kTooLittleVram) + " MiB");
    }
    if (s.ram_mib >= 0 && s.ram_mib < kLeastRam) add(gib(s.ram_mib) + " GiB of RAM, needs " + std::to_string(kLeastRam / 1024) + " GiB");
    if (s.cpus < kLeastCpus) add(std::to_string(s.cpus) + " logical CPUs, needs " + std::to_string(kLeastCpus));
    return {missing.empty(), missing.empty() ? "" : missing + " (standard terrain still works)", s};
}

std::string disabled_text(const Verdict& v) { return std::string(MODEL_NAME) + " is disabled on this system: " + v.reason; }

Machine::Machine(const sbg_model_host& host) : host_(host) {
    if (host.property == nullptr || host.run == nullptr || host.download == nullptr || host.maker == nullptr) throw Error("a host without its functions");
    if (host.engine_file != nullptr) engine_ = files::path(host.engine_file);
    if (host.terrain_file != nullptr) terrain_ = files::path(host.terrain_file);
}

std::optional<std::string> Machine::property(const std::string& name) const {
    sbg_bytes out;
    return host_.property(host_.user, name.c_str(), &out) > 0 ? std::optional(out.bytes) : std::nullopt;
}

std::optional<std::string> Machine::filled(const std::string& name) const {
    std::optional<std::string> v = property(name);
    return v && !java::blank(*v) ? v : std::nullopt;
}

bool Machine::is(const std::string& name, std::string_view value) const {
    const std::optional<std::string> v = property(name);
    return v && java::equals_ignore_case(*v, value);
}

int64_t Machine::number(const std::string& name, int64_t otherwise) const {
    const std::optional<std::string> v = property(name);
    return v ? decode_long(*v).value_or(otherwise) : otherwise;
}

std::optional<std::vector<std::string>> Machine::run(const std::vector<std::string>& command, int32_t seconds, std::string& why) const {
    std::vector<const char*> words;
    for (const std::string& w : command) words.push_back(w.c_str());
    sbg_bytes out;
    int32_t code = 0;
    const int32_t result = host_.run(host_.user, words.data(), static_cast<int32_t>(words.size()), seconds, &code, &out);
    if (result == SBG_ERROR) why = out.bytes;
    if (result != SBG_OK || code != 0) return std::nullopt;
    std::vector<std::string> all;
    for (const std::string_view line : lines(out.bytes)) {
        if (!java::blank(line)) all.emplace_back(line);
    }
    return all;
}

int32_t Machine::download(const std::string& url, int32_t connect_seconds, int32_t seconds, const std::function<bool(std::string_view)>& take) const {
    sbg_download to{take};
    sbg_bytes why;
    const int32_t status = host_.download(host_.user, url.c_str(), connect_seconds, seconds, &to, &why);
    if (status < 0) throw Error(why.bytes);
    return status;
}

sbg_tile_maker Machine::maker() const {
    sbg_tile_maker m{};
    sbg_bytes why;
    if (host_.maker(host_.user, &m, &why) != SBG_OK) throw Error(why.bytes);
    return m;
}

std::optional<files::Path> Machine::engine() const {
    if (const auto set = filled("stonebreak.terrain.cendaLib")) return files::path(*set);
    return engine_;
}

const Verdict& Machine::verdict() const {
    std::call_once(judged_, [&] {
        Specs specs;
        specs.ram_mib = host_.ram_mib;
        specs.cpus = host_.cpus;
        std::string why;
        if (const auto out = run({"nvidia-smi", "--query-gpu=name,memory.total", "--format=csv,noheader,nounits"}, 10, why)) {
            pick_gpu({out->begin(), out->end()}, specs);
        }
        if (is("stonebreak.daedalus.requirements", "off")) {
            log::warn(std::string(MODEL_NAME) + " system requirements skipped (-Dstonebreak.daedalus.requirements=off) on " + specs.text() +
                      "; below the bar the model may run out of GPU memory");
            verdict_ = {true, "", specs};
            return;
        }
        verdict_ = judge(specs);
        if (verdict_.enough) log::info(std::string(MODEL_NAME) + " system requirements met: " + specs.text());
        else log::warn(disabled_text(verdict_));
    });
    return verdict_;
}

// ---- Places --------------------------------------------------------------------------------------------------------------------------------------

files::Path Places::root() const {
    const files::Path start = files::path(files::text(std::filesystem::absolute(files::path(machine_.property("user.dir", ".")))));
    for (files::Path folder = start;; folder = folder.parent_path()) {
        if (files::is_folder(folder / "Models" / MODEL_NAME)) return folder;
        if (folder == folder.parent_path()) return start;
    }
}

files::Path Places::from_root(const std::string& property, const std::string& otherwise) const {
    const files::Path p = files::path(machine_.property(property).value_or(otherwise));
    return p.is_absolute() ? p : root() / p;
}

files::Path Places::project() const { return from_root("stonebreak.tgmpipe.repoDir", std::string("Models/") + MODEL_NAME); }
files::Path Places::logs() const { return from_root("stonebreak.tgmpipe.logDir", "Models/logs"); }

}  // namespace stonebreak::terrain
