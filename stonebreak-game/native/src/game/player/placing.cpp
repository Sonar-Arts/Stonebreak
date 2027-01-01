#include "game/player/placing.hpp"

#include "game/facing.hpp"
#include "game/halves.hpp"
#include "game/java_math.hpp"
#include "game/world/plants.hpp"
#include "game/world_rules.hpp"

#include <algorithm>
#include <cmath>
#include <limits>

namespace stonebreak::placing {

namespace {

constexpr std::string_view kUpperHalf = "half=top";
constexpr std::string_view kPlacedLeaf = "leaf:placed";  // it never decays
constexpr int32_t kFullOfSnow = 8;
constexpr float kHalf = SBG_PLAYER_WIDTH / 2;

Pos pos(const At& a) { return {a[0], a[1], a[2]}; }
At block_of(const sbg_ray_hit& hit) { return {hit.block[0], hit.block[1], hit.block[2]}; }
bool open(const World& w, int32_t block) { return block == w.blocks().AIR || block == w.blocks().WATER; }
bool source(const World& w, const At& at) { return World::level(w.water(pos(at))) == SBG_WATER_SOURCE; }

std::optional<sbg_half> halves_at(const World& w, const At& at) {
    const int32_t block = w.block(pos(at));
    if (!halves::fills_half(w.content(), block)) return std::nullopt;
    const Text raw = w.state(pos(at));
    return halves::of(w.content(), block, raw ? TextView(*raw) : std::nullopt);
}

// ---- where the player stands -------------------------------------------------------------------------------------------------------

struct Overlap {
    bool x, y, z;
};
Overlap overlap(const sbg_placer& who, const At& at, float height) {
    const auto meets = [](double low, double high, int32_t cell, float size) {
        return low < static_cast<double>(static_cast<float>(cell) + size) && high > static_cast<double>(static_cast<float>(cell));
    };
    constexpr auto half = static_cast<double>(kHalf);
    const double* feet = who.feet;
    return {meets(feet[0] - half, feet[0] + half, at[0], 1.0f), meets(feet[1], feet[1] + static_cast<double>(SBG_PLAYER_HEIGHT), at[1], height),
            meets(feet[2] - half, feet[2] + half, at[2], 1.0f)};
}

constexpr int32_t kAnyBlock = -1;  // one that fills its cell
bool meets_player(const Content& content, const sbg_placer& who, const At& at, int32_t block) {
    const sbg_block* b = block == kAnyBlock ? nullptr : content.block(block);
    const float height = b == nullptr ? 1.0f : block == content.blocks.SNOW ? 0.125f : b->height;
    const Overlap o = overlap(who, at, height);
    if (!o.x || !o.y || !o.z) return false;
    // In a jump one may go right under the feet.
    const auto y = static_cast<double>(at[1]);
    return who.on_ground != 0 || !(y < who.feet[1] && y >= who.feet[1] - static_cast<double>(1.5f));
}

// ---- the face that was clicked ----------------------------------------------------------------------------------------------------------

// How far along a ray it meets a plane, or -1.
float plane(const Vec3d& from, const Vec3f& direction, const Vec3d& point, const Vec3f& normal) {
    const float toward = direction.dot(normal);
    if (std::abs(toward) < 0.001f) return -1;
    const auto t = static_cast<float>(((point.x - from.x) * static_cast<double>(normal.x) + (point.y - from.y) * static_cast<double>(normal.y) +
                                       (point.z - from.z) * static_cast<double>(normal.z)) /
                                      static_cast<double>(toward));
    return t > 0.001f ? t : -1;
}

// The cell on the other side of it, whatever is in there.
std::optional<At> beside(const World& w, const sbg_placer& who, const sbg_ray_hit& hit) {
    const At at = block_of(hit);
    const int32_t block = w.block(pos(at));
    // The face of a slab, a wall or tilled ground can be inside its cell: then it is the one that was hit, not the one of the cell.
    if ((w.rules(block) & (SBG_SLAB | SBG_WALL)) != 0 || block == w.blocks().TILLED_DIRT) {
        if (const auto cell = player::beside(hit)) return cell;
    }
    struct Face {
        size_t axis;
        int32_t toward;
    };
    constexpr Face kFaces[6] = {{1, 1}, {1, -1}, {2, 1}, {2, -1}, {0, 1}, {0, -1}};
    const Vec3d eye = player::vec(who.eye);
    const Vec3f look = player::vec(who.look);
    float nearest = std::numeric_limits<float>::max();
    std::optional<At> out;
    for (const Face& f : kFaces) {
        double point[3];
        float normal[3] = {0, 0, 0};
        for (size_t i = 0; i < 3; i++) point[i] = static_cast<double>(static_cast<float>(at[i]) + 0.5f);
        point[f.axis] = static_cast<double>(f.toward > 0 ? at[f.axis] + 1 : at[f.axis]);
        normal[f.axis] = static_cast<float>(f.toward);
        const float d = plane(eye, look, player::vec(point), player::vec(normal));
        if (!(d > 0 && d < nearest)) continue;
        const Vec3d h = static_cast<Vec3d>(look) * static_cast<double>(d) + eye;
        const double met[3] = {h.x, h.y, h.z};
        bool inside = true;
        for (size_t i = 0; i < 3; i++) {
            inside = inside && (i == f.axis || (met[i] >= static_cast<double>(at[i]) && met[i] <= static_cast<double>(static_cast<float>(at[i]) + 1.0f)));
        }
        if (!inside) continue;
        nearest = d;
        out = at;
        (*out)[f.axis] += f.toward;
    }
    return out;
}

// The same, when a block can go there.
std::optional<At> free_beside(const World& w, const sbg_placer& who, const sbg_ray_hit& hit) {
    const std::optional<At> at = beside(w, who, hit);
    return at && open(w, w.block(pos(*at))) && !meets_player(w.content(), who, *at, kAnyBlock) ? at : std::nullopt;
}

// The half-empty cell that a click with a slab or a wall fills: the one that was clicked, on the side of its open half, else the one beside it. So it
// can be filled from whichever block about it is in view.
std::optional<At> open_half(const World& w, const sbg_placer& who, const sbg_ray_hit& hit, int32_t block) {
    const Content& content = w.content();
    if (!halves::fills_half(content, block)) return std::nullopt;
    const auto clicked = halves_at(w, block_of(hit));
    if (clicked && player::hits_open_side(hit, *clicked) && halves::filled(content, *clicked, block)) return block_of(hit);
    const std::optional<At> at = beside(w, who, hit);
    const auto next = at ? halves_at(w, *at) : std::nullopt;
    return next && halves::filled(content, *next, block) ? at : std::nullopt;
}

// ---- states ----------------------------------------------------------------------------------------------------------------------------

Text with_facing(const Text& state, int32_t facing) { return state::with(state ? TextView(*state) : std::nullopt, "facing", facing::name(facing)); }

int32_t spiked_wall_facing(const World& w, const At& at, const Vec3f& look) {
    int32_t around[9];
    for (int32_t dx = -1; dx <= 1; dx++) {
        for (int32_t dz = -1; dz <= 1; dz++) {
            const Pos p = {int64_t{at[0]} + dx, at[1], int64_t{at[2]} + dz};
            int32_t& facing = around[(dx + 1) * 3 + dz + 1];
            facing = SBG_NONE;
            if ((dx == 0 && dz == 0) || w.block(p) != w.blocks().PALISADE) continue;
            const Text own = w.own_state(p);
            facing = palisade::facing_of(own ? TextView(*own) : std::nullopt);
        }
    }
    return palisade::beside(look.x, look.z, around);
}

std::optional<sbg_torch> torch_on(const World& w, const At& holder, const At& at) {
    const int32_t n[3] = {at[0] - holder[0], at[1] - holder[1], at[2] - holder[2]};
    if (std::abs(n[0]) + std::abs(n[1]) + std::abs(n[2]) != 1) return std::nullopt;
    if (!torch::holder(w.content(), Cells(w.cells()), holder[0], holder[1], holder[2])) return std::nullopt;
    return torch::on(n[0], n[1], n[2]);
}

// What an item puts down; 0: nothing.
int32_t placed_by(const Content& content, int32_t item) {
    if (item == content.items.BLUEBERRY) return content.blocks.BLUEBERRY_BUSH;
    if (item == content.items.WHEAT_SEEDS) return content.blocks.WHEAT_CROP;
    const sbg_item* torch = content.item_table().object("stonebreak:torch");
    if (torch != nullptr && item == torch->number) return content.blocks.TORCH_PLACED;
    return content.block(item) != nullptr ? item : 0;
}

}  // namespace

bool bush_ground(const Content& content, int32_t block) {
    const BlockNumbers& b = content.blocks;
    return block == b.GRASS || block == b.SWAMPY_GRASS || block == b.DRY_GRASS;
}

bool fits(const World& w, const sbg_placer& who, const At& at, int32_t block) {
    const Content& content = w.content();
    const BlockNumbers& b = content.blocks;
    const Pos p = pos(at);
    const int32_t here = w.block(p), below = w.block(p.moved(0, -1, 0));
    if (is_sapling(content, block) && !is_soil(content, below)) return false;
    if (block == b.BLUEBERRY_BUSH && !bush_ground(content, below)) return false;
    if (block == b.WHEAT_CROP && !farmland::can_sow(w, p)) return false;
    if ((content.rules(block) & SBG_GROWS_IN_WATER) != 0 && !plants::can_root(w, block, p)) return false;
    if (!open(w, here) && !(block == b.SNOW && here == b.SNOW && w.snow(p) < kFullOfSnow)) return false;
    // A torch may be in the player's own cell.
    if (block != b.TORCH_PLACED && meets_player(content, who, at, block)) return false;
    if (here == b.WATER) return true;
    constexpr int32_t kAround[6][3] = {{0, 1, 0}, {0, -1, 0}, {1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}};
    if (std::ranges::any_of(kAround, [&](const auto& o) { return w.solid(w.block(p.moved(o[0], o[1], o[2]))); })) return true;
    // Nothing floats, except under who jumps.
    const Overlap o = overlap(who, at, 1);
    const auto y = static_cast<double>(at[1]);
    return who.on_ground == 0 && y < who.feet[1] && y >= who.feet[1] - static_cast<double>(3.0f) && o.x && o.z;
}

Placement place(const World& w, const sbg_placer& who, const sbg_ray_hit& hit, int32_t item) {
    const Content& content = w.content();
    const BlockNumbers& b = content.blocks;
    const int32_t block = placed_by(content, item);
    if (hit.aimed == 0 || block == 0) return {};
    const At on = block_of(hit);
    if (const auto half = open_half(w, who, hit, block)) {
        return meets_player(content, who, *half, block) ? Placement{} : Placement{SBG_PLACE_HALF, *half, block, 0, std::nullopt};
    }
    if (block == b.SNOW && w.block(pos(on)) == b.SNOW) {
        const int32_t layers = w.snow(pos(on));
        if (layers < kFullOfSnow) return {SBG_PLACE_LAYER, on, block, layers + 1, std::nullopt};
        const At above = {on[0], on[1] + 1, on[2]};
        if (w.block(pos(above)) != b.AIR || meets_player(content, who, above, block)) return {};
        return {SBG_PLACE_SNOW, above, block, 1, std::nullopt};
    }
    const std::optional<At> free = free_beside(w, who, hit);
    if (!free) return {};
    const At at = *free;
    const int32_t here = w.block(pos(at));
    const Vec3f look = player::vec(who.look);

    // How it stands goes by how the player stands and looks now: a server knows that only as it was a tick ago.
    Text state;
    if (block == b.TORCH_PLACED && item != block) {  // the block itself, which no player has, goes anywhere
        const auto made = here == b.WATER ? std::nullopt : torch_on(w, on, at);
        if (!made) return {};
        state = torch::to_state(*made);
    }
    const uint32_t rules = content.rules(block);
    if ((rules & SBG_SLAB) != 0 && (at[1] < on[1] || (at[1] == on[1] && player::hits_high(hit, 1)))) state = std::string(kUpperHalf);
    if (block == b.BLUEBERRY_BUSH) {
        if (here == b.WATER) return {};
        state = plants::bush_state({0, 0}, false);
    }
    if (block == b.WHEAT_CROP) state = plants::wheat_state(0);
    if (block == b.LIMESTONE_STALAGMITE) state = stalagmite::to_state(stalagmite::make(1, at[1] == on[1] - 1, facing::of_look(look.x, look.z)));
    if (block == b.PALISADE) state = palisade::to_state(spiked_wall_facing(w, at, look));
    if ((rules & SBG_FACES_PLACER) != 0) state = with_facing(state, state::placed_facing(content, block, look.x, look.z));
    if (block == b.OAK_DOOR) state = door::to_state(door::placed(who.feet[0], who.feet[2], at[0], at[2]));

    if (!fits(w, who, at, block)) return {};
    if (here == b.WATER && block == b.WATER) return source(w, at) ? Placement{} : Placement{SBG_PLACE_SOURCE, at, block, 0, std::nullopt};
    return {SBG_PLACE_BLOCK, at, block, 0, state};
}

Placement pour(const World& w, const sbg_placer& who, const sbg_ray_hit& hit) {
    if (hit.aimed == 0) return {};
    const int32_t water = w.blocks().WATER;
    const std::optional<At> at = w.block(pos(block_of(hit))) == water ? block_of(hit) : free_beside(w, who, hit);
    if (!at) return {};
    if (w.block(pos(*at)) != water) return {SBG_PLACE_BLOCK, *at, water, 0, std::nullopt};
    return source(w, *at) ? Placement{} : Placement{SBG_PLACE_SOURCE, *at, water, 0, std::nullopt};
}

bool scoop(const World& w, const sbg_ray_hit& hit) { return hit.aimed != 0 && w.block(pos(block_of(hit))) == w.blocks().WATER && source(w, block_of(hit)); }

Settled settle(const Content& content, const Cells& cells, const At& at, int32_t block, int32_t before, TextView proposed, const Standing& who) {
    const BlockNumbers& b = content.blocks;
    const bool fresh = block != before;
    const double yaw = static_cast<double>(who.yaw) * 0.017453292519943295;
    const auto look_x = static_cast<float>(java::cos(yaw)), look_z = static_cast<float>(java::sin(yaw));
    const auto says = [&](std::string_view prefix) { return proposed && proposed->starts_with(prefix); };
    if (proposed && proposed->empty()) proposed = std::nullopt;
    Settled out;
    const auto state = [&](std::string text) {
        out.state = std::move(text);
        out.told = true;
    };
    if (block == b.OAK_DOOR) {
        // Any of its edges may be right; it is always closed.
        state(door::to_state(says("door:") ? sbg_door{0, door::parse(proposed).facing} : door::placed(who.x, who.z, at[0], at[2])));
    }
    if (block == b.PALISADE) state(palisade::to_state(says("palisade:") ? palisade::facing_of(proposed) : facing::of_look(look_x, look_z)));
    const uint32_t rules = content.rules(block);
    if (fresh && (rules & SBG_FACES_PLACER) != 0) {
        out.facing = state::facing(proposed);
        if (out.facing == SBG_NONE) out.facing = state::placed_facing(content, block, look_x, look_z);
        out.told = true;
    }
    if (fresh && (rules & SBG_SLAB) != 0 && proposed == kUpperHalf) state(std::string(kUpperHalf));
    if (fresh && (rules & SBG_LEAVES) != 0) out.state = std::string(kPlacedLeaf);  // clients see no difference
    if (block == b.TORCH_PLACED) {
        // Only the client knows which face was clicked; whether that holds a torch is seen here. Never in water, which would wash it out again.
        const sbg_torch t = torch::parse(proposed);
        if (!proposed || before == b.WATER || !torch::supported(content, cells, at[0], at[1], at[2], t)) return {.refused = true, .state = std::nullopt};
        state(torch::to_state(t));
    }
    if (block == b.BLUEBERRY_BUSH && (before == b.WATER || !bush_ground(content, cells.block(at[0], int64_t{at[1]} - 1, at[2])))) {
        return {.refused = true, .state = std::nullopt};
    }
    if (block == b.LIMESTONE_STALAGMITE) {
        sbg_stalagmite s = says("stalagmite:") ? stalagmite::parse(proposed) : stalagmite::make(1, false, facing::of_look(look_x, look_z));
        s.size = 1;  // it grows with water
        state(stalagmite::to_state(s));
    }
    return out;
}

}  // namespace stonebreak::placing
