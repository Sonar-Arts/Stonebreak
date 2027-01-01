#include "game/terrain_model/nvrtc.hpp"

#include "game/java.hpp"
#include "game/terrain_model/digest.hpp"
#include "game/terrain_model/text.hpp"
#include "game/terrain_model/tile.hpp"
#include "game/terrain_model/zip.hpp"

#include <algorithm>
#include <fstream>

namespace stonebreak::terrain {

std::optional<Wheel> wheel_for(std::string_view os, std::string_view arch) {
    const std::string system = java::lower(os), cpu = java::lower(arch);
    if (cpu != "amd64" && cpu != "x86_64") return std::nullopt;
    if (system.starts_with("windows")) {
        return Wheel{"https://files.pythonhosted.org/packages/52/de/823919be3b9d0ccbf1f784035423c5f18f4267fb0123558d58b813c6ec86/"
                     "nvidia_cuda_nvrtc_cu12-12.9.86-py3-none-win_amd64.whl",
                     "72972ebdcf504d69462d3bcd67e7b81edd25d0fb85a2c46d3ea3517666636349", 76'408'187, "nvrtc64_120_0.dll",
                     {{"nvrtc64_120_0.dll", "0cc63349fedffeec1660b30955e8028b6e4e4c26cf1e41c56dc4569fd5eca82c"},
                      {"nvrtc-builtins64_129.dll", "c405226b0b394ed8bdc593bb1419b94a989f93248ed2873e8f2e0e27c1688ca1"}}};
    }
    if (system.find("linux") == std::string::npos) return std::nullopt;
    return Wheel{"https://files.pythonhosted.org/packages/b8/85/e4af82cc9202023862090bfca4ea827d533329e925c758f0cde964cb54b7/"
                 "nvidia_cuda_nvrtc_cu12-12.9.86-py3-none-manylinux2010_x86_64.manylinux_2_12_x86_64.whl",
                 "210cf05005a447e29214e9ce50851e83fc5f4358df8b453155d5e1918094dcb4", 89'568'129, "libnvrtc.so.12",
                 {{"libnvrtc.so.12", "7c67c6b51ea0e0279634cebd676ff7efda1674806444520c84430ad5c35fe625"},
                  {"libnvrtc-builtins.so.12.9", "6507cf33450cfb22970c2c1e7aa8e7c0a33e39d864720277b05f61a92791e2e8"}}};
}

bool verify(const files::Path& folder, const Pins& pins) {
    static std::mutex one;  // the setup and a world may look at the same time
    std::string wrong;
    bool right = false;
    {
        const std::lock_guard lock(one);
        try {
            const files::Path record = folder / ".verified";
            std::map<std::string, std::string, std::less<>> noted;
            if (files::is_file(record)) {
                const std::string text = files::read(record).value_or("");
                for (const std::string_view line : lines(text)) {
                    const size_t bar = line.find('|');
                    if (bar != std::string_view::npos && bar > 0) noted[std::string(line.substr(0, bar))] = line.substr(bar + 1);
                }
            }
            std::string now;
            bool read_again = false;
            right = true;
            for (const auto& [name, pin] : pins) {
                const files::Path p = folder / files::path(name);
                if (!files::is_file(p)) {
                    right = false;
                    break;
                }
                const std::string id = std::to_string(files::size(p)) + "|" + std::to_string(files::modified_ms(p)) + "|";
                const std::string& was = noted[name];
                const bool known = was.starts_with(id);
                const std::string sha = known ? was.substr(id.size()) : sha256_of_file(p);
                read_again |= !known;
                if (sha != pin) {
                    wrong = "NVRTC file " + files::text(p) + " does not match the pinned " + NVRTC_VERSION + " build; it will be downloaded again";
                    right = false;
                    break;
                }
                now += name + "|" + id + sha + "\n";
            }
            if (right && read_again) files::write(record, now);
        } catch (const Error&) {
            right = false;
        }
    }
    if (!wrong.empty()) log::warn(wrong);
    return right;
}

void unpack(const files::Path& wheel, const files::Path& folder, const Pins& pins) {
    files::Path part = folder;
    part += ".tmp";
    part = files::normal(part);
    files::remove_tree(part);
    files::make_folders(part);
    unzip(wheel, [&](std::string_view name) -> std::optional<files::Path> {
        const std::string file(name.substr(name.rfind('/') + 1));
        if (!name.starts_with("nvidia/cuda_nvrtc/") || !pins.contains(file)) return std::nullopt;
        return part / files::path(file);
    });
#if !defined(_WIN32)
    using enum std::filesystem::perms;
    for (const files::Path& p : files::list(part)) std::filesystem::permissions(p, owner_exec, std::filesystem::perm_options::add);
#endif
    if (!verify(part, pins)) {
        files::remove_tree(part);
        throw Error("the NVRTC libraries in " + files::text(wheel.filename()) + " are missing or do not match the pinned " + NVRTC_VERSION + " build");
    }
    files::remove_tree(folder);
    files::move_over(part, folder);
}

std::optional<files::Path> Nvrtc::set() const {
    const std::optional<std::string> v = machine_.filled("stonebreak.terrain.nvrtc");
    if (!v) return std::nullopt;
    const std::string path(java::trim(*v));
    if (!warned_.exchange(true)) {
        log::warn("NVRTC override -Dstonebreak.terrain.nvrtc=" + path + " replaces the pinned NVRTC " + NVRTC_VERSION +
                  ": kernels (and so tiles) may differ from other machines");
    }
    return files::path(path);
}

std::optional<files::Path> Nvrtc::installed() const {
    if (const auto p = set()) return p;
    const std::optional<Wheel> w = wheel();
    return w && verify(folder(), w->files) ? std::optional(folder() / files::path(w->library)) : std::nullopt;
}

files::Path Nvrtc::locate(const Note& note, const Progress& progress) const {
    if (const auto have = installed()) return *have;
    const std::optional<Wheel> w = wheel();
    if (!w) {
        throw failed("no NVRTC build for " + machine_.property("os.name", "null") + " " + machine_.property("os.arch", "null") +
                     "; name one with -Dstonebreak.terrain.nvrtc=<library>");
    }
    try {
        download(*w, folder(), note, progress);
    } catch (const Error& e) {
        throw failed(std::string("could not download the CUDA compiler (NVRTC ") + NVRTC_VERSION + "): " + e.what());
    }
    return folder() / files::path(w->library);
}

void Nvrtc::download(const Wheel& w, const files::Path& folder, const Note& note, const Progress& progress) const {
    note("downloading " + w.url);
    files::make_folders(folder.parent_path());
    files::Path part = folder;
    part += ".whl.part";
    struct Gone {
        const files::Path& p;
        ~Gone() {
            std::error_code ignored;
            std::filesystem::remove(p, ignored);
        }
    } const gone{part};
    Sha256 sha;
    {
        std::ofstream out(part, std::ios::binary | std::ios::trunc);
        if (!out) throw Error(files::text(part) + ": cannot be written");
        int64_t got = 0;
        const int32_t status = machine_.download(w.url, 20, 600, [&](std::string_view bytes) {
            out.write(bytes.data(), static_cast<std::streamsize>(bytes.size()));
            sha.add(bytes.data(), bytes.size());
            got += static_cast<int64_t>(bytes.size());
            const auto mb = [](int64_t n) { return fixed(static_cast<double>(n) / 1048576.0, 0); };
            progress("Downloading the CUDA compiler: " + mb(got) + " / " + mb(w.size) + " MB", std::min(1.0, static_cast<double>(got) / static_cast<double>(w.size)));
            return static_cast<bool>(out);
        });
        if (status != 200) throw Error("HTTP " + std::to_string(status) + " for " + w.url);
        out.close();
        if (!out) throw Error(files::text(part) + ": cannot be written");
    }
    if (const std::string digest = sha.hex(); digest != w.sha256) throw Error("checksum mismatch for " + w.url + " (got " + digest + ")");
    progress("Unpacking the CUDA compiler", -1.0);
    unpack(part, folder, w.files);
    note(std::string("NVRTC ") + NVRTC_VERSION + " installed in " + files::text(folder));
}

}  // namespace stonebreak::terrain
