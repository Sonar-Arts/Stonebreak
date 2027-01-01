// Matrices as JOML 1.10.9 computes them, to the last bit. A Matrix4f knows something of what it is (`is`), and that decides which formula it takes:
// the inverse of a camera's matrix is another one in the last bits than that of a matrix of the same numbers that nothing is known of. So whoever
// takes one from Java takes what it knows too.
#pragma once

#include "game/vec.hpp"

#include <algorithm>
#include <cmath>
#include <cstdint>

namespace stonebreak {

struct Mat4 {
    enum : int32_t { Unknown = 0, Perspective = 1, Affine = 2, Identity = 4, Translation = 8, Orthonormal = 16 };  // Matrix4fc.PROPERTY_*

    float m[16] = {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};  // m[column * 4 + row]
    int32_t is = Identity | Affine | Translation | Orthonormal;

    // What its numbers alone say.
    static Mat4 of(const float* numbers) {
        Mat4 a;
        std::copy_n(numbers, 16, a.m);
        const float* n = a.m;
        a.is = Unknown;
        if (n[3] != 0 || n[7] != 0) return a;
        if (n[11] == 0 && n[15] == 1) {
            a.is |= Affine;
            if (n[0] == 1 && n[1] == 0 && n[2] == 0 && n[4] == 0 && n[5] == 1 && n[6] == 0 && n[8] == 0 && n[9] == 0 && n[10] == 1) {
                a.is |= Translation | Orthonormal;
                if (n[12] == 0 && n[13] == 0 && n[14] == 0) a.is |= Identity;
            }
        } else if (n[1] == 0 && n[2] == 0 && n[4] == 0 && n[6] == 0 && n[8] == 0 && n[9] == 0 && n[12] == 0 && n[13] == 0 && n[15] == 0) {
            a.is |= Perspective;
        }
        return a;
    }
    static Mat4 of(const float* numbers, int32_t is) {
        Mat4 a;
        std::copy_n(numbers, 16, a.m);
        a.is = is;
        return a;
    }

    float operator()(int column, int row) const { return m[column * 4 + row]; }

    Vec3f translation() const { return {m[12], m[13], m[14]}; }

    Mat4 translated(float x, float y, float z) const {
        if ((is & Identity) != 0) {
            Mat4 t;
            t.m[12] = x, t.m[13] = y, t.m[14] = z;
            t.is = Affine | Translation | Orthonormal;
            return t;
        }
        Mat4 t = *this;
        for (int r = 0; r < 4; r++) t.m[12 + r] = m[r] * x + (m[4 + r] * y + (m[8 + r] * z + m[12 + r]));
        t.is = is & ~(Perspective | Identity);
        return t;
    }

    Mat4 scaled(float x, float y, float z) const {
        Mat4 s = *this;
        const float by[] = {x, y, z};
        for (int c = 0; c < 3; c++) {
            for (int r = 0; r < 4; r++) s.m[c * 4 + r] = (is & Identity) != 0 ? (c == r ? by[c] : 0.0f) : m[c * 4 + r] * by[c];
        }
        const bool one = std::abs(x) == 1 && std::abs(y) == 1 && std::abs(z) == 1;
        s.is = is & ~(Perspective | Identity | Translation | (one ? 0 : Orthonormal));
        return s;
    }

    // rotateXYZ of something that only moves so far.
    Mat4 turned_xyz(float x, float y, float z) const {
        const float sin_x = sin_of(x), cos_x = cos_from_sin(sin_x, x), sin_y = sin_of(y), cos_y = cos_from_sin(sin_y, y);
        const float sin_z = sin_of(z), cos_z = cos_from_sin(sin_z, z);
        const float nm01 = -sin_x * -sin_y, nm02 = cos_x * -sin_y;
        Mat4 t = *this;
        t.m[0] = cos_y * cos_z;
        t.m[1] = nm01 * cos_z + cos_x * sin_z;
        t.m[2] = nm02 * cos_z + sin_x * sin_z;
        t.m[4] = cos_y * -sin_z;
        t.m[5] = nm01 * -sin_z + cos_x * cos_z;
        t.m[6] = nm02 * -sin_z + sin_x * cos_z;
        t.m[8] = sin_y;
        t.m[9] = -sin_x * cos_y;
        t.m[10] = cos_x * cos_y;
        t.is = Affine | Orthonormal;
        return t;
    }

