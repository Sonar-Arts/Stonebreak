#include "game/engine.hpp"

#include "game/error.hpp"
#include "game/image.hpp"

#include "cenda/kernels.h"

#include <mutex>
#include <string>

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
    F(int32_t, mbs_steps, (const mbs_mesh* mesh, mbs_step* out, int32_t cap), (mesh, out, cap))                                        \
    F(int32_t, cv_cube_exists, (const cv_world* w, int64_t cx, int64_t cy, int64_t cz), (w, cx, cy, cz))                               \
    F(int32_t, cv_cube_create, (cv_world * w, int64_t cx, int64_t cy, int64_t cz, uint16_t fill), (w, cx, cy, cz, fill))               \
    F(int32_t, cv_cube_read_ids, (const cv_world* w, int64_t cx, int64_t cy, int64_t cz, uint16_t* out), (w, cx, cy, cz, out))         \
    F(int32_t, cv_cube_uniform, (const cv_world* w, int64_t cx, int64_t cy, int64_t cz, uint16_t* out), (w, cx, cy, cz, out))          \
    F(int32_t, cv_get, (const cv_world* w, int64_t x, int64_t y, int64_t z), (w, x, y, z))                                             \
    F(int32_t, cv_set, (cv_world * w, int64_t x, int64_t y, int64_t z, uint16_t id), (w, x, y, z, id))                                 \
    F(int32_t, cv_layer_get, (const cv_world* w, int32_t layer, int64_t x, int64_t y, int64_t z), (w, layer, x, y, z))                 \
    F(int32_t, cv_layer_set, (cv_world * w, int32_t layer, int64_t x, int64_t y, int64_t z, uint16_t value),                           \
      (w, layer, x, y, z, value))                                                                                                      \
    F(int64_t, cv_layer_scan, (const cv_world* w, int32_t layer, int64_t cx, int64_t cy, int64_t cz, uint16_t* index, uint16_t* value, \
                               int64_t cap), (w, layer, cx, cy, cz, index, value, cap))                                                \
    F(int32_t, cv_cube_set_blob, (cv_world * w, int64_t cx, int64_t cy, int64_t cz, const uint8_t* src, int64_t len),                  \
      (w, cx, cy, cz, src, len))                                                                                                       \
    F(int64_t, cv_cube_get_blob, (const cv_world* w, int64_t cx, int64_t cy, int64_t cz, uint8_t* dst, int64_t cap),                   \
      (w, cx, cy, cz, dst, cap))                                                                                                       \
    F(int32_t, cv_top_range, (cv_world * w, int64_t cx, int64_t cz, int64_t* least, int64_t* most, int64_t* sky),                      \
      (w, cx, cz, least, most, sky))                                                                                                   \
    F(int32_t, cv_stream_tick, (cv_stream * s, const cv_budget* budget, const cv_event** events), (s, budget, events))                 \
    F(void, cp_invalidate_cell, (cp_world * w, int64_t x, int64_t y, int64_t z), (w, x, y, z))                                         \
    F(void, cp_invalidate_box, (cp_world * w, int64_t x0, int64_t y0, int64_t z0, int64_t x1, int64_t y1, int64_t z1),                 \
      (w, x0, y0, z0, x1, y1, z1))                                                                                                     \
    F(const char*, cv_last_error, (void), ())                                                                                          \
    F(int32_t, cv_layer_define, (cv_world * w, int32_t layer, uint32_t flags), (w, layer, flags))                                      \
    F(int32_t, cv_block_table_set, (cv_world * w, const uint16_t* flags, int32_t count), (w, flags, count))                            \
    F(int32_t, cv_fluid_set, (cv_world * w, const cv_fluid_desc* desc), (w, desc))                                                     \
    F(int32_t, cv_face_rule_add, (cv_world * w, uint16_t block, int32_t layer, uint16_t value, uint8_t faces, uint32_t kind,           \
                                  const uint16_t* beside, int32_t count), (w, block, layer, value, faces, kind, beside, count))        \
    F(int32_t, cv_face_rules_clear, (cv_world * w, int32_t block), (w, block))                                                         \
    F(int64_t, cv_read_box, (const cv_world* w, int64_t x0, int64_t y0, int64_t z0, int32_t sx, int32_t sy, int32_t sz, uint16_t* out, \
                             uint16_t missing), (w, x0, y0, z0, sx, sy, sz, out, missing))                                             \
    F(int32_t, cp_shape_define, (cp_world * w, int32_t id, const cp_box* boxes, int32_t count, uint32_t category, uint32_t flags),     \
      (w, id, boxes, count, category, flags))                                                                                          \
    F(int32_t, cp_fluid_define, (cp_world * w, int32_t id, const cp_fluid* fluid), (w, id, fluid))                                     \
    F(int32_t, cv_surface_y, (cv_world * w, int64_t x, int64_t z, int64_t* y), (w, x, z, y))                                           \
    F(int32_t, cv_top_y, (cv_world * w, int64_t x, int64_t z, int64_t* y), (w, x, z, y))                                               \
    F(const char*, matm_last_error, (void), ())                                                                                        \
    F(int32_t, matm_clock_init, (matm_clock * c, const matm_celestial_settings* s, int64_t ticks), (c, s, ticks))                      \
    F(int64_t, matm_clock_total, (const matm_clock* c), (c))                                                                           \
    F(int32_t, matm_clock_advance, (matm_clock * c, const matm_celestial_settings* s, float seconds), (c, s, seconds))                 \
    F(int32_t, matm_clock_set, (matm_clock * c, const matm_celestial_settings* s, int64_t ticks), (c, s, ticks))                       \
    F(int32_t, matm_clock_set_time_of_day, (matm_clock * c, const matm_celestial_settings* s, int64_t tick), (c, s, tick))             \
    F(int32_t, matm_clock_set_speed, (matm_clock * c, const matm_celestial_settings* s, float speed), (c, s, speed))                   \
    F(int32_t, matm_clock_nudge, (matm_clock * c, const matm_celestial_settings* s, int64_t ticks, int64_t snap, float part),          \
      (c, s, ticks, snap, part))                                                                                                       \
    F(int32_t, matm_track_eval, (const matm_track* t, float x, float* out), (t, x, out))                                               \
    F(const char*, cn_last_error, (void), ())                                                                                          \
    F(int32_t, cn_flood, (cp_world * w, const cn_flood_query* query, cn_flood_cell* out, int32_t cap), (w, query, out, cap))

