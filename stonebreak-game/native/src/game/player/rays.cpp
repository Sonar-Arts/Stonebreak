#include "game/player/player.hpp"

#include "game/java_math.hpp"

#include <array>
#include <cmath>
#include <limits>

namespace stonebreak::player {

namespace {

constexpr float kFar = std::numeric_limits<float>::max();
constexpr int32_t kMostLeaves = 64;  // a forest is not transparent forever
constexpr double kMiddle = 0.5;      // where two halves of a cell meet

struct Stops {
    uint32_t mask;
    uint32_t fluids;
};
Stops stops(int32_t what) {
    switch (what) {
        case SBG_RAY_PICK: return {SBG_STOPS_PICK, 0};
        case SBG_RAY_BUCKET: return {uint32_t{SBG_STOPS_PICK} | uint32_t{SBG_BODY_DOOR_CELL}, SBG_FLUID_WATER};
        case SBG_RAY_SIGHT: return {SBG_STOPS_SIGHT, 0};
        case SBG_RAY_SHOT: return {SBG_STOPS_SHOT, 0};
        default: throw Error("no such ray");
    }
}

// How far along the ray it leaves a cell.
double leaves_cell(const Vec3d& from, const Vec3f& direction, const int64_t cell[3]) {
    const double o[3] = {from.x, from.y, from.z};
    const float d[3] = {direction.x, direction.y, direction.z};
    double exit = std::numeric_limits<double>::max();
    for (size_t i = 0; i < 3; i++) {
        if (d[i] > 1e-6f) {
            exit = std::min(exit, (static_cast<double>(cell[i] + 1) - o[i]) / static_cast<double>(d[i]));
        } else if (d[i] < -1e-6f) {
            exit = std::min(exit, (static_cast<double>(cell[i]) - o[i]) / static_cast<double>(d[i]));
        }
    }
    return std::max(0.0, exit);
}

}  // namespace

// 25 bits of x, 12 of y, 26 of z, each with its sign, and the highest bit.
uint64_t owner_of(int32_t x, int32_t y, int32_t z) {
    const auto part = [](int32_t v, int bits) { return uint64_t{static_cast<uint32_t>(v) & ((1U << bits) - 1)}; };
    return uint64_t{1} << 63 | part(x, 25) << 38 | part(y, 12) << 26 | part(z, 26);
}

std::array<int32_t, 3> block_of(uint64_t owner) {
    const auto part = [&](int shift, int bits) {
        const auto low = static_cast<uint32_t>(owner >> shift) << (32 - bits);
        return static_cast<int32_t>(low) >> (32 - bits);
    };
    return {part(38, 25), part(26, 12), part(0, 26)};
}

bool cast(cp_world* physics, const Vec3d& from, const Vec3f& direction, float most, int32_t what, sbg_ray_hit& out) {
    out = {};
    out.face = CP_FACE_NONE;
    const Stops s = stops(what);
    if (physics == nullptr) return false;
    const double origin[3] = {from.x, from.y, from.z};
    const double along[3] = {static_cast<double>(direction.x), static_cast<double>(direction.y), static_cast<double>(direction.z)};
    cp_hit h{};
    if (cp_raycast(physics, origin, along, static_cast<double>(most), s.mask, s.fluids, &h) != 1) return false;
    out.kind = h.kind;
    out.face = h.face;
    out.cell[0] = h.x;
    out.cell[1] = h.y;
    out.cell[2] = h.z;
    out.distance = h.distance;
    out.at[0] = h.px;
    out.at[1] = h.py;
    out.at[2] = h.pz;
    if (h.kind == CP_HIT_BOX && h.user != 0) {
        const auto block = block_of(h.user);
        std::copy(block.begin(), block.end(), out.block);
        out.aimed = 1;
    } else {
        out.aimed = 1;
        for (size_t i = 0; i < 3; i++) {
            out.block[i] = static_cast<int32_t>(out.cell[i]);
            if (out.block[i] != out.cell[i]) out.aimed = 0;  // edits, packets and the highlight have no numbers for it
        }
    }
    return true;
}

float length(cp_world* physics, const Vec3d& from, const Vec3f& direction, float most, int32_t what) {
    sbg_ray_hit hit;
    return cast(physics, from, direction, most, what, hit) ? static_cast<float>(hit.distance) : kFar;
}

// A leaf is a block to the physics like any other, so the ray begins again behind each.
float length_through_leaves(const Content& content, const Cells& cells, cp_world* physics, const Vec3d& start, const Vec3f& direction, float most, int32_t what) {
    const float size = direction.length();
    if (size < 1e-6f) return kFar;
    const Vec3f unit = direction * (1.0f / size);
    Vec3d from = start;
    float gone = 0;
    for (int32_t leaves = 0; leaves < kMostLeaves && gone < most; leaves++) {
        sbg_ray_hit hit;
        if (!cast(physics, from, unit, most - gone, what, hit)) return kFar;
        if (hit.kind != CP_HIT_CELL || (content.rules(cells.block(hit.cell[0], hit.cell[1], hit.cell[2])) & SBG_LEAVES) == 0) {
            return gone + static_cast<float>(hit.distance);
        }
        gone += static_cast<float>(leaves_cell(from, unit, hit.cell)) + 1e-4f;
        from = static_cast<Vec3d>(unit) * static_cast<double>(gone) + start;
    }
    return gone < most ? gone : kFar;
}

std::optional<std::array<int32_t, 3>> beside(const sbg_ray_hit& hit) {
    if (hit.kind != CP_HIT_CELL || hit.face == CP_FACE_NONE || hit.aimed == 0) return std::nullopt;
    std::array<int32_t, 3> at = {hit.block[0], hit.block[1], hit.block[2]};
    at[static_cast<size_t>(hit.face / 2)] += hit.face % 2 == 0 ? -1 : 1;
    return at;
}

bool hits_open_side(const sbg_ray_hit& hit, const sbg_half& half) { return hit.kind == CP_HIT_CELL && hit.face == half.axis * 2 + (half.low != 0 ? 1 : 0); }

bool hits_high(const sbg_ray_hit& hit, int32_t axis) {
    double at = hit.at[static_cast<size_t>(axis)];
    // A face along the axis belongs to what is behind it.
    if (hit.face == axis * 2) at += 1e-3;
    if (hit.face == axis * 2 + 1) at -= 1e-3;
    return at - std::floor(at) >= kMiddle;
}

Vec3f aim(const sbg_camera& camera, cp_world* physics, const Vec3d& from) {
    const sbg_view& v = view(camera);
    const Vec3d eye = {v.x, v.y, v.z};
    const Vec3f front = vec(v.front).normalized();
    const auto behind = static_cast<float>(distance(eye, from));
    if (behind < 1e-3f) return front;
    const float free = length(physics, eye, front, SBG_AIM_DISTANCE, SBG_RAY_SHOT);
    // Never at a point beside or behind where it starts: it would go off sideways.
    const float far = java::max(free == kFar ? SBG_AIM_DISTANCE : free, behind + 1.0f);
    return static_cast<Vec3f>((static_cast<Vec3d>(front) * static_cast<double>(far) + eye - from).normalized());
}

Vec3d muzzle(cp_world* physics, const Vec3d& eye, const Vec3d* tip) {
    if (tip == nullptr) return eye;
    const Vec3d way = *tip - eye;
    const double size = way.length();
    if (size < 1e-3) return eye;
    const auto direction = static_cast<Vec3f>(way * (1.0 / size));
    return static_cast<double>(length(physics, eye, direction, static_cast<float>(size), SBG_RAY_SHOT)) < size ? eye : *tip;
}

}  // namespace stonebreak::player
