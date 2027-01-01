#include "game/figures/player_body.hpp"

#include "game/error.hpp"
#include "game/figures/gestures.hpp"
#include "game/java_math.hpp"
#include "stonebreak/items.h"

#include <algorithm>
#include <cmath>
#include <cstring>
#include <string_view>

namespace stonebreak {

namespace {

constexpr std::string_view kFootstep = "footstep";
constexpr float kLookDistance = 64.0f;  // of what the head looks at, in model units
constexpr float kGestureIn = 0.15f, kGestureOut = 0.25f;

}  // namespace

PlayerGraph::PlayerGraph(std::shared_ptr<const Figure> figure, std::shared_ptr<const Graph> graph)
    : figure_(std::move(figure)), graph_(std::move(graph)) {
    (void)figure_->fitting_character();
    const std::string id = figure_->id;
    std::string missing;
    bool any = false, all = true;
    for (int32_t i = 0; i < graph_->slots(); i++) {
        const std::string name = graph_->slot_name(i);
        const auto clip = figure_->clip(name);
        clips_.push_back(clip);
        if (name.starts_with("fp_")) {
            any = true;
            all = all && clip != nullptr;
        }
        if (!clip) {
            missing += (missing.empty() ? "" : ", ") + name;
            continue;
        }
        for (int32_t n = 0; n < cm_clip_notify_count(clip->document()); n++) {
            const char *notify = nullptr, *payload = nullptr;
            float time = 0, duration = 0;
            if (cm_clip_notify_get(clip->document(), n, &notify, &time, &duration, &payload) >= 0 && notify != nullptr && notify == kFootstep) footsteps_ = true;
        }
    }
    first_person_ = any && all && cg_graph_first_person_layer_count(graph_->native()) != 0;
    if (!missing.empty()) log::warn(id + ": slots of its graph without a clip (the rest pose where they are used): " + missing);

    speed = graph_->param("speed");
    grounded = graph_->param("grounded");
    in_water = graph_->param("inWater");
    seated = graph_->param("seated");
    sleeping = graph_->param("sleeping");
    flying = graph_->param("flying");
    crouched = graph_->param("crouched");
    attacking = graph_->param("attacking");
    held_kind = graph_->param("heldKind");
    action = graph_->param("action");
    bow_draw = graph_->param("bowDraw");
    gait_rate = graph_->param("gaitRate");
    first_person_weight = graph_->param("firstPerson");
    action_hold = graph_->param("actionHold");
    punch_left = graph_->param("punchLeft");
    gait = graph_->node("gait");
    look_at = graph_->target("lookAt");
    cast_slot = graph_->montage_slot("castArm");
    view_cast_slot = graph_->montage_slot("fpCastArm");

    for (int32_t g = 0; g < SBG_GESTURES; g++) {
        const sbg_gesture& what = *gestures::get(g);
        const auto clip = [&](const char* name) {
            auto found = name == nullptr ? nullptr : figure_->clip(name);
            if (name != nullptr && !found) log::warn(id + ": no clip '" + name + "' (that gesture will not show)");
            return found;
        };
        gestures_[static_cast<size_t>(g)] = {clip(what.clip), clip(what.view_clip)};
    }

    const cr_rig* rig = figure_->look()->rig();
    head = cr_rig_find_head(rig);
    if (head >= 0) {
        std::vector<float> world(static_cast<size_t>(figure_->look()->joints()) * 16);
        if (cr_rig_rest_world(rig, world.data(), nullptr) < 0) throw Error(cr_last_error());
        const float* at = &world[static_cast<size_t>(head) * 16 + 12];
        head_rest = {at[0], at[1], at[2]};
    }
}

std::unique_ptr<GraphBody> PlayerGraph::body(bool bare) const { return std::make_unique<GraphBody>(figure_, graph_, bare ? Clips() : clips_, nullptr); }

float PlayerGraph::swing_seconds(int32_t kind) const {
    const char* slot = kind == SBG_HELD_BLOCK                           ? "attacking_block"
                       : kind == SBG_HELD_TOOL || kind == SBG_HELD_ITEM ? "attacking_tool"
                       : kind == SBG_HELD_TWO_HANDED                    ? "attacking_tool2"
                                                                        : nullptr;
    const int32_t i = slot == nullptr ? -1 : graph_->slot(slot);
    return i < 0 || !clips_[static_cast<size_t>(i)] ? 0.0f : clips_[static_cast<size_t>(i)]->seconds();
}

PlayerBody::PlayerBody(std::shared_ptr<const PlayerGraph> kind, bool bare) : kind_(std::move(kind)), body_(kind_->body(bare)), head_(kind_->head_rest) {
    for (size_t g = 0; !bare && g < montages_.size(); g++) {
        const PlayerGraph::Gesture& clips = kind_->gesture(g);
        if (kind_->cast_slot >= 0 && clips.body) montages_[g].body = body_->add_montage(*clips.body);
        if (kind_->view_cast_slot >= 0 && clips.view) montages_[g].view = body_->add_montage(*clips.view);
    }
}

// A gesture starts when it is asked for first, on both arms, and blends out when it ends before its clips do.
void PlayerBody::gesture(int32_t next) {
    const sbg_gesture* what = gestures::get(next);
    if (what == nullptr) what = gestures::get(next = SBG_GESTURE_NONE);
    if (next == gesture_) return;
    gesture_ = next;
    const Montages& m = montages_[static_cast<size_t>(next)];
    play(kind_->cast_slot, m.body, what->loops != 0);
    play(kind_->view_cast_slot, m.view, what->loops != 0);
}

void PlayerBody::play(int32_t slot, int32_t montage, bool loops) {
    if (slot < 0) return;
    if (montage >= 0) {
        body_->play(slot, montage, kGestureIn, kGestureOut);
        // Linked to itself it never comes to its end, where it would blend out: the next gesture takes the slot.
        if (loops && cg_instance_montage_set_next(body_->native(), slot, "default", "default") < 0) throw Error(cg_last_error());
    } else if (body_->montage(slot).montage >= 0) {
        body_->stop(slot, kGestureOut);
    }
}

void PlayerBody::swing(float seconds, bool runs, const sbg_pose_inputs& in) {
    const bool asked = in.attacking != 0, parity = in.swing_parity != 0;
    if (runs && since_swing_ < std::numeric_limits<float>::max()) since_swing_ += seconds;
    const bool started = asked && (!was_attacking_ || parity != parity_);
    was_attacking_ = asked;
    parity_ = parity;
    if (started) {
        if (in.action == SBG_ACTION_SWING) combo_ = since_swing_ <= SBG_COMBO_SECONDS && combo_ > 0 ? combo_ + 1 : 1;
        since_swing_ = 0;
    }
    const bool attacking = asked && since_swing_ < SBG_PUNCH_SECONDS;
    attack_seen_ = attack_seen_ || attacking;
    if (attacking) {
        hold_ = SBG_PUNCH_HOLD_SECONDS;
    } else if (runs) {
        hold_ = java::max(0.0f, hold_ - seconds);
    }

    // What is held swings to the end of its loop, where the arms carry it again: letting go overhead took them the long way round.
    const float cycle = in.action == SBG_ACTION_SWING ? kind_->swing_seconds(in.held_kind) : 0.0f;
    if (looping_ && (cycle <= 0 || in.held_kind != loop_kind_)) {
        looping_ = false;
    } else if (looping_ && runs) {
        loop_time_ += seconds;
    }
    if (!looping_ && attacking && cycle > 0) {
        looping_ = true;
        loop_kind_ = in.held_kind;
        loop_time_ = 0;
    }
    if (looping_) {
        if (attacking || hold_ > 0) {
            loop_ends_ = -1;
        } else if (loop_ends_ < 0) {
            loop_ends_ = static_cast<float>(std::ceil(static_cast<double>(loop_time_ / cycle) - 1e-4)) * cycle;
        }
        if (loop_ends_ >= 0 && loop_time_ >= loop_ends_ - 1e-4f) {
            looping_ = false;
            loop_ends_ = -1;
        }
    }
    hold_seen_ = hold_seen_ || attacking || hold_ > 0 || looping_;
}

int32_t PlayerBody::update(float seconds, const sbg_pose_inputs& in, int32_t interval, float* skin, float* world) {
    const bool runs = std::isfinite(seconds) && seconds > 0;
    if (runs) waiting_ += seconds;
    swing(seconds, runs, in);
    gesture(in.gesture);
    if (posed_ && ++calls_ < std::max(1, interval)) return 0;
    return SBG_BODY_POSED | (pose(in, skin, world) ? SBG_BODY_STEPPED : 0);
}

bool PlayerBody::pose(const sbg_pose_inputs& in, float* skin, float* world) {
    const PlayerGraph& k = *kind_;
    GraphBody& g = *body_;
    const bool asleep = in.sleeping != 0;
    g.set(k.speed, in.speed);
    g.set(k.grounded, in.grounded != 0);
    g.set(k.in_water, in.in_water != 0);
    g.set(k.seated, in.seated != 0);
    g.set(k.sleeping, asleep);
    g.set(k.flying, in.flying != 0);
    g.set(k.crouched, in.crouched != 0);
    g.set(k.attacking, attack_seen_);
    g.set(k.action, in.action);
    g.set(k.held_kind, asleep ? 0 : in.held_kind);  // its hands are folded
    g.set(k.bow_draw, in.bow_draw);
    g.set(k.gait_rate, in.gait_rate);
    g.set(k.first_person_weight, in.first_person);
    g.set(k.action_hold, hold_seen_);
    g.set(k.punch_left, combo_ > 0 && combo_ % 2 == 0);
    aim_head(in);
    g.evaluate(waiting_, skin, world);
    if (k.head >= 0) {
        const float* at = world + static_cast<size_t>(k.head) * 16 + 12;
        head_ = {at[0], at[1], at[2]};
    }
    waiting_ = 0;
    calls_ = 0;
    attack_seen_ = hold_seen_ = false;
    posed_ = true;

    bool planted = walk_plants() && !k.footsteps();
    events_.clear();
    for (int32_t i = 0, n = cg_instance_notify_count(g.native()); i < n; i++) {
        cg_notify notify{};
        const char *name = nullptr, *payload = nullptr;
        if (cg_instance_notify_get(g.native(), i, &notify, &name, &payload) < 0) throw Error(cg_last_error());
        if (notify.phase == CM_NOTIFY_END || name == nullptr) continue;
        if (name == kFootstep) {
            planted = planted || k.footsteps();
        } else {
            events_.push_back(name);
        }
    }
    return planted && in.grounded != 0 && in.in_water == 0;
}

// Far ahead of the head as it was posed last. The graph turns the head there, as far as its limits go.
void PlayerBody::aim_head(const sbg_pose_inputs& in) {
    if (kind_->look_at < 0) return;
    const double pitch = java::to_radians(static_cast<double>(in.head_pitch)), yaw = java::to_radians(static_cast<double>(in.head_yaw));
    const auto flat = static_cast<float>(java::cos(pitch));
    Vec3f to = {static_cast<float>(-java::sin(yaw)) * flat, static_cast<float>(java::sin(pitch)), static_cast<float>(-java::cos(yaw)) * flat};
    if (in.sleeping != 0) to = {0, 1, 0};  // on its back the face points up, which leaves the head on the pillow
    const float at[] = {head_.x + to.x * kLookDistance, head_.y + to.y * kLookDistance, head_.z + to.z * kLookDistance};
    if (cg_instance_set_target(body_->native(), kind_->look_at, CR_TARGET_MODEL, at, nullptr) < 0) throw Error(cg_last_error());
}

// Once when it begins to walk, and at every half of the cycle.
bool PlayerBody::walk_plants() {
    if (kind_->gait < 0) return false;
    const cg_node_debug& node = body_->node(kind_->gait);
    if ((node.flags & CG_DEBUG_ACTIVE) == 0 || !(node.influence > 0)) {
        walking_ = false;
        return false;
    }
    const double now = static_cast<double>(node.progress);
    const bool planted = !walking_ || std::floor(now * 2 + 1e-7) > std::floor(walked_ * 2 + 1e-7);
    walking_ = true;
    walked_ = now;
    return planted;
}

}  // namespace stonebreak
