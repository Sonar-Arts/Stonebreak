// Opening libraries and listing the loaded ones, the same way on Linux and Windows. Paths are UTF-8.
#pragma once

#include <algorithm>
#include <cctype>
#include <string>
#include <vector>

#if defined(_WIN32)
#ifndef NOMINMAX
#define NOMINMAX
#endif
#include <windows.h>
#include <psapi.h>
#else
#include <dlfcn.h>
#include <link.h>
#endif

namespace libs {

struct Image {
    const void* base;
    std::string path;
};

#if defined(_WIN32)

inline std::wstring wide(const std::string& s) {
    std::wstring w(static_cast<size_t>(MultiByteToWideChar(CP_UTF8, 0, s.data(), static_cast<int>(s.size()), nullptr, 0)), L'\0');
    MultiByteToWideChar(CP_UTF8, 0, s.data(), static_cast<int>(s.size()), w.data(), static_cast<int>(w.size()));
    return w;
}
inline std::string narrow(const std::wstring& w) {
    std::string s(static_cast<size_t>(WideCharToMultiByte(CP_UTF8, 0, w.data(), static_cast<int>(w.size()), nullptr, 0, nullptr, nullptr)), '\0');
    WideCharToMultiByte(CP_UTF8, 0, w.data(), static_cast<int>(w.size()), s.data(), static_cast<int>(s.size()), nullptr, nullptr);
    return s;
}
// A path or a plain name. May load a library, also a second copy of one that is there.
inline void* open(const std::string& what) {
    std::string s = what;
    std::replace(s.begin(), s.end(), '/', '\\');
    return LoadLibraryW(wide(s).c_str());
}
// The library only if it is loaded already; never loads one.
inline void* loaded(const std::string& what) {
    std::string s = what;
    std::replace(s.begin(), s.end(), '/', '\\');
    HMODULE m = nullptr;
    return GetModuleHandleExW(0, wide(s).c_str(), &m) ? m : nullptr;
}
// The library this address lies in.
inline void* holding(const void* address) {
    HMODULE m = nullptr;
    return GetModuleHandleExW(GET_MODULE_HANDLE_EX_FLAG_FROM_ADDRESS, static_cast<LPCWSTR>(address), &m) ? m : nullptr;
}
// Only what the library itself has, not what it depends on.
inline void* symbol(void* lib, const char* name) {
    return reinterpret_cast<void*>(GetProcAddress(static_cast<HMODULE>(lib), name));
}
inline std::string error() { return "Windows error " + std::to_string(GetLastError()); }

inline std::vector<Image> images() {
    std::vector<HMODULE> all(1024);
    DWORD bytes = 0;
    if (!EnumProcessModules(GetCurrentProcess(), all.data(), static_cast<DWORD>(all.size() * sizeof(HMODULE)), &bytes)) return {};
    all.resize(std::min(all.size(), bytes / sizeof(HMODULE)));
    std::vector<Image> out;
    for (HMODULE m : all) {
        wchar_t path[4096];
        const DWORD n = GetModuleFileNameW(m, path, 4096);
        std::string p = narrow(std::wstring(path, n));
        std::replace(p.begin(), p.end(), '\\', '/');
        out.push_back({m, p});
    }
    return out;
}

#else

inline void* open(const std::string& what) { return dlopen(what.c_str(), RTLD_NOW | RTLD_LOCAL); }
inline void* loaded(const std::string& what) { return dlopen(what.c_str(), RTLD_NOW | RTLD_LOCAL | RTLD_NOLOAD); }
inline void* holding(const void* address) {
    Dl_info at{}, again{};
    if (address == nullptr || dladdr(address, &at) == 0) return nullptr;
    void* lib = dlopen(at.dli_fname, RTLD_NOW | RTLD_LOCAL | RTLD_NOLOAD);
    // The name must lead back to the same image.
    link_map* map = nullptr;
    if (lib == nullptr || dlinfo(lib, RTLD_DI_LINKMAP, &map) != 0 || dladdr(map->l_ld, &again) == 0 || again.dli_fbase != at.dli_fbase) return nullptr;
    return lib;
}
inline void* symbol(void* lib, const char* name) {
    void* p = dlsym(lib, name);
    link_map* map = nullptr;
    Dl_info of{}, own{};
    // dlsym also looks in the library's dependencies.
    if (p == nullptr || dlinfo(lib, RTLD_DI_LINKMAP, &map) != 0 || dladdr(map->l_ld, &own) == 0) return nullptr;
    return dladdr(p, &of) != 0 && of.dli_fbase == own.dli_fbase ? p : nullptr;
}
inline std::string error() {
    const char* e = dlerror();
    return e != nullptr ? e : "not loaded";
}

inline std::vector<Image> images() {
    std::vector<Image> out;
    dl_iterate_phdr([](dl_phdr_info* info, size_t, void* to) {
        static_cast<std::vector<Image>*>(to)->push_back({reinterpret_cast<const void*>(info->dlpi_addr), info->dlpi_name});
        return 0;
    }, &out);
    return out;
}

#endif

// The loaded images that have a function of this name, whatever their files are called.
inline std::vector<Image> images_with(const char* function) {
    std::vector<Image> out;
    for (const Image& i : images()) {
        if (i.path.empty()) continue;
#if defined(_WIN32)
        if (symbol(const_cast<void*>(i.base), function) != nullptr) out.push_back(i);
#else
        void* lib = loaded(i.path);
        if (lib == nullptr) continue;
        if (symbol(lib, function) != nullptr) out.push_back(i);
        dlclose(lib);
#endif
    }
    return out;
}

} // namespace libs
