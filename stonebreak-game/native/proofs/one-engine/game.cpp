// Stands for libstonebreak: a C++ library that Java loads and that calls the engine itself. OneEngine.java drives it.
// Built twice: `game` finds the engine at run time (sbp_bind), `game_linked` names it as a dependency (PROOF_LINKED).
#include "../shared/libraries.hpp"

#include <cenda/entity.h>
#include <cenda/kernels.h>
#include <cenda/render.h>

#include <cstring>
#include <string>

#if defined(_WIN32)
#define SBP extern "C" __declspec(dllexport)
#else
#define SBP extern "C" __attribute__((visibility("default")))
#endif

#define ENGINE_FUNCTIONS(X) \
    X(ck_abi_version) X(ce_abi_version) X(ce_last_error) X(ce_type_define) X(ce_spawn) X(ce_commit_spawns) X(ce_count) X(ce_body_get) \
    X(ce_despawn) X(cx_gl_load) X(cx_gl_loaded)

#if defined(PROOF_LINKED) && defined(_WIN32)
#define X(name) extern "C" void* __imp_##name; // the real address; &name would be a jump in this library
ENGINE_FUNCTIONS(X)
#undef X
#endif

namespace {

struct Engine {
#define X(name) decltype(&::name) name = nullptr;
    ENGINE_FUNCTIONS(X)
#undef X
} engine;
std::string error;

int fail(std::string why) {
    error = std::move(why);
    return -1;
}

void stub() {}
void get_integerv(unsigned, int* out) { *out = 0; }
cx_gl_proc gl_function(const char* name) {
    return std::strcmp(name, "glGetIntegerv") == 0 ? reinterpret_cast<cx_gl_proc>(&get_integerv) : &stub;
}

} // namespace

enum Way { ADDRESS = 0, LOADED = 1, OPEN = 2, LINKED = 3 };

SBP const char* sbp_error() { return error.c_str(); }

// ADDRESS: `what` is any function of the engine. LOADED: a path or name, which must be loaded already. OPEN: a path or name.
SBP int sbp_bind(int way, const void* what) {
#if defined(PROOF_LINKED)
    if (way != LINKED) return fail("this library is linked against the engine");
#if defined(_WIN32)
#define X(name) engine.name = reinterpret_cast<decltype(engine.name)>(__imp_##name);
#else
#define X(name) engine.name = &::name;
#endif
    ENGINE_FUNCTIONS(X)
#undef X
#else
    void* lib = nullptr;
    if (way == ADDRESS) lib = libs::holding(what);
    if (way == LOADED) lib = libs::loaded(static_cast<const char*>(what));
    if (way == OPEN) lib = libs::open(static_cast<const char*>(what));
    if (lib == nullptr) return fail("no engine there: " + libs::error());
    Engine found;
#define X(name)                                                                                   \
    found.name = reinterpret_cast<decltype(found.name)>(libs::symbol(lib, #name));                \
    if (found.name == nullptr) return fail("that library is not the engine: it has no " #name);
    ENGINE_FUNCTIONS(X)
#undef X
    engine = found;
#endif
    if (engine.ck_abi_version() != CK_ABI_VERSION || engine.ce_abi_version() != CE_ABI_VERSION) return fail("another engine ABI");
    return 0;
}

SBP const void* sbp_engine_address() { return reinterpret_cast<const void*>(engine.ck_abi_version); }

SBP int sbp_images(char* out, int cap) {
    std::string text;
    const auto all = libs::images_with("ck_abi_version");
    for (const auto& i : all) text += i.path + "\n";
    text.resize(std::min(text.size(), static_cast<size_t>(cap) - 1));
    std::memcpy(out, text.c_str(), text.size() + 1);
    return static_cast<int>(all.size());
}

SBP uint64_t sbp_spawn(ce_world* w, int type, double x) { return engine.ce_spawn(w, type, 0, x, 0, 0, 0); }
SBP int sbp_commit(ce_world* w) {
    ce_handle to[16];
    return engine.ce_commit_spawns(w, to, 16);
}
SBP int sbp_count(ce_world* w) { return engine.ce_count(w, CE_COUNT_LIVE); }
SBP double sbp_x(ce_world* w, uint64_t entity) {
    ce_body b{};
    return engine.ce_body_get(w, entity, &b) == 1 ? b.x : -1;
}

SBP int sbp_fail() { return engine.ce_despawn(nullptr, 1); }
SBP const char* sbp_last_engine_error() { return engine.ce_last_error(); }

// The engine's table of GL functions is one per process. The stubs do nothing; nobody draws here.
SBP int sbp_load_gl() { return engine.cx_gl_load(&gl_function); }
SBP int sbp_gl_loaded() { return engine.cx_gl_loaded(); }
