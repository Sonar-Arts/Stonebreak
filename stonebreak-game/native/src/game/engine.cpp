#include "game/engine.hpp"

#include "game/error.hpp"

#include "cenda/kernels.h"

#include <mutex>
#include <string>

#if defined(_WIN32)
#ifndef NOMINMAX
#define NOMINMAX
#endif
#include <windows.h>
#else
#include <dlfcn.h>
#include <link.h>
#endif

// The functions this library uses: result, name, parameters, arguments. The compiler holds each line to the engine's header.
#define ENGINE_FUNCTIONS(F)                                                                                                            \
    F(const char*, mas_last_error, (void), ())                                                                                         \
    F(mas_registry*, mas_create, (void), ())                                                                                           \
    F(void, mas_shutdown, (mas_registry * r), (r))                                                                                     \
    F(void, mas_destroy, (mas_registry * r), (r))                                                                                      \
    F(int32_t, mas_type_add, (mas_registry * r, const char* name, int32_t flags), (r, name, flags))                                    \
    F(int64_t, mas_acquire, (mas_registry * r, int32_t type, const char* id), (r, type, id))                                           \
    F(int32_t, mas_release, (mas_registry * r, int64_t asset), (r, asset))                                                             \
    F(int32_t, mas_id, (mas_registry * r, int64_t asset, char* out, int32_t cap), (r, asset, out, cap))                                \
    F(int32_t, mas_state, (mas_registry * r, int64_t asset), (r, asset))                                                               \
    F(int32_t, mas_wait, (mas_registry * r, int64_t asset, int32_t ms), (r, asset, ms))                                                \
    F(int32_t, mas_error, (mas_registry * r, int64_t asset, char* out, int32_t cap), (r, asset, out, cap))                             \
    F(int32_t, mas_job_next, (mas_registry * r, int32_t ms, mas_job* out), (r, ms, out))                                               \
    F(int32_t, mas_claim, (mas_registry * r, int64_t asset, mas_job* out), (r, asset, out))                                            \
    F(int32_t, mas_job_file, (mas_registry * r, int64_t job, const char* path), (r, job, path))                                        \
    F(int32_t, mas_job_list, (mas_registry * r, int64_t job, const char* folder, const char* suffix), (r, job, folder, suffix))         \
    F(int64_t, mas_job_depend, (mas_registry * r, int64_t job, int32_t type, const char* id), (r, job, type, id))                      \
    F(int32_t, mas_job_resolve, (mas_registry * r, int64_t job, int64_t asset, mas_job* out), (r, job, asset, out))                    \
    F(int32_t, mas_job_end, (mas_registry * r, int64_t job, const char* error), (r, job, error))                                       \
    F(int32_t, mas_next_event, (mas_registry * r, mas_event * out), (r, out))                                                          \
    F(int32_t, mas_finish_end, (mas_registry * r, int64_t asset, const char* error), (r, asset, error))                                \
    F(int32_t, mas_watch, (mas_registry * r, const char* folder, const char* prefix, int32_t ms), (r, folder, prefix, ms))             \
    F(int32_t, mas_changed, (mas_registry * r, const char* path, int32_t what), (r, path, what))                                       \
    F(int32_t, mas_reload, (mas_registry * r, int64_t asset), (r, asset))                                                              \
    F(int32_t, mas_get_stats, (mas_registry * r, mas_stats * out), (r, out))                                                           \
    F(const char*, mct_last_error, (void), ())                                                                                         \
    F(mct_format*, mct_format_read, (const char* json), (json))                                                                        \
    F(void, mct_format_destroy, (mct_format * f), (f))                                                                                 \
    F(mct_file*, mct_open, (const mct_format* f, const uint8_t* bytes, int64_t size, const char* name, uint32_t flags),                \
      (f, bytes, size, name, flags))                                                                                                   \
    F(void, mct_close, (mct_file * f), (f))                                                                                            \
    F(int32_t, mct_get, (const mct_file* f, mct_info* out), (f, out))                                                                  \
    F(int32_t, mct_state_get, (const mct_file* f, int32_t index, mct_state* out), (f, index, out))                                     \
    F(const char*, mct_json, (const mct_file* f, const char* pointer), (f, pointer))                                                   \
    F(const char*, co_last_error, (void), ())                                                                                          \
    F(co_doc*, co_doc_read, (const uint8_t* bytes, int64_t size, int32_t* result), (bytes, size, result))                              \
    F(void, co_doc_destroy, (co_doc * d), (d))                                                                                         \
    F(int64_t, co_doc_mesh_array, (const co_doc* d, int32_t which, const void** out), (d, which, out))                                 \
    F(int32_t, co_doc_materials_get, (const co_doc* d, co_material* out, int32_t cap), (d, out, cap))                                  \
    F(const char*, mml_last_error, (void), ())                                                                                         \
    F(mml_model*, mml_read, (const uint8_t* omo, int64_t size, uint32_t flags), (omo, size, flags))                                    \
    F(void, mml_destroy, (mml_model * m), (m))                                                                                         \
    F(int32_t, mml_mesh_get, (const mml_model* m, mml_mesh* out), (m, out))                                                            \
    F(int32_t, mml_posed_box, (const mml_model* m, const float* joints, int32_t count, float low[3], float high[3]),                   \
      (m, joints, count, low, high))                                                                                                   \
    F(const cr_rig*, mml_rig, (const mml_model* m), (m))                                                                               \
    F(const char*, cm_last_error, (void), ())                                                                                          \
    F(cm_clip*, cm_clip_read, (const uint8_t* bytes, int64_t size, int32_t* result), (bytes, size, result))                            \
    F(void, cm_clip_destroy, (cm_clip * c), (c))                                                                                       \
    F(int32_t, cm_clip_header_get, (const cm_clip* c, cm_header* out), (c, out))                                                       \
    F(cr_clip*, cm_clip_to_rig, (const cm_clip* c, int32_t loop), (c, loop))                                                           \
    F(const char*, cr_last_error, (void), ())                                                                                          \
    F(void, cr_clip_destroy, (cr_clip * c), (c))                                                                                       \
    F(int32_t, cr_rig_joint_count, (const cr_rig* rig), (rig))                                                                         \
    F(int32_t, cr_rig_pose, (const cr_rig* rig, const cr_clip* clip, float time, const cr_layer* overlays, int32_t overlay_count,      \
                             const cr_joint_extra* extras, int32_t extra_count, const float* base, float* skin, float* world, float* child), \
      (rig, clip, time, overlays, overlay_count, extras, extra_count, base, skin, world, child))                                       \
    F(const char*, mbs_last_error, (void), ())                                                                                         \
    F(int32_t, mbs_steps, (const mbs_mesh* mesh, mbs_step* out, int32_t cap), (mesh, out, cap))

