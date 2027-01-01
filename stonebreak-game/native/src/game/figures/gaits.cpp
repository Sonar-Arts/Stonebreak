#include "game/figures/gaits.hpp"

#include "game/error.hpp"
#include "game/java.hpp"
#include "game/java_math.hpp"

#include <algorithm>
#include <limits>
#include <string_view>
#include <vector>

namespace stonebreak {

namespace {

// A foot is planted within this share of its way up and down, over its lowest point.
constexpr float kContactBand = 0.02f;
constexpr float kStep = 1.0f / 120.0f;
constexpr std::string_view kOneClip =
    R"({"format": "omanimgraph", "version": "1.0", "slots": ["clip"], "root": "clip", "nodes": [{"id": "clip", "type": "clip", "slot": "clip"}]})";

struct Track {
    std::vector<float> x, y, z;

    std::vector<bool> planted() const {
        float low = std::numeric_limits<float>::max(), high = -low;
        for (const float v : y) {
            low = java::min(low, v);
            high = java::max(high, v);
        }
        const float band = low + java::max(1e-5f, (high - low) * kContactBand);
        std::vector<bool> down(y.size());
        std::transform(y.begin(), y.end(), down.begin(), [&](float v) { return v <= band; });
        return down;
    }
};

void check(int32_t result) {
    if (result < 0) throw Error(std::string("measuring a walk: ") + cg_last_error());
}

}  // namespace

float stance_speed(const Figure& figure, const Clip& clip, cc_retargeter* retargeter, float seconds) {
    const cr_rig* rig = figure.look()->rig();
    const Character& character = figure.character();
    const int32_t feet[] = {character.joint_of(rig, "foot_l"), character.joint_of(rig, "foot_r")};
    if (feet[0] < 0 || feet[1] < 0) throw Error("the character maps no foot_l / foot_r");

    int32_t result = CG_OK, ignored = 0;
    const Owned<cg_graph, cg_graph_destroy> graph(cg_graph_read(kOneClip.data(), static_cast<int64_t>(kOneClip.size()), &result));
    check(graph ? CG_OK : CG_ERR_FORMAT);
    const Owned<cg_instance, cg_instance_destroy> body(cg_instance_create(graph.get(), rig, character.native(), &ignored));
    check(body ? CG_OK : CG_ERR_ARG);
    check(retargeter == nullptr ? cg_instance_bind_slot(body.get(), 0, clip.document(), &ignored)
                                : cg_instance_bind_slot_retarget(body.get(), 0, clip.document(), retargeter, &ignored));

    Track tracks[2];
    std::vector<float> skin(static_cast<size_t>(figure.look()->joints()) * 16), world(skin.size());
    for (int32_t f = 0, frames = java::round(seconds / kStep); f < frames; f++) {
        check(cg_instance_evaluate(body.get(), kStep, nullptr, 0, nullptr, skin.data(), world.data(), nullptr));
        for (int k = 0; k < 2; k++) {
            const float* at = &world[static_cast<size_t>(feet[k]) * 16 + 12];
            tracks[k].x.push_back(at[0]);
            tracks[k].y.push_back(at[1]);
            tracks[k].z.push_back(at[2]);
        }
    }

    double travel = 0;
    int32_t steps = 0;
    for (const Track& t : tracks) {
        const std::vector<bool> down = t.planted();
        // The first quarter is a cycle that settles from its first frame.
        for (size_t f = std::max<size_t>(1, t.y.size() / 4); f < t.y.size(); f++) {
            if (!down[f] || !down[f - 1]) continue;
            travel += java::hypot(static_cast<double>(t.x[f] - t.x[f - 1]), static_cast<double>(t.z[f] - t.z[f - 1]));
            steps++;
        }
    }
    return steps == 0 ? 0.0f : static_cast<float>(travel / static_cast<double>(static_cast<float>(steps) * kStep));
}

}  // namespace stonebreak
