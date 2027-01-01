#include "game/figures/graph.hpp"

#include "game/error.hpp"
#include "game/json.hpp"

namespace stonebreak {

namespace {

void check(int32_t result, const char* what) {
    if (result < 0) throw Error(std::string(what) + ": " + cg_last_error());
}

}  // namespace

std::shared_ptr<const Graph> Graph::read(std::string_view json, const std::string& called) {
    const auto out = std::make_shared<Graph>();
    int32_t result = CG_OK;
    out->graph_.reset(cg_graph_read(json.data(), static_cast<int64_t>(json.size()), &result));
    if (!out->graph_) throw Error("animation graph " + called + " does not read: " + cg_last_error());
    out->json_ = json;
    out->called_ = called;
    return out;
}

Graph::Ends Graph::ends(std::string_view blend) const {
    const Json root = Json::parse(json_);
    const auto named = [&](const std::string& id) {
        const Json* found = nullptr;
        for (const Json& n : root["nodes"].items()) {
            if (n["id"].as_text() == id) found = &n;
        }
        return found;
    };
    const Json* gait = named(std::string(blend));
    if (gait == nullptr || (*gait)["samples"].items().size() < 2) {
        throw Error("animation graph " + called_ + " has no '" + std::string(blend) + "' blend with two samples");
    }
    const auto end = [&](const Json& sample) {
        const Json* node = named(sample["node"].as_text());
        return End{sample["value"].as_float(), node == nullptr ? -1 : slot((*node)["slot"].as_text())};
    };
    const std::vector<Json>& samples = (*gait)["samples"].items();
    return {end(samples.front()), end(samples.back())};
}

GraphBody::GraphBody(std::shared_ptr<const Figure> figure, std::shared_ptr<const Graph> graph, const Clips& clips, cc_retargeter* retargeter)
    : figure_(std::move(figure)), graph_(std::move(graph)), retargeter_(retargeter) {
    int32_t unresolved = 0;
    instance_.reset(cg_instance_create(graph_->native(), rig(), figure_->has_character != 0 ? figure_->character().native() : nullptr, &unresolved));
    if (!instance_) throw Error(std::string("cg_instance_create: ") + cg_last_error());
    for (size_t i = 0; i < clips.size(); i++) {
        if (!clips[i]) continue;
        const auto slot = static_cast<int32_t>(i);
        int32_t dropped = 0;
        check(retargeter_ ? cg_instance_bind_slot_retarget(native(), slot, clips[i]->document(), retargeter_.get(), &dropped)
                          : cg_instance_bind_slot(native(), slot, clips[i]->document(), &dropped), "a clip of a graph");
    }
}

int32_t GraphBody::add_montage(const Clip& clip) {
    const int32_t id = cg_instance_add_montage(native(), clip.document());
    check(id, "a montage");
    return id;
}

void GraphBody::set(int32_t param, float value) {
    if (param >= 0) check(cg_instance_set_float(native(), param, value), "a parameter");
}
void GraphBody::set(int32_t param, int32_t value) {
    if (param >= 0) check(cg_instance_set_int(native(), param, value), "a parameter");
}
void GraphBody::set(int32_t param, bool value) {
    if (param >= 0) check(cg_instance_set_bool(native(), param, value ? 1 : 0), "a parameter");
}

void GraphBody::play(int32_t slot, int32_t montage, float blend_in, float blend_out) {
    check(cg_instance_montage_play(native(), slot, montage, 1.0f, blend_in, blend_out, nullptr), "a montage");
}
void GraphBody::stop(int32_t slot, float blend_out) { check(cg_instance_montage_stop(native(), slot, blend_out), "a montage"); }
cg_montage_status GraphBody::montage(int32_t slot) const {
    cg_montage_status s{};
    check(cg_instance_montage_status(native(), slot, &s), "a montage");
    return s;
}

void GraphBody::evaluate(float seconds, float* skin, float* world) {
    check(cg_instance_evaluate(native(), seconds, nullptr, 0, nullptr, skin, world, nullptr), "posing");
    nodes_.clear();
}
void GraphBody::view(int32_t view, const float* base, float* skin, float* world) const {
    check(cg_instance_compose_view(native(), view, nullptr, 0, base, skin, world, nullptr), "posing a view");
}
int32_t GraphBody::morphs(float* out, int32_t cap) const {
    const int32_t n = cg_instance_morph_weights(native(), CG_VIEW_BODY, out, cap);
    check(n, "morph weights");
    return n;
}

const cg_node_debug& GraphBody::node(int32_t node) {
    if (nodes_.empty()) {
        nodes_.resize(static_cast<size_t>(cg_graph_node_count(graph_->native())));
        check(cg_instance_debug(native(), nodes_.data()), "the nodes");
    }
    if (node < 0 || static_cast<size_t>(node) >= nodes_.size()) throw Error("no such node: " + std::to_string(node));
    return nodes_[static_cast<size_t>(node)];
}

}  // namespace stonebreak
