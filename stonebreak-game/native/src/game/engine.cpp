#include "game/engine.hpp"

#include "game/error.hpp"
#include "game/image.hpp"

#include "cenda/kernels.h"

#include <mutex>
#include <string>

// The functions this library uses: result, name, parameters, arguments. The compiler holds each line to the engine's header.
#define ENGINE_FUNCTIONS(F)                                                                                                            \
    F(int32_t, cv_layer_read_cube, (const cv_world* world, int32_t layer, int64_t cx, int64_t cy, int64_t cz, uint16_t* out_values), (world, layer, cx, cy, cz, out_values)) \
    F(int64_t, mfs_advance, (mfs_step* s, int64_t now), (s, now)) \
    F(double, mfs_fraction, (const mfs_step* s), (s)) \
    F(int32_t, mfs_init, (mfs_step* s, int64_t period, int32_t most_ticks), (s, period, most_ticks)) \
    F(int32_t, mfs_ready, (const mfs_step* s), (s)) \
    F(void, mfs_restart, (mfs_step* s, int64_t now), (s, now)) \
    F(int32_t, mfs_take, (mfs_step* s), (s)) \
    F(int32_t, mrp_client_clear, (mrp_client* client), (client)) \
    F(int64_t, mrp_client_unknown_moves, (const mrp_client* client), (client)) \
    F(int32_t, mrp_interp_init, (void* state, const mrp_interp_config* config), (state, config)) \
    F(int32_t, mrp_interp_latest, (const void* state, double out[5]), (state, out)) \
    F(int32_t, mrp_interp_receive, (void* state, double x, double y, double z, float yaw, float pitch, double shown_x, double shown_y, double shown_z, float shown_yaw, int32_t absolute, int64_t now_ns), (state, x, y, z, yaw, pitch, shown_x, shown_y, shown_z, shown_yaw, absolute, now_ns)) \
    F(int32_t, mrp_interp_sample, (void* state, int64_t now_ns, double out[5]), (state, now_ns, out)) \
    F(int32_t, mrp_interp_seed, (void* state, double x, double y, double z, float yaw, float pitch, int64_t now_ns), (state, x, y, z, yaw, pitch, now_ns)) \
    F(int32_t, mrp_interp_size, (void), ()) \
    F(int32_t, mrp_predict_ack, (mrp_predict* predict, int32_t number, const double* state), (predict, number, state)) \
    F(mrp_predict*, mrp_predict_create, (int32_t capacity, int32_t state_axes, int32_t command_axes, double tolerance), (capacity, state_axes, command_axes, tolerance)) \
    F(void, mrp_predict_destroy, (mrp_predict* predict), (predict)) \
    F(int32_t, mrp_predict_push, (mrp_predict* predict, const double* command, const double* state), (predict, command, state)) \
    F(int32_t, mrp_predict_replay, (mrp_predict* predict, double* command, double* state), (predict, command, state)) \
    F(int32_t, mrp_predict_replayed, (mrp_predict* predict, const double* state), (predict, state)) \
    F(int32_t, mrp_predict_reset, (mrp_predict* predict), (predict)) \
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
    F(const char*, mnt_last_error, (void), ())                                                                                         \
    F(int64_t, mnt_open, (const mnt_options* options), (options)) \
    F(void, mnt_close, (int64_t host), (host)) \
    F(int32_t, mnt_listen_tcp, (int64_t host, const char* address, int32_t port), (host, address, port)) \
    F(int32_t, mnt_listen_local, (int64_t host, const char* name), (host, name)) \
    F(int64_t, mnt_connect_tcp, (int64_t host, const char* name, int32_t port, int32_t ms), (host, name, port, ms)) \
    F(int64_t, mnt_connect_local, (int64_t host, const char* name, int32_t tag), (host, name, tag)) \
    F(int32_t, mnt_receive, (int64_t host, int32_t most, mnt_batch * batch), (host, most, batch)) \
    F(void, mnt_release, (int64_t host), (host)) \
    F(int32_t, mnt_waiting, (int64_t host), (host)) \
    F(int32_t, mnt_send, (int64_t host, const int64_t* to, int32_t count, int32_t packet, const uint8_t* body, int32_t length, int32_t flags), (host, to, count, packet, body, length, flags)) \
    F(int32_t, mnt_send_blob, (int64_t host, const int64_t* to, int32_t count, int32_t packet, const uint8_t* body, int32_t length, int32_t blob, int32_t methods, int32_t flags), (host, to, count, packet, body, length, blob, methods, flags)) \
    F(void, mnt_batch_begin, (int64_t host), (host)) \
    F(void, mnt_batch_flush, (int64_t host), (host)) \
    F(void, mnt_batch_end, (int64_t host), (host)) \
    F(int32_t, mnt_state, (int64_t host, int64_t connection), (host, connection)) \
    F(void, mnt_disconnect, (int64_t host, int64_t connection, const char* why), (host, connection, why)) \
    F(int32_t, mnt_set_kick, (int64_t host, int32_t packet, const uint8_t* body, int32_t length), (host, packet, body, length)) \
    F(int32_t, mnt_get_stats, (int64_t host, mnt_stats * out), (host, out)) \
    F(int32_t, mnt_blob_methods, (void), ())                                                                                           \
    F(int64_t, mnt_blob_bound, (int64_t length), (length))                                                                             \
    F(int64_t, mnt_blob_write, (uint8_t * out, int64_t capacity, const uint8_t* raw, int64_t length, int32_t methods),                 \
      (out, capacity, raw, length, methods))                                                                                           \
    F(int32_t, mnt_blob_measure, (const uint8_t* bytes, int64_t length, int64_t most, int64_t* blob_length, int64_t* raw_length),      \
      (bytes, length, most, blob_length, raw_length))                                                                                  \
    F(int32_t, mnt_blob_read, (const uint8_t* bytes, int64_t length, uint8_t* out, int64_t raw_length), (bytes, length, out, raw_length))\
    F(const char*, mrp_last_error, (void), ()) \
    F(mrp_schema*, mrp_schema_create, (void), ()) \
    F(void, mrp_schema_destroy, (mrp_schema* schema), (schema)) \
    F(int32_t, mrp_schema_type, (mrp_schema* schema, int32_t type, const mrp_field* fields, int32_t count), (schema, type, fields, count)) \
    F(mrp_server*, mrp_server_create, (const mrp_schema* schema, const mrp_config* config), (schema, config)) \
    F(void, mrp_server_destroy, (mrp_server* server), (server)) \
    F(int32_t, mrp_server_clear, (mrp_server* server), (server)) \
    F(int32_t, mrp_server_viewer, (mrp_server* server, int32_t viewer, double x, double z, int32_t range), (server, viewer, x, z, range)) \
    F(int32_t, mrp_server_viewer_reset, (mrp_server* server, int32_t viewer), (server, viewer)) \
    F(int32_t, mrp_server_viewer_resend, (mrp_server* server, int32_t viewer), (server, viewer)) \
    F(int32_t, mrp_server_viewer_remove, (mrp_server* server, int32_t viewer), (server, viewer)) \
    F(int32_t, mrp_server_track, (mrp_server* server, const void* states, int32_t bytes), (server, states, bytes)) \
    F(int32_t, mrp_server_tick, (mrp_server* server, const void* states, int32_t bytes), (server, states, bytes)) \
    F(int32_t, mrp_server_untrack, (mrp_server* server, int32_t id), (server, id)) \
    F(int32_t, mrp_server_resend_fields, (mrp_server* server, int32_t viewer, int32_t id, uint32_t fields), (server, viewer, id, fields)) \
    F(int32_t, mrp_server_wanted, (mrp_server* server, int32_t* ids, int32_t capacity), (server, ids, capacity)) \
    F(int32_t, mrp_server_spawn_data, (mrp_server* server, int32_t id, const void* data, int32_t bytes), (server, id, data, bytes)) \
    F(int32_t, mrp_server_emit, (mrp_server* server), (server)) \
    F(int32_t, mrp_server_outgoing, (mrp_server* server, int32_t* viewers, int32_t capacity), (server, viewers, capacity)) \
    F(int32_t, mrp_server_take, (mrp_server* server, int32_t viewer, int32_t droppable, void* out, int32_t capacity), (server, viewer, droppable, out, capacity)) \
    F(int32_t, mrp_server_dropped, (mrp_server* server, int32_t viewer), (server, viewer)) \
    F(mrp_client*, mrp_client_create, (const mrp_schema* schema), (schema)) \
    F(void, mrp_client_destroy, (mrp_client* client), (client)) \
    F(int32_t, mrp_client_ingest, (mrp_client* client, const void* data, int32_t bytes), (client, data, bytes)) \
    F(int32_t, mrp_client_events, (mrp_client* client, int32_t spawns, void* out, int32_t capacity), (client, spawns, out, capacity)) \
    F(int32_t, mrp_client_defer, (mrp_client* client, int32_t id), (client, id)) \
    F(const char*, ce_last_error, (void), ()) \
    F(ce_world*, ce_world_create, (int32_t cell_size), (cell_size)) \
    F(void, ce_world_destroy, (ce_world* world), (world)) \
    F(int32_t, ce_set_origin, (ce_world* world, int64_t ox, int64_t oy, int64_t oz), (world, ox, oy, oz)) \
    F(int32_t, ce_type_define, (ce_world* world, int32_t type_id, const ce_type_desc* desc, const char* model_id), (world, type_id, desc, model_id)) \
    F(ce_handle, ce_spawn, (ce_world* world, int32_t type_id, uint32_t flags, double x, double y, double z, float yaw), (world, type_id, flags, x, y, z, yaw)) \
    F(int32_t, ce_despawn, (ce_world* world, ce_handle handle), (world, handle)) \
    F(int32_t, ce_commit_spawns, (ce_world* world, ce_handle* out, int32_t cap), (world, out, cap)) \
    F(int32_t, ce_commit_despawns, (ce_world* world, ce_handle* out, int32_t cap), (world, out, cap)) \
    F(int32_t, ce_state, (const ce_world* world, ce_handle handle), (world, handle)) \
    F(int32_t, ce_live, (const ce_world* world, ce_handle* out, int32_t cap), (world, out, cap)) \
    F(int32_t, ce_pending, (const ce_world* world, ce_handle* out, int32_t cap), (world, out, cap)) \
    F(int32_t, ce_sync_bodies, (ce_world* world, const ce_body* bodies, int32_t count), (world, bodies, count)) \
    F(int32_t, ce_hit_box, (const ce_body* body, double out[6]), (body, out)) \
    F(int32_t, ce_query_radius, (const ce_world* world, double x, double y, double z, double r, const ce_filter* filter, ce_handle* out, int32_t cap), (world, x, y, z, r, filter, out, cap)) \
    F(ce_handle, ce_query_nearest, (const ce_world* world, double x, double y, double z, double max_r, const ce_filter* filter, double* out_distance), (world, x, y, z, max_r, filter, out_distance)) \
    F(int32_t, ce_query_box, (const ce_world* world, const double box[6], const ce_filter* filter, ce_handle* out, int32_t cap), (world, box, filter, out, cap)) \
    F(int32_t, ce_query_ray, (const ce_world* world, const double origin[3], const double direction[3], float max_t, double margin, const ce_filter* filter, ce_ray_hit* out, int32_t cap), (world, origin, direction, max_t, margin, filter, out, cap)) \
    F(int32_t, ce_query_all, (const ce_world* world, const ce_filter* filter, ce_handle* out, int32_t cap), (world, filter, out, cap)) \
    F(const char*, cp_last_error, (void), ()) \
    F(int32_t, cp_get_origin, (const cp_world* world, int64_t* out), (world, out)) \
    F(int32_t, cp_overlaps, (cp_world* world, const cp_aabb* box, uint32_t mask), (world, box, mask)) \
    F(int32_t, cp_move, (cp_world* world, cp_body* body, float dt), (world, body, dt)) \
    F(int32_t, cp_step, (cp_world* world, cp_body* bodies, int32_t count, float dt, const cp_integrator* params, cp_fluid_sample* out_samples), (world, bodies, count, dt, params, out_samples)) \
    F(float, cp_cell_top, (cp_world* world, int64_t x, int64_t y, int64_t z, double min_x, double min_z, double max_x, double max_z, uint32_t mask), (world, x, y, z, min_x, min_z, max_x, max_z, mask)) \
    F(int32_t, cp_raycast, (cp_world* world, const double origin[3], const double direction[3], double max_distance, uint32_t mask, uint32_t fluid_mask, cp_hit* out), (world, origin, direction, max_distance, mask, fluid_mask, out)) \
    F(int32_t, cp_fluid_measure, (cp_world* world, double x, double feet_y, double z, float height, float half_x, double flow_base_y, float flow_height, uint32_t mask, cp_fluid_sample* out), (world, x, feet_y, z, height, half_x, flow_base_y, flow_height, mask, out)) \
    F(float, cp_buoyancy_vy, (float vy, float submersion, float dt, const cp_integrator* params), (vy, submersion, dt, params)) \
    F(int32_t, cp_nearest_open_cell, (cp_world* world, const int64_t* cells, int32_t count, const double* preference, uint32_t mask), (world, cells, count, preference, mask)) \
    F(int32_t, cp_sweep, (cp_world* world, const double from[3], const double to[3], float hx, float hy, float hz, uint32_t mask, cp_hit* out), (world, from, to, hx, hy, hz, mask, out)) \
    F(const uint8_t*, cc_bytes_data, (const cc_bytes* b), (b)) \
    F(int64_t, cc_bytes_size, (const cc_bytes* b), (b)) \
    F(void, cc_bytes_destroy, (cc_bytes* b), (b)) \
    F(cc_look*, cc_look_create, (void), ()) \
    F(cc_look*, cc_look_read, (const uint8_t* bytes, int64_t size, int32_t* result), (bytes, size, result)) \
    F(void, cc_look_destroy, (cc_look* l), (l)) \
    F(cc_bytes*, cc_look_write_json, (const cc_look* l), (l)) \
    F(cc_bytes*, cc_look_write_binary, (const cc_look* l), (l)) \
    F(int32_t, cc_look_set_character, (cc_look* l, const char* id), (l, id)) \
    F(int32_t, cc_look_count, (const cc_look* l), (l)) \
    F(int32_t, cc_look_get, (const cc_look* l, int32_t index, const char** name, int32_t* type, float* color, int32_t* flag, float* number, const char** text), (l, index, name, type, color, flag, number, text)) \
    F(int32_t, cc_look_set_color, (cc_look* l, const char* name, const float* rgb), (l, name, rgb)) \
    F(int32_t, cc_look_set_bool, (cc_look* l, const char* name, int32_t value), (l, name, value)) \
    F(int32_t, cc_look_set_string, (cc_look* l, const char* name, const char* value), (l, name, value)) \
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
    F(int32_t, mct_variant_get, (const mct_file* file, int32_t index, mct_variant* out), (file, index, out)) \
    F(cr_sockets*, mml_sockets, (const mml_model* model), (model)) \
    F(int32_t, mml_socket_count, (const mml_model* model), (model)) \
    F(int32_t, mml_socket_get, (const mml_model* model, int32_t index, mml_socket* out), (model, index, out)) \
    F(int32_t, cm_clip_notify_count, (const cm_clip* c), (c)) \
    F(int32_t, cm_clip_notify_get, (const cm_clip* c, int32_t index, const char** out_name, float* out_time, float* out_duration, const char** out_payload_json), (c, index, out_name, out_time, out_duration, out_payload_json)) \
    F(int32_t, cr_rig_find, (const cr_rig* rig, const char* id_or_name), (rig, id_or_name)) \
    F(int32_t, cr_rig_find_head, (const cr_rig* rig), (rig)) \
    F(int32_t, cr_rig_rest_world, (const cr_rig* rig, float* out_world, float* out_child_frame), (rig, out_world, out_child_frame)) \
    F(int32_t, cr_rig_pose_locals, (const cr_rig* rig, const float* locals, const cr_joint_extra* extras, int32_t extra_count, const float* base_matrix, float* out_skin, float* out_world, float* out_child), (rig, locals, extras, extra_count, base_matrix, out_skin, out_world, out_child)) \
    F(cr_poses*, cr_poses_create, (const cr_rig* rig, int32_t slot_count), (rig, slot_count)) \
    F(void, cr_poses_destroy, (cr_poses* poses), (poses)) \
    F(int32_t, cr_poses_evaluate, (cr_poses* poses, const cr_pose_op* ops, int32_t op_count, int32_t slot, const cr_joint_extra* extras, int32_t extra_count, const float* base_matrix, float* out_skin, float* out_world, float* out_child), (poses, ops, op_count, slot, extras, extra_count, base_matrix, out_skin, out_world, out_child)) \
    F(cr_inertia*, cr_inertia_create, (const cr_rig* rig), (rig)) \
    F(void, cr_inertia_destroy, (cr_inertia* inertia), (inertia)) \
    F(int32_t, cr_inertia_request, (cr_inertia* inertia, float blend_time), (inertia, blend_time)) \
    F(cr_mask*, cr_mask_create, (const cr_rig* rig, float fill), (rig, fill)) \
    F(void, cr_mask_destroy, (cr_mask* mask), (mask)) \
    F(int32_t, cr_palette_hide, (const cr_rig* rig, const cr_mask* visible, const float* world, float* skin), (rig, visible, world, skin)) \
    F(int32_t, cr_first_person_projection, (const float* view, const float* world_projection, const cr_first_person_desc* desc, float* out_projection, float* out_pull), (view, world_projection, desc, out_projection, out_pull)) \
    F(cr_stabilizer*, cr_stabilizer_create, (const cr_stabilizer_desc* desc), (desc)) \
    F(void, cr_stabilizer_destroy, (cr_stabilizer* s), (s)) \
    F(int32_t, cr_stabilizer_update, (cr_stabilizer* s, const float* point, const float* base, float dt, float* out), (s, point, base, dt, out)) \
    F(void, cr_sockets_destroy, (cr_sockets* set), (set)) \
    F(int32_t, cr_sockets_find, (const cr_sockets* set, const char* name), (set, name)) \
    F(int32_t, cr_sockets_frame, (const cr_sockets* set, int32_t index, const float* skin, int32_t joint_count, const float* pre, const float* root, float* out), (set, index, skin, joint_count, pre, root, out)) \
    F(cr_mounts*, cr_mounts_create, (void), ()) \
    F(void, cr_mounts_destroy, (cr_mounts* mounts), (mounts)) \
    F(int32_t, cr_mounts_set, (cr_mounts* mounts, const char* name, int32_t socket, const float* offset, const float* attach), (mounts, name, socket, offset, attach)) \
    F(int32_t, cr_mounts_clear, (cr_mounts* mounts), (mounts)) \
    F(int32_t, cr_mounts_set_point, (cr_mounts* mounts, int32_t mount, const char* name, const float* local), (mounts, mount, name, local)) \
    F(int32_t, cr_mounts_total_points, (const cr_mounts* mounts), (mounts)) \
    F(int32_t, cr_mounts_point_base, (const cr_mounts* mounts, int32_t mount), (mounts, mount)) \
    F(int32_t, cr_mounts_resolve, (const cr_mounts* mounts, const cr_sockets* sockets, const float* skin, int32_t joint_count, const float* pre, const float* root, float* out_frames, float* out_points, uint8_t* out_valid), (mounts, sockets, skin, joint_count, pre, root, out_frames, out_points, out_valid)) \
    F(const char*, cc_last_error, (void), ()) \
    F(cc_char*, cc_char_read, (const uint8_t* bytes, int64_t length, int32_t* out_result), (bytes, length, out_result)) \
    F(void, cc_char_destroy, (cc_char* c), (c)) \
    F(const char*, cc_char_get_string, (const cc_char* c, int32_t field), (c, field)) \
    F(const char*, cc_char_role_joint, (const cc_char* c, const char* role), (c, role)) \
    F(int32_t, cc_char_metrics_get, (const cc_char* c, cc_metrics* out), (c, out)) \
    F(cc_report*, cc_char_check, (const cc_char* c, const cr_rig* rig), (c, rig)) \
    F(int32_t, cc_char_view_mask, (const cc_char* c, const cr_rig* rig, int32_t view, cr_mask* mask, int32_t* out_missing), (c, rig, view, mask, out_missing)) \
    F(int32_t, cc_char_eyes_point, (const cc_char* c, const cr_rig* rig, const float* skin, const float* world, float* out_point), (c, rig, skin, world, out_point)) \
    F(int32_t, cc_char_sockets_into, (const cc_char* c, cr_sockets* set, int32_t* out_unresolved), (c, set, out_unresolved)) \
    F(int32_t, cc_report_count, (const cc_report* r), (r)) \
    F(int32_t, cc_report_get, (const cc_report* r, int32_t index, int32_t* out_severity, int32_t* out_code, const char** out_subject, const char** out_message), (r, index, out_severity, out_code, out_subject, out_message)) \
    F(void, cc_report_destroy, (cc_report* r), (r)) \
    F(cc_retargeter*, cc_retarget_create, (const cr_rig* source_rig, const cc_char* source, const cr_rig* target_rig, const cc_char* target), (source_rig, source, target_rig, target)) \
    F(void, cc_retarget_destroy, (cc_retargeter* rt), (rt)) \
    F(const char*, cg_last_error, (void), ()) \
    F(cg_graph*, cg_graph_read, (const char* json, int64_t length, int32_t* out_result), (json, length, out_result)) \
    F(void, cg_graph_destroy, (cg_graph* g), (g)) \
    F(int32_t, cg_graph_param_find, (const cg_graph* g, const char* name), (g, name)) \
    F(int32_t, cg_graph_slot_count, (const cg_graph* g), (g)) \
    F(const char*, cg_graph_slot_name, (const cg_graph* g, int32_t index), (g, index)) \
    F(int32_t, cg_graph_slot_find, (const cg_graph* g, const char* name), (g, name)) \
    F(int32_t, cg_graph_node_count, (const cg_graph* g), (g)) \
    F(int32_t, cg_graph_node_find, (const cg_graph* g, const char* id), (g, id)) \
    F(int32_t, cg_graph_montage_slot_find, (const cg_graph* g, const char* name), (g, name)) \
    F(int32_t, cg_graph_target_find, (const cg_graph* g, const char* name), (g, name)) \
    F(int32_t, cg_graph_first_person_layer_count, (const cg_graph* g), (g)) \
    F(cg_instance*, cg_instance_create, (const cg_graph* g, const cr_rig* rig, const cc_char* character, int32_t* out_unresolved), (g, rig, character, out_unresolved)) \
    F(void, cg_instance_destroy, (cg_instance* inst), (inst)) \
    F(int32_t, cg_instance_bind_slot, (cg_instance* inst, int32_t slot, const cm_clip* clip, int32_t* out_dropped), (inst, slot, clip, out_dropped)) \
    F(int32_t, cg_instance_bind_slot_retarget, (cg_instance* inst, int32_t slot, const cm_clip* clip, cc_retargeter* retargeter, int32_t* out_dropped), (inst, slot, clip, retargeter, out_dropped)) \
    F(int32_t, cg_instance_add_montage, (cg_instance* inst, const cm_clip* clip), (inst, clip)) \
    F(int32_t, cg_instance_set_float, (cg_instance* inst, int32_t param, float value), (inst, param, value)) \
    F(int32_t, cg_instance_set_int, (cg_instance* inst, int32_t param, int32_t value), (inst, param, value)) \
    F(int32_t, cg_instance_set_bool, (cg_instance* inst, int32_t param, int32_t value), (inst, param, value)) \
    F(int32_t, cg_instance_set_target, (cg_instance* inst, int32_t target, int32_t kind, const float* pos, const float* rot), (inst, target, kind, pos, rot)) \
    F(int32_t, cg_instance_montage_play, (cg_instance* inst, int32_t slot, int32_t montage, float rate, float blend_in, float blend_out, const char* section), (inst, slot, montage, rate, blend_in, blend_out, section)) \
    F(int32_t, cg_instance_montage_stop, (cg_instance* inst, int32_t slot, float blend_out), (inst, slot, blend_out)) \
    F(int32_t, cg_instance_montage_set_next, (cg_instance* inst, int32_t slot, const char* section, const char* next), (inst, slot, section, next)) \
    F(int32_t, cg_instance_montage_status, (const cg_instance* inst, int32_t slot, cg_montage_status* out), (inst, slot, out)) \
    F(int32_t, cg_instance_evaluate, (cg_instance* inst, float dt, const cr_joint_extra* extras, int32_t extra_count, const float* base_matrix, float* out_skin, float* out_world, float* out_child), (inst, dt, extras, extra_count, base_matrix, out_skin, out_world, out_child)) \
    F(int32_t, cg_instance_compose_view, (const cg_instance* inst, int32_t view, const cr_joint_extra* extras, int32_t extra_count, const float* base_matrix, float* out_skin, float* out_world, float* out_child), (inst, view, extras, extra_count, base_matrix, out_skin, out_world, out_child)) \
    F(int32_t, cg_instance_morph_weights, (const cg_instance* inst, int32_t view, float* out, int32_t capacity), (inst, view, out, capacity)) \
    F(int32_t, cg_instance_notify_count, (const cg_instance* inst), (inst)) \
    F(int32_t, cg_instance_notify_get, (const cg_instance* inst, int32_t index, cg_notify* out, const char** out_name, const char** out_payload_json), (inst, index, out, out_name, out_payload_json)) \
    F(int32_t, cg_instance_debug, (const cg_instance* inst, cg_node_debug* out), (inst, out)) \
    F(int32_t, cg_instance_state, (const cg_instance* inst, int32_t machine_node, int32_t* out_state, int32_t* out_previous, float* out_blend), (inst, machine_node, out_state, out_previous, out_blend)) \
    F(int32_t, cm_clip_unbound, (const cm_clip* c, const cr_rig* rig, const char** out, int32_t capacity), (c, rig, out, capacity)) \
    F(cm_clip*, cm_clip_clone, (const cm_clip* c), (c)) \
    F(int32_t, cr_mask_get, (const cr_mask* mask, float* out_weights), (mask, out_weights)) \
    F(const char*, mbs_last_error, (void), ())                                                                                         \
    F(int32_t, mbs_steps, (const mbs_mesh* mesh, mbs_step* out, int32_t cap), (mesh, out, cap))                                        \
    F(int64_t, cv_cube_revision, (const cv_world* w, int64_t cx, int64_t cy, int64_t cz), (w, cx, cy, cz))                             \
    F(int64_t, cv_cube_encode, (const cv_world* w, int64_t cx, int64_t cy, int64_t cz, uint32_t parts, uint8_t* dst, int64_t cap),     \
      (w, cx, cy, cz, parts, dst, cap))                                                                                                \
    F(int32_t, cv_cube_decode, (cv_world * w, int64_t cx, int64_t cy, int64_t cz, const uint8_t* src, int64_t len),                    \
      (w, cx, cy, cz, src, len))                                                                                                       \
    F(int64_t, cv_column_encode, (const cv_world* w, int64_t cx, int64_t cz, uint8_t* dst, int64_t cap), (w, cx, cz, dst, cap))        \
    F(int32_t, cv_column_decode, (cv_world * w, int64_t cx, int64_t cz, const uint8_t* src, int64_t len), (w, cx, cz, src, len))       \
    F(int64_t, cv_stream_missing, (cv_stream * s, int64_t* out, int64_t cap), (s, out, cap))                                           \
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
    F(int32_t, matm_celestial_at, (const matm_celestial_settings* s, int64_t ticks, matm_celestial_state* out), (s, ticks, out))       \
    F(cv_world*, cv_world_create_with_generator, (const cv_world_desc* desc, const cv_generator* generator), (desc, generator))        \
    F(void, cv_world_destroy, (cv_world * w), (w))                                                                                     \
    F(cv_store*, cv_store_open, (const char* folder), (folder))                                                                        \
    F(int32_t, cv_store_close, (cv_store * s), (s))                                                                                    \
    F(cv_stream*, cv_stream_create, (cv_world * w, const cv_stream_desc* desc), (w, desc))                                             \
    F(int32_t, cv_stream_destroy, (cv_stream * s), (s))                                                                                \
    F(int32_t, cv_stream_set_centers, (cv_stream * s, const cv_center* centers, int32_t count), (s, centers, count))                   \
    F(int32_t, cv_stream_save_all, (cv_stream * s), (s))                                                                               \
    F(void, cv_stream_stats_get, (const cv_stream* s, cv_stream_stats* out), (s, out))                                                 \
    F(cp_world*, cp_world_create, (const cp_world_desc* desc), (desc))                                                                 \
    F(void, cp_world_destroy, (cp_world * w), (w))                                                                                     \
    F(int32_t, cp_box_add, (cp_world * w, const cp_aabb* box, uint32_t category, uint32_t flags, uint64_t user), (w, box, category, flags, user)) \
    F(int32_t, cp_box_set, (cp_world * w, int32_t id, const cp_aabb* box, uint32_t category, uint32_t flags), (w, id, box, category, flags)) \
    F(int32_t, cp_box_remove, (cp_world * w, int32_t id), (w, id))                                                                     \
    F(const char*, cn_last_error, (void), ())                                                                                          \
    F(const char*, cb_last_error, (void), ()) \
    F(cb_scheduler*, cb_scheduler_create, (const cb_behavior_desc* behaviors, int32_t count), (behaviors, count)) \
    F(void, cb_scheduler_destroy, (cb_scheduler* scheduler), (scheduler)) \
    F(int32_t, cb_scheduler_tick, (cb_scheduler* scheduler, cb_host_fn host, void* user, float dt), (scheduler, host, user, dt)) \
    F(int32_t, cb_scheduler_stop_all, (cb_scheduler* scheduler, cb_host_fn host, void* user), (scheduler, host, user)) \
    F(int32_t, cb_scheduler_leader, (const cb_scheduler* scheduler), (scheduler)) \
    F(int32_t, cb_scheduler_is_running, (const cb_scheduler* scheduler, int32_t index), (scheduler, index)) \
    F(int32_t, cb_scheduler_running, (const cb_scheduler* scheduler, int32_t* out, int32_t cap), (scheduler, out, cap)) \
    F(cn_world*, cn_world_create, (const cn_world_desc* desc), (desc)) \
    F(void, cn_world_destroy, (cn_world* world), (world)) \
    F(int32_t, cn_world_set_origin, (cn_world* world, int64_t ox, int64_t oy, int64_t oz), (world, ox, oy, oz)) \
    F(int32_t, cn_world_get_origin, (const cn_world* world, int64_t* out), (world, out)) \
    F(uint32_t, cn_cell, (cn_world* world, int64_t x, int64_t y, int64_t z, float* out_top), (world, x, y, z, out_top)) \
    F(int32_t, cn_world_step, (cn_world* world, int32_t expansion_budget), (world, expansion_budget)) \
    F(void, cn_stats_get, (const cn_world* world, cn_stats* out), (world, out)) \
    F(int64_t, cn_search_ground, (cn_world* world, const cn_ground_query* query), (world, query)) \
    F(int32_t, cn_search_poll, (cn_world* world, int64_t id, cn_search_info* info), (world, id, info)) \
    F(int32_t, cn_search_points, (cn_world* world, int64_t id, double* xyz, int32_t cap), (world, id, xyz, cap)) \
    F(void, cn_search_release, (cn_world* world, int64_t id), (world, id)) \
    F(cn_ground_agent*, cn_ground_agent_create, (const cn_ground_agent_desc* desc, const int64_t* origin, double x, double y, double z), (desc, origin, x, y, z)) \
    F(void, cn_ground_agent_destroy, (cn_ground_agent* agent), (agent)) \
    F(int32_t, cn_ground_agent_set_origin, (cn_ground_agent* agent, int64_t ox, int64_t oy, int64_t oz), (agent, ox, oy, oz)) \
    F(int32_t, cn_ground_agent_move_to, (cn_ground_agent* agent, double x, double y, double z, float goal_radius, float speed, cn_agent_view* view), (agent, x, y, z, goal_radius, speed, view)) \
    F(int32_t, cn_ground_agent_stop, (cn_ground_agent* agent, cn_world* world, cn_apply* out, cn_agent_view* view), (agent, world, out, view)) \
    F(int32_t, cn_ground_agent_tick, (cn_ground_agent* agent, cn_steering* steering, cn_world* world, cp_world* physics, const cn_body* body, float dt, cn_apply* out, cn_agent_view* view), (agent, steering, world, physics, body, dt, out, view)) \
    F(int32_t, cn_ground_agent_path, (const cn_ground_agent* agent, double* xyz, int32_t cap, int32_t* out_complete), (agent, xyz, cap, out_complete)) \
    F(cn_air_agent*, cn_air_agent_create, (const cn_air_agent_desc* desc, const int64_t* origin, double x, double y, double z), (desc, origin, x, y, z)) \
    F(void, cn_air_agent_destroy, (cn_air_agent* agent), (agent)) \
    F(int32_t, cn_air_agent_set_origin, (cn_air_agent* agent, int64_t ox, int64_t oy, int64_t oz), (agent, ox, oy, oz)) \
    F(void, cn_air_agent_set_cruise, (cn_air_agent* agent, double cruise_y), (agent, cruise_y)) \
    F(int32_t, cn_air_agent_move_to, (cn_air_agent* agent, double x, double y, double z, cn_agent_view* view), (agent, x, y, z, view)) \
    F(int32_t, cn_air_agent_stop, (cn_air_agent* agent, cn_world* world, cn_agent_view* view), (agent, world, view)) \
    F(int32_t, cn_air_agent_replan, (cn_air_agent* agent, cn_world* world, cn_agent_view* view), (agent, world, view)) \
    F(int32_t, cn_air_agent_tick, (cn_air_agent* agent, cn_world* world, double x, double y, double z, float dt, cn_agent_view* view), (agent, world, x, y, z, dt, view)) \
    F(int32_t, cn_air_agent_steer_target, (const cn_air_agent* agent, double x, double y, double z, double* out_xyz), (agent, x, y, z, out_xyz)) \
    F(int32_t, cn_air_agent_path, (const cn_air_agent* agent, double* xyz, int32_t cap, int32_t* out_complete), (agent, xyz, cap, out_complete)) \
    F(cn_steering*, cn_steering_create, (const cn_steering_desc* desc), (desc)) \
    F(void, cn_steering_destroy, (cn_steering* steering), (steering)) \
    F(int32_t, cn_steering_tick, (cn_steering* steering, int32_t on_ground, float dt), (steering, on_ground, dt)) \
    F(int32_t, cn_steering_steer, (cn_steering* steering, cp_world* physics, const cn_body* body, float dir_x, float dir_z, float speed_multiplier, float dt, int32_t allow_jump, cn_apply* out), (steering, physics, body, dir_x, dir_z, speed_multiplier, dt, allow_jump, out)) \
    F(int32_t, cn_steering_request_jump, (cn_steering* steering, const cn_body* body, cn_apply* out), (steering, body, out)) \
    F(float, cn_steer_yaw_for, (float dir_x, float dir_z), (dir_x, dir_z)) \
    F(float, cn_steer_turn, (float yaw, float target_yaw, float max_step), (yaw, target_yaw, max_step)) \
    F(float, cn_steer_yaw_error, (float yaw, float target_yaw), (yaw, target_yaw)) \
    F(double, cn_probe_ground_level, (cp_world* physics, double x, double z, double start_y, int32_t scan_up, int32_t scan_down, uint32_t mask), (physics, x, z, start_y, scan_up, scan_down, mask)) \
    F(double, cn_probe_fluid_top, (cp_world* physics, double x, double y, double z, int32_t scan_up, int32_t scan_down, uint32_t fluid_mask), (physics, x, y, z, scan_up, scan_down, fluid_mask)) \
    F(int32_t, cn_probe_clear, (cp_world* physics, double x, double y, double z, float radius, uint32_t mask), (physics, x, y, z, radius, mask)) \
    F(double, cn_probe_column_peak, (cp_world* physics, double x, double z, double from_y, int32_t range, uint32_t mask), (physics, x, z, from_y, range, mask)) \
    F(int32_t, cn_reach_ground, (cn_world* world, const cn_reach_query* query, cn_reach_cell* out, int32_t cap), (world, query, out, cap)) \
    F(int32_t, cn_flood, (cp_world * w, const cn_flood_query* query, cn_flood_cell* out, int32_t cap), (w, query, out, cap))

