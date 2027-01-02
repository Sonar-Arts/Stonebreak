#include "server/runtime.hpp"

#include "cenda/kernels.h"
#include "mason/assets.h"
#include "stonebreak/generation.h"

#include <algorithm>
#include <atomic>
#include <fstream>
#include <iterator>
#include <stdexcept>
#include <string_view>
#include <system_error>
#include <thread>

#if defined(_WIN32)
#ifndef NOMINMAX
#define NOMINMAX
#endif
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#include <windows.h>
#else
#include <dlfcn.h>
#endif

namespace fs = std::filesystem;

namespace stonebreak::program {

namespace {

std::runtime_error failed(const std::string& what) { return std::runtime_error(what + ": " + sbg_last_error()); }

void need(int32_t result, const char* what) {
    if (result < 0) throw failed(what);
}

// Of a path in the game, "/sbo/blocks/SB_Stone.sbo": where it is on the disk, the last folder first.
fs::path inside(const fs::path& folder, std::string_view path) {
    const auto* const text = reinterpret_cast<const char8_t*>(path.data());
    return folder / fs::path(std::u8string_view(text, path.size())).relative_path();
}

int32_t say(sbg_bytes* to, const std::string& why) {
    sbg_bytes_put(to, why.data(), static_cast<int64_t>(why.size()));
    return -1;
}

int32_t read_file(void* user, const char* path, sbg_bytes* to) {
    const auto& folders = *static_cast<const std::vector<fs::path>*>(user);
    for (auto folder = folders.rbegin(); folder != folders.rend(); ++folder) {
        const fs::path file = inside(*folder, path);
        std::error_code error;
        if (!fs::is_regular_file(file, error)) continue;
        std::ifstream in(file, std::ios::binary);
        const std::string bytes{std::istreambuf_iterator<char>(in), {}};
        if (!in.good() && !in.eof()) return say(to, "it cannot be read");
        sbg_bytes_put(to, bytes.data(), static_cast<int64_t>(bytes.size()));
        return 1;
    }
    return 0;
}

int32_t list_folder(void* user, const char* folder, const char* suffix, sbg_bytes* to) {
    const auto& folders = *static_cast<const std::vector<fs::path>*>(user);
    std::string base(folder);
    if (base.empty() || base.back() != '/') base += '/';
    std::vector<std::string> found;
    bool there = false;
    for (const fs::path& root : folders) {
        std::error_code error;
        const fs::directory_iterator files(inside(root, folder), error);
        if (error) continue;
        there = true;
        for (const fs::directory_entry& e : files) {
            const std::u8string name = e.path().filename().u8string();
            const std::string text(reinterpret_cast<const char*>(name.data()), name.size());
            if (e.is_regular_file(error) && text.ends_with(suffix)) found.push_back(base + text);
        }
    }
    if (!there) return 0;
    std::sort(found.begin(), found.end());
    found.erase(std::unique(found.begin(), found.end()), found.end());
    std::string all;
    for (const std::string& path : found) (all += path) += '\0';
    sbg_bytes_put(to, all.data(), static_cast<int64_t>(all.size()));
    return 1;
}

#if defined(STONEBREAK_LINKS_ENGINE)
// A function in the engine this program is linked to. On Windows the address of an imported function is that of a stub in the program itself.
const void* linked_engine() {
#if defined(_WIN32)
    HMODULE engine = GetModuleHandleW(L"cenda_kernels.dll");
    return engine == nullptr ? nullptr : reinterpret_cast<const void*>(GetProcAddress(engine, "ck_abi_version"));
#else
    return reinterpret_cast<const void*>(&ck_abi_version);
#endif
}
#endif

}  // namespace

const void* function_of(const fs::path& library, const char* name) {
#if defined(_WIN32)
    fs::path path = fs::absolute(library);
    HMODULE opened = LoadLibraryExW(path.make_preferred().c_str(), nullptr, LOAD_WITH_ALTERED_SEARCH_PATH);
    const void* const function = opened == nullptr ? nullptr : reinterpret_cast<const void*>(GetProcAddress(opened, name));
    const std::string why = opened == nullptr ? "error " + std::to_string(GetLastError()) : std::string("it has no ") + name;
#else
    void* const opened = dlopen(fs::absolute(library).c_str(), RTLD_NOW | RTLD_LOCAL);
    const void* const function = opened == nullptr ? nullptr : dlsym(opened, name);
    const std::string why = function == nullptr ? dlerror() : "";
#endif
    if (function == nullptr) throw std::runtime_error("the library " + library.string() + " cannot be used: " + why);
    return function;
}

struct Runtime::Inside {
    std::vector<fs::path> folders;
    mas_registry* registry = nullptr;
    sbg_content* content = nullptr;
    std::atomic<bool> ends{false};
    std::vector<std::thread> workers;

    ~Inside() {
        ends = true;
        if (registry != nullptr) mas_shutdown(registry);
        for (std::thread& w : workers) w.join();
        if (content != nullptr) sbg_content_destroy(content);
        if (registry != nullptr) mas_destroy(registry);
    }

    void work() const {
        mas_job job{};
        while (!ends) {
            const int32_t got = mas_job_next(registry, 200, &job);
            if (got < 0) return;
            if (got == 1) sbg_content_run(content, &job);
        }
    }
};

Runtime::Runtime(const RuntimeOptions& options) : in_(std::make_unique<Inside>()) {
#if defined(STONEBREAK_LINKS_ENGINE)
    need(sbg_engine(options.engine.empty() ? linked_engine() : function_of(options.engine, "ck_abi_version")), "the engine");
#else
    need(sbg_engine(function_of(options.engine, "ck_abi_version")), "the engine");
#endif
    if (!options.worldgen.empty()) need(sbg_worldgen(function_of(options.worldgen, "sbw_last_error")), "the land's generator");
    for (const fs::path& folder : options.resources) {
        if (!fs::is_directory(folder / "sbo")) throw std::runtime_error("the game's files are not in " + folder.string() + ": it has no folder sbo");
        in_->folders.push_back(folder);
    }
    in_->registry = mas_create();
    const sbg_host host = {&in_->folders, &read_file, &list_folder, [](void*, const void*) {}};
    in_->content = in_->registry == nullptr ? nullptr : sbg_content_create(in_->registry, &host);
    if (in_->content == nullptr) throw failed("the blocks and items");
    for (int i = 0; i < std::max(1, options.threads); i++) in_->workers.emplace_back([inside = in_.get()] { inside->work(); });
    need(sbg_content_start(in_->content), "the blocks and items");
    need(sbg_content_load(in_->content), "the blocks and items");
}

Runtime::~Runtime() = default;

sbg_content* Runtime::content() const { return in_->content; }

void Runtime::update() {
    mas_event event{};
    while (mas_next_event(in_->registry, &event) > MAS_EVENT_NONE) sbg_content_handle(in_->content, &event);
}

}  // namespace stonebreak::program
