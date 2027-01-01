// CHECK, and the engine for the tests that need it.
#pragma once

#include "stonebreak/game.h"

#include <cstdio>
#include <cstdlib>
#include <filesystem>
#include <string>
#include <string_view>

#if defined(_WIN32)
#ifndef NOMINMAX
#define NOMINMAX
#define WIN32_LEAN_AND_MEAN
#define NOGDI  // it has macros with names of ours
#endif
#include <windows.h>
#undef near  // names in the engine's headers
#undef far
#else
#include <dlfcn.h>
#endif

inline int failures = 0;
inline int checks = 0;

#define CHECK(c)                                                           \
    do {                                                                   \
        ++checks;                                                          \
        if (!(c)) {                                                        \
            ++failures;                                                    \
            std::fprintf(stderr, "FAIL %s:%d  %s\n", __FILE__, __LINE__, #c); \
        }                                                                  \
    } while (0)

template <class E, class F>
bool throws(F&& f) {
    try {
        f();
    } catch (const E&) {
        return true;
    }
    return false;
}

inline int report() {
    std::printf("%d checks, %d failed\n", checks, failures);
    return failures == 0 ? 0 : 1;
}

// A text result of the C API.
template <class F>
std::string text(F&& call) {
    char out[512];
    const int32_t n = call(out, static_cast<int32_t>(sizeof out));
    return n == SBG_NONE ? "<none>" : n < 0 ? std::string("<error> ") + sbg_last_error() : std::string(out);
}

// A function of the engine at `path`; the process ends without one.
inline const void* engine_at(const char* path) {
#if defined(_WIN32)
    HMODULE library = LoadLibraryExW(std::filesystem::path(path).make_preferred().c_str(), nullptr, LOAD_WITH_ALTERED_SEARCH_PATH);
    const void* function = library == nullptr ? nullptr : reinterpret_cast<const void*>(GetProcAddress(library, "ck_abi_version"));
#else
    void* library = dlopen(path, RTLD_NOW | RTLD_LOCAL);
    const void* function = library == nullptr ? nullptr : dlsym(library, "ck_abi_version");
#endif
    if (function == nullptr) {
        std::fprintf(stderr, "no engine at %s\n", path);
        std::exit(1);
    }
    return function;
}