    Mat4 inverted() const {
        if ((is & Identity) != 0) return {};
        if ((is & Translation) != 0) {
            Mat4 t = *this;
            for (int r = 12; r < 15; r++) t.m[r] = -m[r];
            t.is = Affine | Translation | Orthonormal;
            return t;
        }
        if ((is & Orthonormal) != 0) return inverted_orthonormal();
        if ((is & Affine) != 0) return inverted_affine();
        if ((is & Perspective) != 0) return inverted_perspective();
        return inverted_any();
    }

    Vec3f moved(const Vec3f& v) const {  // transformPosition
        const auto at = [&](int r) { return m[r] * v.x + (m[4 + r] * v.y + (m[8 + r] * v.z + m[12 + r])); };
        return {at(0), at(1), at(2)};
    }

    friend Mat4 operator*(const Mat4& a, const Mat4& b) {
        if ((a.is & Identity) != 0) return b;
        if ((b.is & Identity) != 0) return a;
        if ((a.is & Translation) != 0 && (b.is & Affine) != 0) {
            Mat4 t = b;
            for (int r = 0; r < 3; r++) t.m[12 + r] = b.m[12 + r] + a.m[12 + r];
            for (int c = 0; c < 4; c++) t.m[c * 4 + 3] = a.m[c * 4 + 3];
            t.is = Affine | (b.is & Orthonormal);
            return t;
        }
        Mat4 t;
        if ((a.is & Affine) == 0 && (a.is & Perspective) != 0 && (b.is & Affine) != 0) {
            for (int c = 0; c < 4; c++) {
                t.m[c * 4] = a.m[0] * b.m[c * 4];
                t.m[c * 4 + 1] = a.m[5] * b.m[c * 4 + 1];
                t.m[c * 4 + 2] = a.m[10] * b.m[c * 4 + 2];
                t.m[c * 4 + 3] = a.m[11] * b.m[c * 4 + 2];
            }
            t.m[14] += a.m[14];
            t.is = Unknown;
            return t;
        }
        const bool affine = (b.is & Affine) != 0, both = affine && (a.is & Affine) != 0;
        for (int c = 0; c < 4; c++) {
            const float* right = b.m + c * 4;
            for (int r = 0; r < 4; r++) {
                float last = a.m[8 + r] * right[2];
                if (!affine) {
                    last += a.m[12 + r] * right[3];
                } else if (c == 3) {
                    last += a.m[12 + r];
                }
                t.m[c * 4 + r] = a.m[r] * right[0] + (a.m[4 + r] * right[1] + last);
            }
            if (both) t.m[c * 4 + 3] = a.m[c * 4 + 3];
        }
        t.is = both ? Affine | (a.is & b.is & Orthonormal) : affine ? a.is & ~(Identity | Perspective | Translation | Orthonormal) : Unknown;
        return t;
    }

    Mat4 inverted_affine() const {
        const auto& a = *this;
        const float m00 = a(0, 0), m01 = a(0, 1), m02 = a(0, 2), m10 = a(1, 0), m11 = a(1, 1), m12 = a(1, 2), m20 = a(2, 0), m21 = a(2, 1), m22 = a(2, 2);
        const float m30 = a(3, 0), m31 = a(3, 1), m32 = a(3, 2);
        const float m11m00 = m00 * m11, m10m01 = m01 * m10, m10m02 = m02 * m10, m12m00 = m00 * m12, m12m01 = m01 * m12, m11m02 = m02 * m11;
        const float det = (m11m00 - m10m01) * m22 + (m10m02 - m12m00) * m21 + (m12m01 - m11m02) * m20;
        const float s = 1.0f / det;
        const float m10m22 = m10 * m22, m10m21 = m10 * m21, m11m22 = m11 * m22, m11m20 = m11 * m20, m12m21 = m12 * m21, m12m20 = m12 * m20;
        const float m20m02 = m20 * m02, m20m01 = m20 * m01, m21m02 = m21 * m02, m21m00 = m21 * m00, m22m01 = m22 * m01, m22m00 = m22 * m00;
        Mat4 r;
        r.m[0] = (m11m22 - m12m21) * s;
        r.m[1] = (m21m02 - m22m01) * s;
        r.m[2] = (m12m01 - m11m02) * s;
        r.m[3] = 0;
        r.m[4] = (m12m20 - m10m22) * s;
        r.m[5] = (m22m00 - m20m02) * s;
        r.m[6] = (m10m02 - m12m00) * s;
        r.m[7] = 0;
        r.m[8] = (m10m21 - m11m20) * s;
        r.m[9] = (m20m01 - m21m00) * s;
        r.m[10] = (m11m00 - m10m01) * s;
        r.m[11] = 0;
        r.m[12] = (m10m22 * m31 - m10m21 * m32 + m11m20 * m32 - m11m22 * m30 + m12m21 * m30 - m12m20 * m31) * s;
        r.m[13] = (m20m02 * m31 - m20m01 * m32 + m21m00 * m32 - m21m02 * m30 + m22m01 * m30 - m22m00 * m31) * s;
        r.m[14] = (m11m02 * m30 - m12m01 * m30 + m12m00 * m31 - m10m02 * m31 + m10m01 * m32 - m11m00 * m32) * s;
        r.m[15] = 1;
        r.is = Affine;
        return r;
    }

private:
    Mat4 inverted_orthonormal() const {
        const auto& a = *this;
        Mat4 r;
        for (int c = 0; c < 3; c++) {
            for (int row = 0; row < 3; row++) r.m[c * 4 + row] = a(row, c);
            r.m[c * 4 + 3] = 0;
            r.m[12 + c] = -(a(c, 0) * m[12] + a(c, 1) * m[13] + a(c, 2) * m[14]);
        }
        r.m[15] = 1;
        r.is = Affine | Orthonormal;
        return r;
    }

