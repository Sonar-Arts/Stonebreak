// stonebreak/figures.h: bodies, and a body through its owner's eyes
#include "game/figures/behaviours.hpp"
#include "game/figures/gestures.hpp"
#include "game/figures/handles.hpp"
#include "game/figures/turning.hpp"

#include <algorithm>
#include <cstring>

using namespace stonebreak;

namespace {

sbg_body& need_body(const sbg_body* b) { return const_cast<sbg_body&>(abi::need(b, "body")); }

template <class T>
T& open(const std::unique_ptr<T>& body) {
    if (!body) throw Error("the body is closed, or of another kind");
    return *body;
}

Mat4 matrix(const sbg_matrix* m) {
    const sbg_matrix& given = abi::need(m, "matrix");
    return given.known < 0 ? Mat4::of(given.at) : Mat4::of(given.at, given.known);
}

void need_room(const float* skin, const float* world) {
    if (skin == nullptr || world == nullptr) throw Error("no room for the pose");
}

}  // namespace

const char* sbg_mob_clip(int32_t type, int32_t behaviour) { return behaviours::clip(type, behaviour); }
int32_t sbg_mob_behaviour(int32_t type, const char* clip) { return clip == nullptr ? static_cast<int32_t>(SBG_MOB_IDLE) : behaviours::of_clip(type, clip); }

void sbg_body_close(sbg_body* body) {
    if (body != nullptr) *body = {};
}
void sbg_body_destroy(sbg_body* body) { delete body; }

const sbg_mob_graph* sbg_mob_graph_make(sbg_content* content, const sbg_figure* figure, int32_t type, const sbg_mob_ride* ride) {
    return abi::guard(nullptr, [&]() -> const sbg_mob_graph* {
        return new sbg_mob_graph{abi::figures_of(content).mob_graph(abi::shared(figure), type, abi::need(ride, "ride"))};
    });
}
void sbg_mob_graph_drop(const sbg_mob_graph* graph) { delete graph; }
int32_t sbg_mob_graph_get(const sbg_mob_graph* graph, sbg_mob_graph_view* out) {
    return abi::done([&] {
        const MobGraph& g = *abi::need(graph, "graph").graph;
        int32_t montages = 0;
        for (size_t b = 0; b < g.montages().size(); b++) montages |= g.montages()[b] ? 1 << b : 0;
        abi::need(out, "room") = {g.walk_point, g.run_point, g.walk_natural, g.run_natural, montages};
    });
}
sbg_body* sbg_mob_body_create(const sbg_mob_graph* graph) {
    return abi::guard(nullptr, [&]() -> sbg_body* {
        auto body = std::make_unique<sbg_body>();
        body->mob = std::make_unique<MobBody>(abi::need(graph, "graph").graph);
        return body.release();
    });
}
int32_t sbg_mob_body_update(sbg_body* body, const sbg_mob_step* step, float* skin, float* world) {
    return abi::done([&] {
        need_room(skin, world);
        open(need_body(body).mob).update(abi::need(step, "step"), skin, world);
    });
}
int32_t sbg_mob_body_gait(const sbg_body* body, float out[2]) {
    return abi::done([&] {
        const MobBody& b = open(need_body(body).mob);
        out[0] = b.speed_param();
        out[1] = b.gait_rate();
    });
}

sbg_body* sbg_clip_body_create(const sbg_figure* figure, const char* look, float fade_seconds) {
    return abi::guard(nullptr, [&]() -> sbg_body* {
        auto body = std::make_unique<sbg_body>();
        body->clips = std::make_unique<ClipBody>(abi::shared(figure), abi::view(look), fade_seconds);
        return body.release();
    });
}
int32_t sbg_clip_body_update(sbg_body* body, float seconds, const char* state, float clip_time, float* skin, float* world) {
    return abi::done([&] {
        need_room(skin, world);
        open(need_body(body).clips).update(seconds, abi::maybe(state), clip_time, skin, world);
    });
}

const sbg_gesture* sbg_gesture_get(int32_t gesture) { return gestures::get(gesture); }
int32_t sbg_gesture_hold_of(int32_t cone) { return gestures::hold_of(cone); }
void sbg_pose_of_state(int32_t state, float speed, int32_t seated, float head_yaw, float head_pitch, sbg_pose_inputs* out) {
    if (out != nullptr) turning::from_state(state, speed, seated != 0, head_yaw, head_pitch, *out);
}

const sbg_player_graph* sbg_player_graph_of(sbg_content* content) {
    return abi::guard(nullptr, [&]() -> const sbg_player_graph* { return new sbg_player_graph{abi::figures_of(content).player_graph()}; });
}
void sbg_player_graph_drop(const sbg_player_graph* graph) { delete graph; }
int32_t sbg_player_graph_has(const sbg_player_graph* graph) {
    return abi::guard(SBG_ERROR, [&] {
        const PlayerGraph& g = *abi::need(graph, "graph").graph;
        return (g.footsteps() ? SBG_PLAYER_CLIPS_STEP : 0) | (g.first_person() ? SBG_PLAYER_FIRST_PERSON : 0);
    });
}
sbg_body* sbg_player_body_create(const sbg_player_graph* graph, int32_t bare) {
    return abi::guard(nullptr, [&]() -> sbg_body* {
        auto body = std::make_unique<sbg_body>();
        body->player = std::make_unique<PlayerBody>(abi::need(graph, "graph").graph, bare != 0);
        return body.release();
    });
}
int32_t sbg_player_body_update(sbg_body* body, float seconds, const sbg_pose_inputs* inputs, int32_t interval, float* skin, float* world) {
    return abi::guard(SBG_ERROR, [&] {
        need_room(skin, world);
        return open(need_body(body).player).update(seconds, abi::need(inputs, "inputs"), interval, skin, world);
    });
}
int32_t sbg_body_interval(double distance_squared) {
    return distance_squared <= 32.0 * 32.0 ? 1 : distance_squared <= 64.0 * 64.0 ? 2 : distance_squared <= 128.0 * 128.0 ? 3 : 4;
}
const char* sbg_body_event(const sbg_body* body, int32_t index) {
    if (body == nullptr || !body->player || index < 0 || static_cast<size_t>(index) >= body->player->events().size()) return nullptr;
    return body->player->events()[static_cast<size_t>(index)];
}

