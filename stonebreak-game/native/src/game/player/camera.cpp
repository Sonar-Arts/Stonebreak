#include "game/player/player.hpp"

#include "game/java_math.hpp"

#include <algorithm>
#include <cmath>
#include <limits>

namespace stonebreak::player {

namespace {

constexpr float kYaw = -90.0f, kMostPitch = 89.0f;
constexpr Vec3f kUp = {0, 1, 0};

double radians(float degrees) { return static_cast<double>(degrees) * 0.017453292519943295; }
float finite(float v) { return std::isfinite(v) ? v : 0.0f; }

void aim_own(sbg_camera& c) {
    const double yaw = radians(c.yaw), pitch = radians(c.pitch);
    const Vec3f front = Vec3f{static_cast<float>(java::cos(yaw) * java::cos(pitch)), static_cast<float>(java::sin(pitch)),
                              static_cast<float>(java::sin(yaw) * java::cos(pitch))}.normalized();
    const Vec3f right = front.cross(kUp).normalized();
    put(front, c.own.front);
    put(right, c.own.right);
    put(right.cross(front).normalized(), c.own.up);
}

using Columns = float[4][4];

// m * the rotation that takes column `a` toward column `b`.
void turn_columns(Columns& m, size_t a, size_t b, float angle) {
    const float sin = sin_of(angle), cos = cos_from_sin(sin, angle);
    for (size_t row = 0; row < 4; row++) {
        const float va = m[a][row], vb = m[b][row];
        m[a][row] = va * cos + vb * sin;
        m[b][row] = va * -sin + vb * cos;
    }
}

}  // namespace

void reset(sbg_camera& c) {
    c.yaw = kYaw;
    c.pitch = 0;
    c.shake[0] = c.shake[1] = c.shake[2] = 0;
    aim_own(c);
}

void look(sbg_camera& c, float yaw, float pitch) {
    c.yaw = yaw;
    c.pitch = java::max(-kMostPitch, java::min(kMostPitch, pitch));
    aim_own(c);
}

void turn(sbg_camera& c, float yaw, float pitch) {
    if (c.cinematic != 0) return;
    look(c, c.yaw + yaw, c.pitch + pitch);
}

void shake(sbg_camera& c, float yaw, float pitch, float roll) {
    c.shake[0] = finite(yaw);
    c.shake[1] = finite(pitch);
    c.shake[2] = finite(roll);
}

void shoot(sbg_camera& c, const Vec3d& eye, const Vec3d& target, float roll) {
    auto front = static_cast<Vec3f>(target - eye);
    if (front.length_squared() < 1.0e-10f) {
        front = vec(c.scene.front);
        if (front == Vec3f{}) front = {0, 0, -1};  // the first shot
    }
    front = front.normalized();
    Vec3f right = front.cross(kUp);
    if (right.length_squared() < 1.0e-8f) right = {1, 0, 0};  // straight up or down
    right = right.normalized();
    Vec3f up = right.cross(front).normalized();
    if (roll != 0) {
        const auto angle = static_cast<float>(radians(roll));
        right = turned_about(right, angle, front);
        up = turned_about(up, angle, front);
    }
    c.scene.x = eye.x;
    c.scene.y = eye.y;
    c.scene.z = eye.z;
    put(front, c.scene.front);
    put(right, c.scene.right);
    put(up, c.scene.up);
    c.cinematic = 1;
}

void matrix(const sbg_camera& c, const Vec3f& eye, bool shaken, float out[16]) {
    const sbg_view& v = view(c);
    const Vec3f target = eye + vec(v.front), above = vec(v.up);
    const auto unit = [](const Vec3f& a) {  // this one sums from the front
        return a * (1.0f / static_cast<float>(std::sqrt(static_cast<double>(a.x * a.x + a.y * a.y + a.z * a.z))));
    };
    const auto cross = [](const Vec3f& a, const Vec3f& b) { return Vec3f{a.y * b.z - a.z * b.y, a.z * b.x - a.x * b.z, a.x * b.y - a.y * b.x}; };
    const auto along = [&](const Vec3f& a) { return -(a.x * eye.x + a.y * eye.y + a.z * eye.z); };
    const Vec3f back = unit(eye - target);
    const Vec3f left = unit(cross(above, back));
    const Vec3f up = cross(back, left);
    const Columns seen = {{left.x, up.x, back.x, 0}, {left.y, up.y, back.y, 0}, {left.z, up.z, back.z, 0}, {along(left), along(up), along(back), 1}};
    if (!shaken || c.cinematic != 0 || (c.shake[0] == 0 && c.shake[1] == 0 && c.shake[2] == 0)) {
        std::copy_n(&seen[0][0], 16, out);
        return;
    }
    Columns m = {};
    const float roll = static_cast<float>(radians(c.shake[2])), s = sin_of(roll), k = cos_from_sin(s, roll);
    m[0][0] = k;
    m[0][1] = s;
    m[1][0] = -s;
    m[1][1] = k;
    m[2][2] = m[3][3] = 1;
    turn_columns(m, 1, 2, static_cast<float>(radians(-c.shake[1])));
    turn_columns(m, 2, 0, static_cast<float>(radians(c.shake[0])));
    for (size_t column = 0; column < 4; column++) {
        for (size_t row = 0; row < 4; row++) {
            const float sum = m[0][row] * seen[column][0] + m[1][row] * seen[column][1] + m[2][row] * seen[column][2];
            out[column * 4 + row] = column == 3 ? sum + m[3][row] : sum;
        }
    }
}

Vec3f heading(const sbg_camera& c, int32_t keys) {
    const sbg_view& v = view(c);
    const Vec3f front = {v.front[0], 0, v.front[2]}, right = {v.right[0], 0, v.right[2]};
    Vec3f to;
    if ((keys & SBG_KEY_FORWARD) != 0) to = to + front;
    if ((keys & SBG_KEY_BACKWARD) != 0) to = to - front;
    if ((keys & SBG_KEY_RIGHT) != 0) to = to + right;
    if ((keys & SBG_KEY_LEFT) != 0) to = to - right;
    return to.length_squared() > 0.0001f ? to.normalized() : Vec3f{};
}

void see(const sbg_player& p, sbg_camera& c, cp_world* physics, float eye_height, float drop, bool from_behind) {
    Vec3d at = {p.x, p.y - static_cast<double>(drop) + static_cast<double>(eye_height), p.z};
    if (from_behind) {
        const Vec3f offset = vec(view(c).front) * -4.0f + Vec3f{0, 0.5f, 0};
        const float wanted = offset.length();
        const Vec3f back = offset.normalized();
        const float free = length(physics, at, back, wanted, SBG_RAY_SIGHT);
        const float far = free == std::numeric_limits<float>::max() ? wanted : java::max(0.5f, free - 0.3f);
        at = at + static_cast<Vec3d>(back * far);
    }
    c.own.x = at.x;
    c.own.y = at.y;
    c.own.z = at.z;
}

}  // namespace stonebreak::player