// The versions the functions above are declared for.
#define ENGINE_VERSIONS(V)                    \
    V(ck_abi_version, CK_ABI_VERSION)         \
    V(mas_abi_version, MAS_ABI_VERSION)       \
    V(mct_abi_version, MCT_ABI_VERSION)       \
    V(co_abi_version, CO_ABI_VERSION)         \
    V(cm_abi_version, CM_ABI_VERSION)         \
    V(cr_abi_version, CR_ABI_VERSION)         \
    V(mml_abi_version, MML_ABI_VERSION)       \
    V(mbs_abi_version, MBS_ABI_VERSION)

namespace {

struct Table {
#define F(result, name, parameters, arguments) decltype(&::name) name = nullptr;
    ENGINE_FUNCTIONS(F)
#undef F
};

Table table;
const void* image = nullptr;
std::mutex mutex;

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
const void* base_of(void* library) {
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

}  // namespace

namespace stonebreak::engine {

void bind(const void* function) {
    const std::lock_guard lock(mutex);
    void* library = holding(function);
    if (library == nullptr) throw Error("the engine: that address is in no library");
    if (image == library) return;
    if (image != nullptr) throw Error("the engine: another copy of it is in use already");
    const auto find = [&](const char* name) {
        void* p = symbol(library, name);
        if (p == nullptr) throw Error(std::string("the engine: the library of that address has no ") + name);
        return p;
    };
#define V(name, expected)                                                                                                         \
    if (const int32_t have = reinterpret_cast<int32_t (*)()>(find(#name))(); have != (expected)) {                                \
        throw Error("the engine: " #name " is " + std::to_string(have) + ", this library was built for " + std::to_string(expected)); \
    }
    ENGINE_VERSIONS(V)
#undef V
    Table found;
#define F(result, name, parameters, arguments) found.name = reinterpret_cast<decltype(found.name)>(find(#name));
    ENGINE_FUNCTIONS(F)
#undef F
    table = found;
    image = library;
}

bool bound() {
    const std::lock_guard lock(mutex);
    return image != nullptr;
}

}  // namespace stonebreak::engine

#if defined(_WIN32)
#define OURS
#else
#define OURS __attribute__((visibility("hidden")))
#endif
#define F(result, name, parameters, arguments) \
    extern "C" OURS result name parameters { return table.name arguments; }
ENGINE_FUNCTIONS(F)
#undef F
