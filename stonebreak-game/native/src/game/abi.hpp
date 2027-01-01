// What every function behind a header does: exceptions stop here, and texts go to the caller's memory.
#pragma once

#include "game/error.hpp"
#include "stonebreak/game.h"

#include <algorithm>
#include <cstring>
#include <exception>
#include <optional>
#include <string>
#include <string_view>
#include <type_traits>
#include <utility>

struct sbg_bytes {
    std::string bytes;
};

namespace stonebreak::abi {

void set_error(const char* text) noexcept;

// Runs `body`; what it throws becomes the thread's last error, and the answer `failed`.
template <class Body, class Failed>
auto guard(Failed failed, const Body& body) noexcept -> decltype(body()) {
    try {
        return body();
    } catch (const std::exception& e) {
        set_error(e.what());
    } catch (...) {
        set_error("unknown error");
    }
    return static_cast<decltype(body())>(failed);
}

template <class T>
T& need(T* p, const char* what) {
    if (p == nullptr) throw Error(std::string("no ") + what);
    return *p;
}

inline std::string_view view(const char* s) { return s == nullptr ? std::string_view() : std::string_view(s); }
inline std::optional<std::string_view> maybe(const char* s) { return s == nullptr ? std::nullopt : std::optional(std::string_view(s)); }

inline int32_t give(std::string_view text, char* out, int32_t cap) {
    if (out != nullptr && cap > 0) {
        const size_t n = std::min(text.size(), static_cast<size_t>(cap) - 1);
        std::memcpy(out, text.data(), n);
        out[n] = '\0';
    }
    return static_cast<int32_t>(text.size());
}

inline int32_t give(const std::optional<std::string>& text, char* out, int32_t cap) { return text ? give(std::string_view(*text), out, cap) : SBG_NONE; }

}  // namespace stonebreak::abi
