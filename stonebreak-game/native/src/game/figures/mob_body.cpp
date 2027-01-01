#include "game/figures/mob_body.hpp"

#include "game/error.hpp"
#include "game/figures/behaviours.hpp"
#include "game/figures/gaits.hpp"
#include "game/java.hpp"
#include "game/java_math.hpp"

#include <cmath>

namespace stonebreak {

namespace {

constexpr const char* kGait = "gait";  // the blend of its walk and its run
constexpr float kProbeSeconds = 4.0f;
constexpr float kBlendIn = 0.08f, kBlendOut = 0.12f;
// One that shuffles off from standing, one that outruns its run.
constexpr float kLeastRate = 0.1f, kMostRate = 8.0f;

}  // namespace

MobGraph::MobGraph(std::shared_ptr<const Figure> figure, std::shared_ptr<const Graph> graph, int32_t type, Ride ride)
    : figure_(std::move(figure)), graph_(std::move(graph)), ride_(std::move(ride)) {
    (void)figure_->fitting_character();
    const Figure& source = ride_.clips ? *ride_.clips : *figure_;
    if (ride_.clips) (void)source.fitting_character();
    std::string missing;
    for (int32_t i = 0; i < graph_->slots(); i++) {
        clips_.push_back(source.clip(graph_->slot_name(i)));
        if (!clips_.back()) missing += (missing.empty() ? "" : ", ") + std::string(graph_->slot_name(i));
    }
    if (!missing.empty()) log::debug(std::string(figure_->id) + ": slots of its graph without a clip in " + source.id + ": " + missing);
    for (int32_t b = 0; b < SBG_MOB_BEHAVIOURS; b++) {
        const auto clip = figure_->clip(behaviours::clip(type, b));
        if (clip && !clip->loops()) montages_[static_cast<size_t>(b)] = clip;
    }
    speed = graph_->param("speed");
    grounded = graph_->param("grounded");
    in_water = graph_->param("inWater");
    gait_rate = graph_->param("gaitRate");
    montage_slot = graph_->montage_slot("fullBody");

    const Graph::Ends gait = graph_->ends(kGait);
    walk_point = gait.first.value;
    run_point = gait.last.value;
    const Owned<cc_retargeter, cc_retarget_destroy> probe(new_retargeter());
    const auto natural = [&](int32_t slot) {
        const auto clip = slot < 0 ? nullptr : clips_[static_cast<size_t>(slot)];
        return clip ? stance_speed(*figure_, *clip, probe.get(), kProbeSeconds) : 0.0f;
    };
    walk_natural = natural(gait.first.slot);
    run_natural = natural(gait.last.slot);
    log::info(std::string(figure_->id) + ": its clips come from " + source.id + "; walk " + java::to_string(walk_point) + " at " + java::to_string(walk_natural)
              + " u/s, run " + java::to_string(run_point) + " at " + java::to_string(run_natural) + " u/s");
}

cc_retargeter* MobGraph::new_retargeter() const {
    if (!ride_.clips) return nullptr;
    cc_retargeter* const made =
        cc_retarget_create(ride_.clips->look()->rig(), ride_.clips->character().native(), figure_->look()->rig(), figure_->character().native());
    if (made == nullptr) throw Error(std::string("cc_retarget_create: ") + cc_last_error());
    return made;
}

std::unique_ptr<GraphBody> MobGraph::body() const { return std::make_unique<GraphBody>(figure_, graph_, clips_, new_retargeter()); }

MobBody::MobBody(std::shared_ptr<const MobGraph> kind) : kind_(std::move(kind)), body_(kind_->body()) {
    for (size_t b = 0; b < montages_.size(); b++) {
        const auto& clip = kind_->montages()[b];
        montages_[b] = clip ? body_->add_montage(*clip) : -1;
    }
}

void MobBody::update(const sbg_mob_step& s, float* skin, float* world) {
    const float speed = std::isfinite(s.ground_speed) ? java::max(0.0f, s.ground_speed) : 0.0f;
    const float param = param_of(speed, s.move_speed);
    body_->set(kind_->speed, param);
    if (kind_->gait_rate >= 0) body_->set(kind_->gait_rate, gait_rate_ = rate_of(speed, param, s.body_scale));
    body_->set(kind_->grounded, true);  // what a client has of it says nothing about the ground, and creatures rarely jump
    body_->set(kind_->in_water, s.in_water != 0);
    speed_param_ = param;
    show(s.behaviour);
    body_->evaluate(std::isfinite(s.seconds) && s.seconds > 0 ? s.seconds : 0.0f, skin, world);
}

// Its walking pace is the graph's walk, its running pace the run; in between and below in proportion.
float MobBody::param_of(float speed, float move_speed) const {
    const float walk = java::max(1e-3f, move_speed * kind_->ride().walk);
    const float run = java::max(walk + 1e-3f, move_speed * kind_->ride().run);
    if (speed <= walk) return kind_->walk_point * speed / walk;
    const float t = java::min(1.0f, (speed - walk) / (run - walk));
    return kind_->walk_point + (kind_->run_point - kind_->walk_point) * t;
}

// The rate at which the blend covers that much ground with planted feet.
float MobBody::rate_of(float speed, float param, float body_scale) const {
    const MobGraph& k = *kind_;
    const float t = k.run_point > k.walk_point ? java::clamp((param - k.walk_point) / (k.run_point - k.walk_point), 0.0f, 1.0f) : 0.0f;
    const float natural = (k.walk_natural + (k.run_natural - k.walk_natural) * t) * body_scale;
    if (!(natural > 1e-5f)) return 1.0f;
    return java::clamp(speed / natural, kLeastRate, kMostRate);
}

void MobBody::show(int32_t behaviour) {
    if (behaviour < 0 || behaviour >= SBG_MOB_BEHAVIOURS) behaviour = SBG_NONE;
    if (behaviour == behaviour_) return;
    behaviour_ = behaviour;
    const int32_t slot = kind_->montage_slot;
    if (slot < 0) return;
    const int32_t montage = behaviour < 0 ? -1 : montages_[static_cast<size_t>(behaviour)];
    if (montage >= 0) {
        body_->play(slot, montage, kBlendIn, kBlendOut);
        playing_ = true;
    } else if (playing_) {
        // One that ran to its end has left the slot already: what it did outlasted the clip.
        if (body_->montage(slot).montage >= 0) body_->stop(slot, kBlendOut);
        playing_ = false;
    }
}

ClipBody::ClipBody(std::shared_ptr<const Figure> figure, std::string_view look, float fade_seconds)
    : figure_(std::move(figure)), fade_(fade_seconds) {
    const cr_rig* rig = figure_->look(look)->rig();
    poses_.reset(cr_poses_create(rig, 1));
    inertia_.reset(cr_inertia_create(rig));
    if (!poses_ || !inertia_) throw Error(cr_last_error());
}

void ClipBody::update(float seconds, const std::optional<std::string_view>& state, float clip_time, float* skin, float* world) {
    if (posed_ && state != state_) cr_inertia_request(inertia_.get(), fade_);
    state_ = state;
    const auto clip = state ? figure_->clip(*state) : nullptr;
    cr_pose_op ops[2]{};
    ops[0].op = clip ? CR_OP_SAMPLE : CR_OP_REST;
    if (clip) {
        ops[0].object = clip->rig_clip();
        ops[0].time = clip_time;
        ops[0].flags = CR_POSE_DRIVE_ALL;
    }
    ops[1].op = CR_OP_INERTIALIZE;
    ops[1].object = inertia_.get();
    ops[1].param = java::max(0.0f, seconds);
    if (cr_poses_evaluate(poses_.get(), ops, 2, 0, nullptr, 0, nullptr, skin, world, nullptr) < 0) throw Error(cr_last_error());
    posed_ = true;
}

}  // namespace stonebreak