int32_t sbg_body_morphs(const sbg_body* body, float* out, int32_t cap) {
    return abi::guard(SBG_ERROR, [&] { return need_body(body).graph().morphs(out, cap); });
}
int32_t sbg_body_view(const sbg_body* body, int32_t view, const float* base, float* skin, float* world) {
    return abi::done([&] {
        need_room(skin, world);
        need_body(body).graph().view(view, base, skin, world);
    });
}
int32_t sbg_body_state(const sbg_body* body, int32_t node) {
    return abi::guard(SBG_ERROR, [&] { return need_body(body).graph().node(node).state; });
}
int32_t sbg_body_montage_get(const sbg_body* body, int32_t slot, sbg_body_montage* out) {
    return abi::done([&] {
        const cg_montage_status m = need_body(body).graph().montage(slot);
        abi::need(out, "room") = {m.montage, m.section, m.time, m.weight, m.blending_out};
    });
}
int32_t sbg_body_node(const sbg_body* body, int32_t node, float out[3]) {
    return abi::guard(SBG_ERROR, [&] {
        const cg_node_debug& n = need_body(body).graph().node(node);
        out[0] = n.influence, out[1] = n.time, out[2] = n.progress;
        return (n.flags & CG_DEBUG_ACTIVE) != 0 ? 1 : 0;
    });
}

void sbg_turn_update(sbg_turn* turn, float seconds, float vx, float vz, float look_yaw) {
    if (turn != nullptr) turning::turn(*turn, seconds, vx, vz, look_yaw);
}
float sbg_turn_head(float yaw, float look_yaw) { return turning::wrapped(look_yaw - yaw); }
float sbg_yaw_toward(float dx, float dz) { return turning::yaw_toward(dx, dz); }

sbg_first_person* sbg_first_person_create(const sbg_player_graph* graph) {
    return abi::guard(nullptr, [&] { return new sbg_first_person{FirstPerson(abi::need(graph, "graph").graph)}; });
}
void sbg_first_person_destroy(sbg_first_person* view) { delete view; }
int32_t sbg_first_person_update(sbg_first_person* view, const sbg_body* body, const sbg_matrix* camera, const float projection[16], float* true_skin,
                                float* true_world, float* drawn_skin, float* drawn_world) {
    return abi::done([&] {
        need_room(true_skin, true_world);
        need_room(drawn_skin, drawn_world);
        abi::need(view, "view").view.update(need_body(body).graph(), matrix(camera), &abi::need(projection, "projection"), {true_skin, true_world},
                                            {drawn_skin, drawn_world});
    });
}
int32_t sbg_first_person_compose(sbg_first_person* view, const sbg_body* body, const sbg_matrix* base, const float camera[16], const float projection[16],
                                 float* skin, float* world) {
    return abi::done([&] {
        need_room(skin, world);
        abi::need(view, "view").view.compose(need_body(body).graph(), matrix(base), &abi::need(camera, "camera"), &abi::need(projection, "projection"), skin,
                                             world);
    });
}
int32_t sbg_first_person_get(const sbg_first_person* view, sbg_first_person_view* out) {
    return abi::done([&] {
        const FirstPerson& v = abi::need(view, "view").view;
        sbg_first_person_view& to = abi::need(out, "room");
        std::copy_n(v.projection().m, 16, to.projection);
        std::copy_n(v.pull().m, 16, to.pull);
        to.eyes[0] = v.eyes().x, to.eyes[1] = v.eyes().y, to.eyes[2] = v.eyes().z;
    });
}
int32_t sbg_first_person_camera(sbg_first_person* view, const float* skin, const float* world, const sbg_matrix* base, float seconds, float out[3]) {
    return abi::done([&] {
        need_room(skin, world);
        const Vec3f at = abi::need(view, "view").view.camera(skin, world, matrix(base), seconds);
        out[0] = at.x, out[1] = at.y, out[2] = at.z;
    });
}
int32_t sbg_first_person_to_drawn(const sbg_first_person* view, const sbg_matrix* camera, float out[16]) {
    return abi::done([&] { std::copy_n(abi::need(view, "view").view.true_to_drawn(matrix(camera)).m, 16, &abi::need(out, "room")); });
}
int32_t sbg_first_person_shown(const sbg_first_person* view, float* out, int32_t cap) {
    return abi::guard(SBG_ERROR, [&] {
        const std::vector<float> all = abi::need(view, "view").view.shown();
        if (out != nullptr && cap > 0) std::copy_n(all.begin(), std::min(all.size(), static_cast<size_t>(cap)), out);
        return static_cast<int32_t>(all.size());
    });
}