    Mat4 inverted_perspective() const {
        const auto& p = *this;
        const float a = 1.0f / (p(0, 0) * p(1, 1)), l = -1.0f / (p(2, 3) * p(3, 2));
        Mat4 r;
        std::fill_n(r.m, 16, 0.0f);
        r.m[0] = p(1, 1) * a;
        r.m[5] = p(0, 0) * a;
        r.m[11] = -p(2, 3) * l;
        r.m[14] = -p(3, 2) * l;
        r.m[15] = p(2, 2) * l;
        r.is = Unknown;
        return r;
    }

    Mat4 inverted_any() const {
        const auto& q = *this;
        const float m00 = q(0, 0), m01 = q(0, 1), m02 = q(0, 2), m03 = q(0, 3), m10 = q(1, 0), m11 = q(1, 1), m12 = q(1, 2), m13 = q(1, 3);
        const float m20 = q(2, 0), m21 = q(2, 1), m22 = q(2, 2), m23 = q(2, 3), m30 = q(3, 0), m31 = q(3, 1), m32 = q(3, 2), m33 = q(3, 3);
        const float a = m00 * m11 - m01 * m10, b = m00 * m12 - m02 * m10, c = m00 * m13 - m03 * m10, d = m01 * m12 - m02 * m11;
        const float e = m01 * m13 - m03 * m11, f = m02 * m13 - m03 * m12, g = m20 * m31 - m21 * m30, h = m20 * m32 - m22 * m30;
        const float i = m20 * m33 - m23 * m30, j = m21 * m32 - m22 * m31, k = m21 * m33 - m23 * m31, l = m22 * m33 - m23 * m32;
        const float det = 1.0f / (a * l - b * k + c * j + d * i - e * h + f * g);
        Mat4 r;
        r.m[0] = (m11 * l + (-m12 * k + m13 * j)) * det;
        r.m[1] = (-m01 * l + (m02 * k + -m03 * j)) * det;
        r.m[2] = (m31 * f + (-m32 * e + m33 * d)) * det;
        r.m[3] = (-m21 * f + (m22 * e + -m23 * d)) * det;
        r.m[4] = (-m10 * l + (m12 * i + -m13 * h)) * det;
        r.m[5] = (m00 * l + (-m02 * i + m03 * h)) * det;
        r.m[6] = (-m30 * f + (m32 * c + -m33 * b)) * det;
        r.m[7] = (m20 * f + (-m22 * c + m23 * b)) * det;
        r.m[8] = (m10 * k + (-m11 * i + m13 * g)) * det;
        r.m[9] = (-m00 * k + (m01 * i + -m03 * g)) * det;
        r.m[10] = (m30 * e + (-m31 * c + m33 * a)) * det;
        r.m[11] = (-m20 * e + (m21 * c + -m23 * a)) * det;
        r.m[12] = (-m10 * j + (m11 * h + -m12 * g)) * det;
        r.m[13] = (m00 * j + (-m01 * h + m02 * g)) * det;
        r.m[14] = (-m30 * d + (m31 * b + -m32 * a)) * det;
        r.m[15] = (m20 * d + (-m21 * b + m22 * a)) * det;
        r.is = Unknown;
        return r;
    }
};

}  // namespace stonebreak
