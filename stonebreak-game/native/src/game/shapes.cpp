#include "game/shapes.hpp"

#include "game/engine.hpp"
#include "game/error.hpp"
#include "game/facing.hpp"
#include "game/halves.hpp"

#include <algorithm>
#include <cmath>
#include <limits>

namespace stonebreak {

namespace {

constexpr float kFloatMost = std::numeric_limits<float>::max();
constexpr Box kWholeCell = {0, 0, 0, 1, 1, 1};

// Where each side is, by SBG_UP ..
constexpr int32_t kSides[SBG_SIDES][3] = {{0, 1, 0}, {0, -1, 0}, {0, 0, -1}, {0, 0, 1}, {1, 0, 0}, {-1, 0, 0}, {1, 0, -1}, {-1, 0, -1}, {1, 0, 1}, {-1, 0, 1}};

// A place in the cell, turned about its middle.
facing::Point turn_in_cell(float x, float z, int32_t turns) {
    if (facing::of_turns(turns) == 0) return {x, z};
    const float dx = x - 0.5f;
    const float dz = z - 0.5f;
    switch (facing::of_turns(turns)) {
        case 1: return {0.5f + dz, 0.5f - dx};
        case 2: return {0.5f - dx, 0.5f - dz};
        default: return {0.5f - dz, 0.5f + dx};
    }
}

Box upright(const facing::Point& a, float low, const facing::Point& b, float high) {
    return {std::min(a.x, b.x), low, std::min(a.z, b.z), std::max(a.x, b.x), high, std::max(a.z, b.z)};
}

template <class T, void (*destroy)(T*)>
struct Destroy {
    void operator()(T* p) const { destroy(p); }
};
using Doc = std::unique_ptr<co_doc, Destroy<co_doc, co_doc_destroy>>;
using Model = std::unique_ptr<mml_model, Destroy<mml_model, mml_destroy>>;
using ClipDoc = std::unique_ptr<cm_clip, Destroy<cm_clip, cm_clip_destroy>>;
using Clip = std::unique_ptr<cr_clip, Destroy<cr_clip, cr_clip_destroy>>;

Model model_of(const uint8_t* omo, int64_t size) {
    Model model(mml_read(omo, size, 0));
    if (!model) throw Error(mml_last_error());
    return model;
}

}  // namespace

float top_of(std::span<const Box> boxes, float min_x, float min_z, float max_x, float max_z) {
    float top = 0;
    for (const Box& b : boxes) {
        if (b[0] < max_x && b[3] > min_x && b[2] < max_z && b[5] > min_z) top = std::max(top, b[4]);
    }
    return top;
}

float snow_height(int32_t layers) { return std::min(1.0f, std::max(0.125f, static_cast<float>(layers) * 0.125f)); }

// ---- shapes of the neighbours --------------------------------------------------------------------------------------------------------

NeighbourShape::NeighbourShape(int32_t block, std::span<const sbg_part> parts, const std::vector<int32_t>& all_blocks,
                               const std::function<bool(int32_t block, std::string_view tag)>& has_tag) {
    const auto tag_of = [](const sbg_condition& c) { return std::string_view(c.tag == nullptr ? "" : c.tag); };
    const auto find = [&](const sbg_condition& c) {
        return std::find_if(atoms_.begin(), atoms_.end(), [&](const Atom& a) { return a.side == c.side && a.test == c.test && a.tag == tag_of(c); });
    };
    for (const sbg_part& p : parts) {
        for (const sbg_condition& c : std::span(p.when, static_cast<size_t>(p.condition_count))) {
            if (find(c) == atoms_.end()) atoms_.push_back({c.side, c.test, std::string(tag_of(c)), {}});
        }
    }
    if (atoms_.size() > static_cast<size_t>(MOST_ATOMS)) {
        throw Error("multipart tests " + std::to_string(atoms_.size()) + " (side, test) pairs; at most " + std::to_string(MOST_ATOMS) + " are allowed");
    }
    for (Atom& a : atoms_) {
        if (a.test != SBG_TEST_TAG) continue;
        for (const int32_t b : all_blocks) {
            if (b >= 0 && has_tag(b, a.tag)) a.blocks.push_back(b);
        }
        std::sort(a.blocks.begin(), a.blocks.end());
    }
    for (const sbg_part& p : parts) {
        int32_t care = 0;
        int32_t want = 0;
        for (const sbg_condition& c : std::span(p.when, static_cast<size_t>(p.condition_count))) {
            const int32_t bit = 1 << (find(c) - atoms_.begin());
            care |= bit;
            if (c.negate == 0) want |= bit;
        }
        care_.push_back(care);
        want_.push_back(want);
    }
    bool any = false;
    for (int32_t m = 0; m < 1 << atoms_.size(); m++) {
        std::vector<std::string_view> drawn;
        std::vector<Box> boxes;
        for (size_t p = 0; p < parts.size(); p++) {
            if ((m & care_[p]) != want_[p]) continue;
            // A state on several rows is one part under either condition: once, with the boxes of the first row that holds.
            if (std::find(drawn.begin(), drawn.end(), parts[p].state) != drawn.end()) continue;
            drawn.emplace_back(parts[p].state);
            for (int32_t b = 0; b < parts[p].box_count; b++) {
                Box box;
                std::copy_n(parts[p].boxes + b * 6, 6, box.begin());
                boxes.push_back(box);
            }
        }
        any = any || !boxes.empty();
        for (int32_t turns = 0; turns < 4; turns++) {
            std::vector<Box> turned;
            for (const Box& b : boxes) turned.push_back(turns == 0 ? b : upright(turn_in_cell(b[0], b[2], turns), b[1], turn_in_cell(b[3], b[5], turns), b[4]));
            boxes_[turns].push_back(std::move(turned));
        }
    }
    for (const Atom& a : atoms_) plain_atoms_.push_back({a.side, a.test, a.blocks.data(), static_cast<int32_t>(a.blocks.size()), 0});
    plain_ = {block, static_cast<int32_t>(atoms_.size()), static_cast<int32_t>(parts.size()), any ? 1 : 0, plain_atoms_.data(), parts.data(), care_.data(), want_.data()};
}

int32_t NeighbourShape::mask(const int32_t* neighbours, const std::function<bool(int32_t block)>& full_cube) const {
    int32_t out = 0;
    for (size_t a = 0; a < atoms_.size(); a++) {
        const int32_t n = neighbours[a];
        const Atom& atom = atoms_[a];
        const bool holds = n >= 0
                           && (atom.test == SBG_TEST_FULL_CUBE ? full_cube(n)
                               : atom.test == SBG_TEST_SAME    ? n == plain_.block
                                                               : std::binary_search(atom.blocks.begin(), atom.blocks.end(), n));
        if (holds) out |= 1 << a;
    }
    return out;
}

std::array<int32_t, 3> NeighbourShape::place(int32_t atom, int32_t turns) const {
    const auto& [dx, dy, dz] = kSides[atoms_[static_cast<size_t>(atom)].side];
    switch (facing::of_turns(turns)) {
        case 1: return {dz, dy, -dx};
        case 2: return {-dx, dy, -dz};
        case 3: return {-dz, dy, dx};
        default: return {dx, dy, dz};
    }
}

const std::vector<Box>& NeighbourShape::boxes(int32_t mask, int32_t turns) const {
    const auto& all = boxes_[facing::of_turns(turns)];
    if (mask < 0 || static_cast<size_t>(mask) >= all.size()) throw Error("no such mask: " + std::to_string(mask));
    return all[static_cast<size_t>(mask)];
}

// ---- what is made of the models ------------------------------------------------------------------------------------------------------

Shapes::Made& Shapes::made() {
    const int32_t now = content_.generation();
    if (made_.empty() || made_.back()->generation != now) {
        made_.push_back(std::make_unique<Made>());
        made_.back()->generation = now;
    }
    return *made_.back();
}

const std::vector<mbs_step>& Shapes::steps(int32_t block) {
    const std::lock_guard lock(mutex_);
    Made& in = made();
    if (const auto it = in.steps.find(block); it != in.steps.end()) return it->second;
    std::vector<mbs_step> out;
    const Sbo* file = content_.block_file(block);
    const std::string name = content_.block(block) == nullptr ? std::to_string(block) : content_.block(block)->name;
    try {
        if (file != nullptr && file->is_model != 0) {
            const Doc doc(co_doc_read(file->info().content, file->info().content_size, nullptr));
            if (!doc) throw Error(co_last_error());
            mbs_mesh mesh{};
            const void* data = nullptr;
            const auto array = [&](int32_t which) { return static_cast<int32_t>(std::max<int64_t>(0, co_doc_mesh_array(doc.get(), which, &data))); };
            mesh.vertex_count = array(CO_MESH_VERTICES) / 3;
            mesh.positions = static_cast<const float*>(data);
            mesh.index_count = array(CO_MESH_INDICES);
            mesh.indices = static_cast<const int32_t*>(data);
            if (array(CO_MESH_TEX_COORDS) > 0) mesh.uvs = static_cast<const float*>(data);
            if (array(CO_MESH_TRIANGLE_FACE_IDS) > 0) mesh.triangle_faces = static_cast<const int32_t*>(data);
            if (mesh.vertex_count > 0 && mesh.index_count > 0) {
                out.resize(static_cast<size_t>(mesh.index_count / 3));
                const int32_t n = mbs_steps(&mesh, out.data(), static_cast<int32_t>(out.size()));
                if (n < 0) throw Error(mbs_last_error());
                out.resize(std::min(out.size(), static_cast<size_t>(n)));
            }
        }
        if (out.empty()) log::warn(name + " has no upward-facing geometry — it collides as a full cube");
    } catch (const Error& e) {
        log::error("The steps of " + name + " could not be measured — it collides as a full cube: " + e.what());
        out.clear();
    }
    if (out.empty()) out.push_back({0, 0, 1, 1, 1});
    return in.steps.emplace(block, std::move(out)).first->second;
}

float Shapes::step_height(int32_t block, int32_t f, float min_x, float min_z, float max_x, float max_z) {
    // The rectangle is turned back into the model's cell; its corners may swap.
    const auto to_model = [&](float x, float z) {
        const facing::Point p = facing::turn(std::clamp(x, 0.0f, 1.0f) - 0.5f, std::clamp(z, 0.0f, 1.0f) - 0.5f, -std::max(0, f));
        return facing::Point{p.x + 0.5f, p.z + 0.5f};
    };
    const facing::Point a = to_model(min_x, min_z);
    const facing::Point b = to_model(max_x, max_z);
    const float lo_x = std::min(a.x, b.x), hi_x = std::max(a.x, b.x);
    const float lo_z = std::min(a.z, b.z), hi_z = std::max(a.z, b.z);
    float height = 0;
    for (const mbs_step& s : steps(block)) {
        if (lo_x <= s.max_x && hi_x >= s.min_x && lo_z <= s.max_z && hi_z >= s.min_z && s.top > height) height = s.top;
    }
    return height;
}

std::vector<Box> Shapes::step_boxes(int32_t block, int32_t f) {
    const auto placed = [&](float x, float z) {
        const facing::Point p = facing::turn(x - 0.5f, z - 0.5f, std::max(0, f));
        return facing::Point{p.x + 0.5f, p.z + 0.5f};
    };
    std::vector<Box> out;
    for (const mbs_step& s : steps(block)) out.push_back(upright(placed(s.min_x, s.min_z), 0, placed(s.max_x, s.max_z), s.top));
    return out;
}

const NeighbourShape* Shapes::neighbour_shape(int32_t block) {
    const std::lock_guard lock(mutex_);
    Made& in = made();
    if (const auto it = in.shapes.find(block); it != in.shapes.end()) return it->second.get();
    std::unique_ptr<const NeighbourShape> out;
    const Sbo* file = content_.block_file(block);
    if (file != nullptr && file->gameplay != nullptr && file->gameplay->part_count > 0) {
        std::vector<int32_t> all;
        for (const sbg_block& b : content_.block_table().rows) all.push_back(b.number);
        try {
            out = std::make_unique<const NeighbourShape>(block, std::span(file->gameplay->parts, static_cast<size_t>(file->gameplay->part_count)), all,
                                                         [&](int32_t b, std::string_view tag) {
                                                             const Sbo* f = content_.block_file(b);
                                                             if (f == nullptr || f->gameplay == nullptr) return false;
                                                             const std::span tags(f->gameplay->connect_tags, static_cast<size_t>(f->gameplay->connect_tag_count));
                                                             return std::any_of(tags.begin(), tags.end(), [&](const char* t) { return tag == t; });
                                                         });
        } catch (const Error& e) {
            log::error(std::string("Ignoring the multipart table of ") + file->id + ": " + e.what());
        }
    }
    return in.shapes.emplace(block, std::move(out)).first->second.get();
}

int32_t Shapes::mask(const NeighbourShape& shape, const int32_t* neighbours) const {
    return shape.mask(neighbours, [&](int32_t b) { return (content_.rules(b) & SBG_UNIT_CUBE) != 0; });
}

// ---- stalagmites ---------------------------------------------------------------------------------------------------------------------

std::vector<Box> slices(const std::vector<Box>& triangles) {
    constexpr float kSlice = 0.0625f;  // fine enough for the tiers, coarse enough for a few boxes
    constexpr float kNear = 1e-4f;
    float bottom = kFloatMost, top = -kFloatMost;
    for (const Box& t : triangles) {
        bottom = std::min(bottom, t[1]);
        top = std::max(top, t[4]);
    }
    const auto close = [](float a, float b) { return std::abs(a - b) < kNear; };
    std::vector<Box> boxes;
    bool open = false;
    for (float lo = bottom; lo < top - kNear; lo += kSlice) {
        const float hi = std::min(lo + kSlice, top);
        float x0 = kFloatMost, z0 = kFloatMost, x1 = -kFloatMost, z1 = -kFloatMost;
        for (const Box& t : triangles) {
            // A side that spans the slice, or a cap inside it. One exactly on its edge belongs to neither slice: the sides above and below
            // give each its width.
            if (!(t[4] > lo + kNear && t[1] < hi - kNear)) continue;
            x0 = std::min(x0, t[0]);
            z0 = std::min(z0, t[2]);
            x1 = std::max(x1, t[3]);
            z1 = std::max(z1, t[5]);
        }
        if (x0 > x1) {
            open = false;
            continue;
        }
        if (open) {
            Box& last = boxes.back();
            if (close(last[0], x0) && close(last[2], z0) && close(last[3], x1) && close(last[5], z1) && close(last[4], lo)) {
                last[4] = hi;
                continue;
            }
        }
        boxes.push_back({x0, lo, z0, x1, hi, z1});
        open = true;
    }
    return boxes;
}

const std::vector<Box>& Shapes::stalagmite_model(Made& in, int32_t size) {
    if (const auto it = in.stalagmite_models.find(size); it != in.stalagmite_models.end()) return it->second;
    std::vector<Box> out;
    try {
        const Sbo* file = content_.block_file(content_.blocks.LIMESTONE_STALAGMITE);
        const mct_state* s = file == nullptr || file->is_model == 0 ? nullptr : file->state("Stalagmite" + std::to_string(size));
        if (s == nullptr && size == 1 && file != nullptr && file->default_state() != nullptr) s = file->state(file->default_state());
        if (s != nullptr && s->content != nullptr) {
            const Model model = model_of(s->content, s->content_size);
            mml_mesh mesh{};
            if (mml_mesh_get(model.get(), &mesh) < 0) throw Error(mml_last_error());
            std::vector<Box> triangles;
            for (int32_t i = 0; i + 2 < mesh.index_count; i += 3) {
                Box b = {kFloatMost, kFloatMost, kFloatMost, -kFloatMost, -kFloatMost, -kFloatMost};
                for (int32_t v = 0; v < 3; v++) {
                    const float* p = mesh.positions + mesh.indices[i + v] * 3;
                    for (size_t a = 0; a < 3; a++) {
                        b[a] = std::min(b[a], p[a]);
                        b[a + 3] = std::max(b[a + 3], p[a]);
                    }
                }
                triangles.push_back(b);
            }
            if (!triangles.empty()) out = slices(triangles);
        }
        if (out.empty()) log::warn("No stalagmite geometry for size " + std::to_string(size) + " — colliding as full cells");
    } catch (const Error& e) {
        log::error("Stalagmite size " + std::to_string(size) + " could not be measured — colliding as full cells: " + e.what());
    }
    if (out.empty()) out.push_back({-0.5f, -0.5f, -0.5f, 0.5f, static_cast<float>(size) - 0.5f, 0.5f});
    return in.stalagmite_models.emplace(size, std::move(out)).first->second;
}

const std::vector<Box>& Shapes::stalagmite(const sbg_stalagmite& s) {
    const std::lock_guard lock(mutex_);
    Made& in = made();
    const std::string key = stalagmite::to_state(s);
    if (const auto it = in.stalagmites.find(key); it != in.stalagmites.end()) return it->second;
    std::vector<Box> out;
    for (const Box& b : stalagmite_model(in, s.size)) {
        // As its stamp is drawn: upside down when it hangs, then turned.
        const float low = s.hanging != 0 ? -b[4] : b[1];
        const float high = s.hanging != 0 ? -b[1] : b[4];
        out.push_back(upright(facing::turn(b[0], b[2], s.facing), low, facing::turn(b[3], b[5], s.facing), high));
    }
    return in.stalagmites.emplace(key, std::move(out)).first->second;
}

// ---- animated blocks -----------------------------------------------------------------------------------------------------------------

// The model of the file's default state, as the renderer draws it, in the pose the state's clip ends in: a door that is open.
Box Shapes::settled(int32_t block, std::string_view state) {
    const std::lock_guard lock(mutex_);
    Made& in = made();
    std::pair<int32_t, std::string> key(block, state);
    if (const auto it = in.settled.find(key); it != in.settled.end()) return it->second;
    Box out = kWholeCell;
    try {
        const Sbo* file = content_.block_file(block);
        const mct_state* usual = file == nullptr || file->is_model == 0 || file->default_state() == nullptr ? nullptr : file->state(file->default_state());
        if (usual != nullptr && usual->content != nullptr) {
            const Model model = model_of(usual->content, usual->content_size);
            const mct_state* s = file->state(state);
            ClipDoc doc;
            Clip clip;
            cm_header header{};
            if (s != nullptr && s->clip != nullptr) {
                doc.reset(cm_clip_read(s->clip, s->clip_size, nullptr));
                if (!doc || cm_clip_header_get(doc.get(), &header) < 0) throw Error(cm_last_error());
                // Without its loop, which would lead its end back to the start.
                clip.reset(cm_clip_to_rig(doc.get(), 0));
                if (!clip) throw Error(cm_last_error());
            }
            const cr_rig* rig = mml_rig(model.get());
            const int32_t joints = cr_rig_joint_count(rig);
            std::vector<float> skin(static_cast<size_t>(std::max(0, joints)) * 16);
            constexpr float identity[16] = {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};
            if (cr_rig_pose(rig, clip.get(), header.duration, nullptr, 0, nullptr, 0, identity, skin.data(), nullptr, nullptr) < 0) throw Error(cr_last_error());
            Box box{};
            if (mml_posed_box(model.get(), skin.data(), joints, box.data(), box.data() + 3) >= 0) out = box;
        }
    } catch (const Error& e) {
        log::error("The box of block " + std::to_string(block) + " in state '" + std::string(state) + "' could not be measured — it is the full cell: " + e.what());
    }
    in.settled.emplace(std::move(key), out);
    return out;
}

// ---- standing on it ------------------------------------------------------------------------------------------------------------------

float Shapes::height(const Cells& cells, int64_t x, int64_t y, int64_t z, double min_x, double min_z, double max_x, double max_z) {
    const int32_t block = cells.block(x, y, z);
    const sbg_block* b = content_.block(block);
    if (b == nullptr) return 0;
    if (block == content_.blocks.SNOW) return cells.snow(x, y, z);
    const auto fx = static_cast<double>(x);
    const auto fz = static_cast<double>(z);
    const auto in_cell = [&](std::span<const Box> boxes) {
        return top_of(boxes, static_cast<float>(min_x - fx), static_cast<float>(min_z - fz), static_cast<float>(max_x - fx), static_cast<float>(max_z - fz));
    };
    const auto raw = [&] { return cells.state(x, y, z); };
    const auto view = [](const Text& t) { return t ? TextView(*t) : std::nullopt; };
    if (halves::fills_half(content_, block)) {
        const Text state = raw();
        const Box box = halves::box(*halves::of(content_, block, view(state)));
        return in_cell(std::span(&box, 1));
    }
    if ((b->rules & (SBG_STAIRS | SBG_SLAB | SBG_WALL)) != 0) {
        // Cut to the cell in double first: a body stands on several cells, and far from the origin a float would not do.
        const double x0 = std::max(min_x, fx), x1 = std::min(max_x, fx + 1.0);
        const double z0 = std::max(min_z, fz), z1 = std::min(max_z, fz + 1.0);
        if (x0 > x1 || z0 > z1) return 0;
        const Text state = raw();
        return step_height(block, state::facing(view(state)), static_cast<float>(x0 - fx), static_cast<float>(z0 - fz), static_cast<float>(x1 - fx),
                           static_cast<float>(z1 - fz));
    }
    if (const NeighbourShape* shape = neighbour_shape(block); shape != nullptr && shape->plain().has_boxes != 0) {
        int32_t turns = 0;
        if (state::turns(content_, block)) {
            const Text state = raw();
            turns = state::quarter_turns(content_, block, view(state));
        }
        int32_t neighbours[NeighbourShape::MOST_ATOMS];
        for (int32_t a = 0; a < shape->plain().atom_count; a++) {
            const auto [dx, dy, dz] = shape->place(a, turns);
            neighbours[a] = cells.block(x + dx, y + dy, z + dz);
        }
        return in_cell(shape->boxes(mask(*shape, neighbours), turns));
    }
    return b->height;
}

}  // namespace stonebreak
