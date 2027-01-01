// Vectors as JOML computes them, to the last bit: sums go from the back (x*x + (y*y + z*z)) and nothing is fused.
#pragma once

#include "game/java.hpp"
#include "game/java_math.hpp"

#include <cmath>
#include <numbers>

namespace stonebreak {

template <class T>
struct Vec3 {
    T x = 0, y = 0, z = 0;

    friend Vec3 operator+(const Vec3& a, const Vec3& b) { return {a.x + b.x, a.y + b.y, a.z + b.z}; }
    friend Vec3 operator-(const Vec3& a, const Vec3& b) { return {a.x - b.x, a.y - b.y, a.z - b.z}; }
    friend Vec3 operator*(const Vec3& a, T s) { return {a.x * s, a.y * s, a.z * s}; }
    friend bool operator==(const Vec3&, const Vec3&) = default;

    T dot(const Vec3& o) const { return x * o.x + (y * o.y + z * o.z); }
    Vec3 cross(const Vec3& o) const { return {y * o.z + -z * o.y, z * o.x + -x * o.z, x * o.y + -y * o.x}; }
    T length_squared() const { return dot(*this); }
    T length() const { return static_cast<T>(std::sqrt(static_cast<double>(length_squared()))); }
    // NaN for no length, as there.
    Vec3 normalized() const {
        const T scale = T(1) / static_cast<T>(std::sqrt(static_cast<double>(length_squared())));
        return *this * scale;
    }
    template <class U>
    explicit operator Vec3<U>() const { return {static_cast<U>(x), static_cast<U>(y), static_cast<U>(z)}; }
};

using Vec3d = Vec3<double>;
using Vec3f = Vec3<float>;

inline double distance_squared(const Vec3d& a, const Vec3d& b) { return (a - b).length_squared(); }
inline double distance(const Vec3d& a, const Vec3d& b) { return std::sqrt(distance_squared(a, b)); }

// JOML's sine and cosine of a float: the cosine comes from the sine.
inline float sin_of(float angle) { return static_cast<float>(java::sin(static_cast<double>(angle))); }
inline float cos_from_sin(float sin, float angle) {
    constexpr auto kHalf = static_cast<float>(std::numbers::pi * 0.5), kPi = static_cast<float>(std::numbers::pi), kTwo = static_cast<float>(std::numbers::pi * 2.0);
    const auto cos = static_cast<float>(std::sqrt(static_cast<double>(1.0f - sin * sin)));
    const float a = angle + kHalf;
    float b = a - static_cast<float>(java::to_int(static_cast<double>(a / kTwo))) * kTwo;
    if (b < 0.0f) b = kTwo + b;
    return b >= kPi ? -cos : cos;
}

// About an axis of length 1, which goes a shorter way when it is one of the three.
inline Vec3f turned_about(const Vec3f& v, float angle, const Vec3f& axis) {
    const auto whole = [](float a) { return std::abs(a) == 1.0f; };
    if (axis.y == 0 && axis.z == 0 && whole(axis.x)) {
        const float s = sin_of(axis.x * angle), c = cos_from_sin(s, axis.x * angle);
        return {v.x, v.y * c - v.z * s, v.y * s + v.z * c};
    }
    if (axis.x == 0 && axis.z == 0 && whole(axis.y)) {
        const float s = sin_of(axis.y * angle), c = cos_from_sin(s, axis.y * angle);
        return {v.x * c + v.z * s, v.y, -v.x * s + v.z * c};
    }
    if (axis.x == 0 && axis.y == 0 && whole(axis.z)) {
        const float s = sin_of(axis.z * angle), c = cos_from_sin(s, axis.z * angle);
        return {v.x * c - v.y * s, v.x * s + v.y * c, v.z};
    }
    const float half = angle * 0.5f;
    const float sin = sin_of(half);
    const float qx = axis.x * sin, qy = axis.y * sin, qz = axis.z * sin, qw = cos_from_sin(sin, half);
    const float w2 = qw * qw, x2 = qx * qx, y2 = qy * qy, z2 = qz * qz, zw = qz * qw;
    const float xy = qx * qy, xz = qx * qz, yw = qy * qw, yz = qy * qz, xw = qx * qw;
    return {(w2 + x2 - z2 - y2) * v.x + (-zw + xy - zw + xy) * v.y + (yw + xz + xz + yw) * v.z,
            (xy + zw + zw + xy) * v.x + (y2 - z2 + w2 - x2) * v.y + (yz + yz - xw - xw) * v.z,
            (xz - yw + xz - yw) * v.x + (yz + yz + xw + xw) * v.y + (z2 - y2 - x2 + w2) * v.z};
}

}  // namespace stonebreak