// The versions the functions above are declared for.
#define ENGINE_VERSIONS(V)                    \
    V(ck_abi_version, CK_ABI_VERSION)         \
    V(mas_abi_version, MAS_ABI_VERSION)       \
    V(mnt_abi_version, MNT_ABI_VERSION)       \
    V(mrp_abi_version, MRP_ABI_VERSION)       \
    V(mfs_abi_version, MFS_ABI_VERSION)       \
    V(mct_abi_version, MCT_ABI_VERSION)       \
    V(co_abi_version, CO_ABI_VERSION)         \
    V(cm_abi_version, CM_ABI_VERSION)         \
    V(cr_abi_version, CR_ABI_VERSION)         \
    V(mml_abi_version, MML_ABI_VERSION)       \
    V(cc_abi_version, CC_ABI_VERSION)         \
    V(cg_abi_version, CG_ABI_VERSION)         \
    V(mbs_abi_version, MBS_ABI_VERSION)       \
    V(cv_abi_version, CV_ABI_VERSION)         \
    V(cp_abi_version, CP_ABI_VERSION)         \
    V(ce_abi_version, CE_ABI_VERSION)         \
    V(cn_abi_version, CN_ABI_VERSION)         \
    V(cb_abi_version, CB_ABI_VERSION)         \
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
