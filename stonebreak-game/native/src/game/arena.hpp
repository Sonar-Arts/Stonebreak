// Memory for data that is made once and then only read: the plain structs of the headers, their arrays and texts. It all goes at once.
#pragma once

#include <cstring>
#include <memory_resource>
#include <new>
#include <string_view>
#include <type_traits>
#include <vector>

namespace stonebreak {

class Arena {
public:
    const char* text(std::string_view s) {
        char* to = static_cast<char*>(memory_.allocate(s.size() + 1, 1));
        if (!s.empty()) std::memcpy(to, s.data(), s.size());
        to[s.size()] = '\0';
        return to;
    }

    // NULL for an empty one.
    template <class T>
    const T* array(const std::vector<T>& from) {
        static_assert(std::is_trivially_copyable_v<T>);
        if (from.empty()) return nullptr;
        void* to = memory_.allocate(from.size() * sizeof(T), alignof(T));
        std::memcpy(to, from.data(), from.size() * sizeof(T));
        return static_cast<const T*>(to);
    }

    template <class T>
    const T* one(const T& from) {
        static_assert(std::is_trivially_copyable_v<T>);
        return new (memory_.allocate(sizeof(T), alignof(T))) T(from);
    }

private:
    std::pmr::monotonic_buffer_resource memory_;
};

}  // namespace stonebreak