// The versions the functions above are declared for.
#define ENGINE_VERSIONS(V)                    \
    V(ck_abi_version, CK_ABI_VERSION)         \
    V(mas_abi_version, MAS_ABI_VERSION)       \
    V(mct_abi_version, MCT_ABI_VERSION)       \
    V(co_abi_version, CO_ABI_VERSION)         \
    V(cm_abi_version, CM_ABI_VERSION)         \
    V(cr_abi_version, CR_ABI_VERSION)         \
    V(mml_abi_version, MML_ABI_VERSION)       \
    V(mbs_abi_version, MBS_ABI_VERSION)       \
    V(cv_abi_version, CV_ABI_VERSION)         \
    V(cp_abi_version, CP_ABI_VERSION)         \
    V(cn_abi_version, CN_ABI_VERSION)         \
    V(matm_abi_version, MATM_ABI_VERSION)

namespace {

struct Table {
#define F(result, name, parameters, arguments) decltype(&::name) name = nullptr;
    ENGINE_FUNCTIONS(F)
#undef F
};

Table table;
const void* bound_to = nullptr;
std::mutex mutex;

}  // namespace

namespace stonebreak::engine {

void bind(const void* function) {
    const std::lock_guard lock(mutex);
    void* library = image::holding(function);
    if (library == nullptr) throw Error("the engine: that address is in no library");
    if (bound_to == library) return;
    if (bound_to != nullptr) throw Error("the engine: another copy of it is in use already");
    const auto find = [&](const char* name) {
        void* p = image::symbol(library, name);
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
    bound_to = library;
}

bool bound() {
    const std::lock_guard lock(mutex);
    return bound_to != nullptr;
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
