// Animation graphs: the file (cg_graph), and a body it moves (cg_instance).
#pragma once

#include "game/figures/figure.hpp"

#include <cstdint>
#include <memory>
#include <string>
#include <string_view>
#include <vector>

namespace stonebreak {

class Graph {
public:
    // An .omanimgraph. Throws Error.
    static std::shared_ptr<const Graph> read(std::string_view json, const std::string& called);

    const cg_graph* native() const { return graph_.get(); }
    int32_t slots() const { return cg_graph_slot_count(native()); }
    const char* slot_name(int32_t slot) const { return cg_graph_slot_name(native(), slot); }
    int32_t slot(const std::string& name) const { return cg_graph_slot_find(native(), name.c_str()); }
    int32_t param(const char* name) const { return cg_graph_param_find(native(), name); }
    int32_t node(const char* name) const { return cg_graph_node_find(native(), name); }
    int32_t target(const char* name) const { return cg_graph_target_find(native(), name); }
    int32_t montage_slot(const char* name) const { return cg_graph_montage_slot_find(native(), name); }

    // The ends of a blend over one value: what that is there, and the slot of the clip.
    struct End {
        float value = 0;
        int32_t slot = -1;
    };
    struct Ends {
        End first, last;
    };
    // Throws Error when there is no blend of that name with two samples.
    Ends ends(std::string_view blend) const;

private:
    Owned<cg_graph, cg_graph_destroy> graph_;
    std::string json_;
    std::string called_;
};

using Clips = std::vector<std::shared_ptr<const Clip>>;  // by slot; null: that slot shows the rest pose

// One body under a graph. It holds what it is made of.
class GraphBody {
public:
    // `retargeter` may be null: then the clips are the figure's own. It is the body's from then on.
    GraphBody(std::shared_ptr<const Figure> figure, std::shared_ptr<const Graph> graph, const Clips& clips, cc_retargeter* retargeter);

    const Figure& figure() const { return *figure_; }
    const cr_rig* rig() const { return figure_->look()->rig(); }
    int32_t joints() const { return figure_->look()->joints(); }
    const Graph& graph() const { return *graph_; }
    cg_instance* native() const { return instance_.get(); }

    int32_t add_montage(const Clip& clip);
    // A parameter the graph does not have is -1, and setting it does nothing.
    void set(int32_t param, float value);
    void set(int32_t param, int32_t value);
    void set(int32_t param, bool value);
    void play(int32_t slot, int32_t montage, float blend_in, float blend_out);
    void stop(int32_t slot, float blend_out);
    cg_montage_status montage(int32_t slot) const;

    // Time goes on, and the pose goes to the caller's 16 floats a joint.
    void evaluate(float seconds, float* skin, float* world);
    void view(int32_t view, const float* base, float* skin, float* world) const;
    int32_t morphs(float* out, int32_t cap) const;
    const cg_node_debug& node(int32_t node);  // as of the last evaluate

private:
    std::shared_ptr<const Figure> figure_;
    std::shared_ptr<const Graph> graph_;
    Owned<cc_retargeter, cc_retarget_destroy> retargeter_;
    Owned<cg_instance, cg_instance_destroy> instance_;  // goes before what it is made of
    std::vector<cg_node_debug> nodes_;
};

}  // namespace stonebreak
