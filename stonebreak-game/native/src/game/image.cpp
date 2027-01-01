#include "game/image.hpp"

#if defined(_WIN32)
#ifndef NOMINMAX
#define NOMINMAX
#endif
#include <windows.h>
#else
#include <dlfcn.h>
#include <link.h>
#endif

namespace stonebreak::image {

#if defined(_WIN32)

void* holding(const void* address) {
    HMODULE m = nullptr;
    return GetModuleHandleExW(GET_MODULE_HANDLE_EX_FLAG_FROM_ADDRESS, static_cast<LPCWSTR>(address), &m) ? m : nullptr;
}
void* symbol(void* library, const char* name) { return reinterpret_cast<void*>(GetProcAddress(static_cast<HMODULE>(library), name)); }

#else

#if defined(__APPLE__)
void* holding(const void* address) {
    Dl_info at{};
    return address == nullptr || dladdr(address, &at) == 0 ? nullptr : dlopen(at.dli_fname, RTLD_NOW | RTLD_LOCAL | RTLD_NOLOAD);
}
void* symbol(void* library, const char* name) { return dlsym(library, name); }
#else
static const void* base_of(void* library) {
    link_map* map = nullptr;
    Dl_info at{};
    return dlinfo(library, RTLD_DI_LINKMAP, &map) == 0 && dladdr(map->l_ld, &at) != 0 ? at.dli_fbase : nullptr;
}
void* holding(const void* address) {
    Dl_info at{};
    if (address == nullptr || dladdr(address, &at) == 0) return nullptr;
    void* library = dlopen(at.dli_fname, RTLD_NOW | RTLD_LOCAL | RTLD_NOLOAD);
    // The name must lead back to the same image.
    return library != nullptr && base_of(library) == at.dli_fbase ? library : nullptr;
}
void* symbol(void* library, const char* name) {
    void* p = dlsym(library, name);
    Dl_info at{};
    // dlsym also looks in what the library depends on.
    return p != nullptr && dladdr(p, &at) != 0 && at.dli_fbase == base_of(library) ? p : nullptr;
}
#endif

#endif

}  // namespace stonebreak::image
