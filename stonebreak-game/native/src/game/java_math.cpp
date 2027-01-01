// After the JDK's FdLibm.java, which is fdlibm (Copyright (C) 1993 by Sun Microsystems, Inc. All rights reserved. Permission to use, copy, modify, and
// distribute this software is freely granted, provided that this notice is preserved).
#include "game/java_math.hpp"

#include "game/java.hpp"

#include <algorithm>
#include <bit>
#include <charconv>
#include <utility>

namespace stonebreak::java {

namespace {

int32_t high(double x) { return static_cast<int32_t>(std::bit_cast<uint64_t>(x) >> 32); }
uint32_t low(double x) { return static_cast<uint32_t>(std::bit_cast<uint64_t>(x)); }
double from(int32_t hi, uint32_t lo) { return std::bit_cast<double>(static_cast<uint64_t>(static_cast<uint32_t>(hi)) << 32 | lo); }
double with_high(double x, int32_t hi) { return from(hi, low(x)); }
constexpr int32_t NO_SIGN = 0x7fffffff;

double kernel_sin(double x, double y, bool tail) {
    constexpr double S1 = -0x1.5555555555549p-3, S2 = 0x1.111111110f8a6p-7, S3 = -0x1.a01a019c161d5p-13, S4 = 0x1.71de357b1fe7dp-19,
                     S5 = -0x1.ae5e68a2b9cebp-26, S6 = 0x1.5d93a5acfd57cp-33;
    if ((high(x) & NO_SIGN) < 0x3e400000) return x;  // |x| < 2^-27
    const double z = x * x;
    const double v = z * x;
    const double r = S2 + z * (S3 + z * (S4 + z * (S5 + z * S6)));
    return tail ? x - ((z * (0.5 * y - v * r) - y) - v * S1) : x + v * (S1 + z * r);
}

double kernel_cos(double x, double y) {
    constexpr double C1 = 0x1.555555555554cp-5, C2 = -0x1.6c16c16c15177p-10, C3 = 0x1.a01a019cb159p-16, C4 = -0x1.27e4f809c52adp-22,
                     C5 = 0x1.1ee9ebdb4b1c4p-29, C6 = -0x1.8fae9be8838d4p-37;
    const int32_t ix = high(x) & NO_SIGN;
    if (ix < 0x3e400000) return 1.0;
    const double z = x * x;
    const double r = z * (C1 + z * (C2 + z * (C3 + z * (C4 + z * (C5 + z * C6)))));
    if (ix < 0x3FD33333) return 1.0 - (0.5 * z - (z * r - x * y));
    const double qx = ix > 0x3fe90000 ? 0.28125 : from(ix - 0x00200000, 0);
    const double hz = 0.5 * z - qx;
    const double a = 1.0 - qx;
    return a - (hz - (z * r - x * y));
}

constexpr int32_t NPIO2_HIGH[32] = {
    0x3FF921FB, 0x400921FB, 0x4012D97C, 0x401921FB, 0x401F6A7A, 0x4022D97C, 0x4025FDBB, 0x402921FB, 0x402C463A, 0x402F6A7A, 0x4031475C,
    0x4032D97C, 0x40346B9C, 0x4035FDBB, 0x40378FDB, 0x403921FB, 0x403AB41B, 0x403C463A, 0x403DD85A, 0x403F6A7A, 0x40407E4C, 0x4041475C,
    0x4042106C, 0x4042D97C, 0x4043A28C, 0x40446B9C, 0x404534AC, 0x4045FDBB, 0x4046C6CB, 0x40478FDB, 0x404858EB, 0x404921FB};

// x less its quarter turns, as a sum of two; for pi/4 < |x| <= 2^19 pi/2. Returns the quarter turns.
int32_t reduce(double x, double y[2]) {
    constexpr double INVPIO2 = 0x1.45f306dc9c883p-1, PIO2_1 = 0x1.921fb544p0, PIO2_1T = 0x1.0b4611a626331p-34, PIO2_2 = 0x1.0b4611a6p-34,
                     PIO2_2T = 0x1.3198a2e037073p-69, PIO2_3 = 0x1.3198a2ep-69, PIO2_3T = 0x1.b839a252049c1p-104;
    const int32_t hx = high(x), ix = hx & NO_SIGN;
    if (ix < 0x4002d97c) {  // one quarter turn
        const double sign = hx > 0 ? 1.0 : -1.0;
        double z = x - sign * PIO2_1;
        const bool close = ix == 0x3ff921fb;  // to pi/2 itself: more digits of it
        if (close) z -= sign * PIO2_2;
        const double t = sign * (close ? PIO2_2T : PIO2_1T);
        y[0] = z - t;
        y[1] = (z - y[0]) - t;
        return hx > 0 ? 1 : -1;
    }
    double t = std::abs(x);
    const auto n = static_cast<int32_t>(t * INVPIO2 + 0.5);
    const double fn = n;
    double r = t - fn * PIO2_1;
    double w = fn * PIO2_1T;
    y[0] = r - w;
    if (n >= 32 || ix == NPIO2_HIGH[n - 1]) {
        const int32_t j = ix >> 20;
        if (j - ((high(y[0]) >> 20) & 0x7ff) > 16) {
            t = r;
            w = fn * PIO2_2;
            r = t - w;
            w = fn * PIO2_2T - ((t - r) - w);
            y[0] = r - w;
            if (j - ((high(y[0]) >> 20) & 0x7ff) > 49) {
                t = r;
                w = fn * PIO2_3;
                r = t - w;
                w = fn * PIO2_3T - ((t - r) - w);
                y[0] = r - w;
            }
        }
    }
    y[1] = (r - y[0]) - w;
    if (hx >= 0) return n;
    y[0] = -y[0];
    y[1] = -y[1];
    return -n;
}

constexpr int32_t SMALL = 0x3fe921fb, MEDIUM = 0x413921fb;

}  // namespace

double sin(double x) {
    const int32_t ix = high(x) & NO_SIGN;
    if (ix <= SMALL) return kernel_sin(x, 0, false);
    if (ix > MEDIUM) return std::sin(x);
    double y[2];
    switch (reduce(x, y) & 3) {
        case 0: return kernel_sin(y[0], y[1], true);
        case 1: return kernel_cos(y[0], y[1]);
        case 2: return -kernel_sin(y[0], y[1], true);
        default: return -kernel_cos(y[0], y[1]);
    }
}

double cos(double x) {
    const int32_t ix = high(x) & NO_SIGN;
    if (ix <= SMALL) return kernel_cos(x, 0);
    if (ix > MEDIUM) return std::cos(x);
    double y[2];
    switch (reduce(x, y) & 3) {
        case 0: return kernel_cos(y[0], y[1]);
        case 1: return -kernel_sin(y[0], y[1], true);
        case 2: return -kernel_cos(y[0], y[1]);
        default: return kernel_sin(y[0], y[1], true);
    }
}

double exp(double x) {
    constexpr double LN2_HI = 0x1.62e42feep-1, LN2_LO = 0x1.a39ef35793c76p-33, INVLN2 = 0x1.71547652b82fep0, P1 = 0x1.555555555553ep-3,
                     P2 = -0x1.6c16c16bebd93p-9, P3 = 0x1.1566aaf25de2cp-14, P4 = -0x1.bbd41c5d26bf1p-20, P5 = 0x1.6376972bea4d0p-25;
    if (x != x) return x;
    if (x > 0x1.62e42fefa39efp9) return std::numeric_limits<double>::infinity();
    if (x < -0x1.74910d52d3051p9) return 0;
    const bool negative = std::signbit(x);
    const int32_t hx = high(x) & NO_SIGN;
    double hi = 0, lo = 0;
    int32_t k = 0;
    if (hx > 0x3fd62e42) {
        if (hx < 0x3FF0A2B2) {
            hi = negative ? x + LN2_HI : x - LN2_HI;
            lo = negative ? -LN2_LO : LN2_LO;
            k = negative ? -1 : 1;
        } else {
            k = static_cast<int32_t>(INVLN2 * x + (negative ? -0.5 : 0.5));
            hi = x - k * LN2_HI;
            lo = k * LN2_LO;
        }
        x = hi - lo;
    } else if (hx < 0x3e300000) {
        return 1.0 + x;
    }
    const double t = x * x;
    const double c = x - t * (P1 + t * (P2 + t * (P3 + t * (P4 + t * P5))));
    if (k == 0) return 1.0 - ((x * c) / (c - 2.0) - x);
    const double y = 1.0 - ((lo - (x * c) / (2.0 - c)) - hi);
    if (k >= -1021) return with_high(y, static_cast<int32_t>(static_cast<uint32_t>(high(y)) + (static_cast<uint32_t>(k) << 20)));
    return with_high(y, static_cast<int32_t>(static_cast<uint32_t>(high(y)) + (static_cast<uint32_t>(k + 1000) << 20))) * 0x1.0p-1000;
}

namespace {

double atan(double x) {
    constexpr double HIGH[] = {4.63647609000806093515e-01, 7.85398163397448278999e-01, 9.82793723247329054082e-01, 1.57079632679489655800e+00};
    constexpr double LOW[] = {2.26987774529616870924e-17, 3.06161699786838301793e-17, 1.39033110312309984516e-17, 6.12323399573676603587e-17};
    constexpr double T[] = {3.33333333333329318027e-01,  -1.99999999998764832476e-01, 1.42857142725034663711e-01,  -1.11111104054623557880e-01,
                            9.09088713343650656196e-02,  -7.69187620504482999495e-02, 6.66107313738753120669e-02,  -5.83357013379057348645e-02,
                            4.97687799461593236017e-02,  -3.65315727442169155270e-02, 1.62858201153657823623e-02};
    const int32_t hx = high(x), ix = hx & NO_SIGN;
    if (ix >= 0x44100000) {  // |x| >= 2^66
        if (x != x) return x + x;
        return hx > 0 ? HIGH[3] + LOW[3] : -HIGH[3] - LOW[3];
    }
    int id = -1;
    if (ix < 0x3fdc0000) {  // |x| < 0.4375
        if (ix < 0x3e200000) return x;
    } else {
        x = std::abs(x);
        if (ix < 0x3ff30000) {
            if (ix < 0x3fe60000) {
                id = 0;
                x = (2.0 * x - 1.0) / (2.0 + x);
            } else {
                id = 1;
                x = (x - 1.0) / (x + 1.0);
            }
        } else if (ix < 0x40038000) {
            id = 2;
            x = (x - 1.5) / (1.0 + 1.5 * x);
        } else {
            id = 3;
            x = -1.0 / x;
        }
    }
    const double z = x * x, w = z * z;
    const double s1 = z * (T[0] + w * (T[2] + w * (T[4] + w * (T[6] + w * (T[8] + w * T[10])))));
    const double s2 = w * (T[1] + w * (T[3] + w * (T[5] + w * (T[7] + w * T[9]))));
    if (id < 0) return x - x * (s1 + s2);
    const double r = HIGH[id] - ((x * (s1 + s2) - LOW[id]) - x);
    return hx < 0 ? -r : r;
}

}  // namespace

double atan2(double y, double x) {
    constexpr double TINY = 1.0e-300, PI = 0x1.921fb54442d18p1, PI_2 = 0x1.921fb54442d18p0, PI_4 = 0x1.921fb54442d18p-1, PI_LOW = 1.2246467991473531772E-16;
    if (x != x || y != y) return x + y;
    const int32_t hx = high(x), ix = hx & NO_SIGN, hy = high(y), iy = hy & NO_SIGN;
    const uint32_t lx = low(x), ly = low(y);
    if (((static_cast<uint32_t>(hx) - 0x3ff00000U) | lx) == 0) return atan(y);
    const int m = (hy < 0 ? 1 : 0) | (hx < 0 ? 2 : 0);
    if ((static_cast<uint32_t>(iy) | ly) == 0) return m < 2 ? y : m == 2 ? PI + TINY : -PI - TINY;
    if ((static_cast<uint32_t>(ix) | lx) == 0) return hy < 0 ? -PI_2 - TINY : PI_2 + TINY;
    if (ix == 0x7ff00000) {
        const double r = iy == 0x7ff00000 ? (m < 2 ? PI_4 : 3.0 * PI_4) : (m < 2 ? 0.0 : PI);
        return (m & 1) == 0 ? r + (r == 0 ? 0.0 : TINY) : -r - (r == 0 ? 0.0 : TINY);
    }
    if (iy == 0x7ff00000) return hy < 0 ? -PI_2 - TINY : PI_2 + TINY;
    const int32_t k = (iy - ix) >> 20;
    const double z = k > 60 ? PI_2 + 0.5 * PI_LOW : hx < 0 && k < -60 ? 0.0 : atan(std::abs(y / x));
    switch (m) {
        case 0: return z;
        case 1: return -z;
        case 2: return PI - (z - PI_LOW);
        default: return (z - PI_LOW) - PI;
    }
}

double acos(double x) {
    constexpr double PIO2_HI = 0x1.921fb54442d18p0, PIO2_LO = 0x1.1a62633145c07p-54, PI = 0x1.921fb54442d18p1;
    constexpr double PS0 = 0x1.5555555555555p-3, PS1 = -0x1.4d61203eb6f7dp-2, PS2 = 0x1.9c1550e884455p-3, PS3 = -0x1.48228b5688f3bp-5,
                     PS4 = 0x1.9efe07501b288p-11, PS5 = 0x1.23de10dfdf709p-15, QS1 = -0x1.33a271c8a2d4bp1, QS2 = 0x1.02ae59c598ac8p1,
                     QS3 = -0x1.6066c1b8d0159p-1, QS4 = 0x1.3b8c5b12e9282p-4;
    const auto ratio = [](double z) {
        const double p = z * (PS0 + z * (PS1 + z * (PS2 + z * (PS3 + z * (PS4 + z * PS5)))));
        const double q = 1.0 + z * (QS1 + z * (QS2 + z * (QS3 + z * QS4)));
        return p / q;
    };
    const int32_t hx = high(x), ix = hx & NO_SIGN;
    if (ix >= 0x3ff00000) {  // |x| >= 1
        if (((ix - 0x3ff00000) | static_cast<int32_t>(low(x))) == 0) return hx > 0 ? 0.0 : PI + 2.0 * PIO2_LO;
        return (x - x) / (x - x);
    }
    if (ix < 0x3fe00000) {  // |x| < 0.5
        if (ix <= 0x3c600000) return PIO2_HI + PIO2_LO;
        return PIO2_HI - (x - (PIO2_LO - x * ratio(x * x)));
    }
    if (hx < 0) {
        const double z = (1.0 + x) * 0.5, s = std::sqrt(z);
        const double w = ratio(z) * s - PIO2_LO;
        return PI - 2.0 * (s + w);
    }
    const double z = (1.0 - x) * 0.5, s = std::sqrt(z);
    const double df = from(high(s), 0);
    const double c = (z - df * df) / (s + df);
    const double w = ratio(z) * s + c;
    return 2.0 * (df + w);
}

double hypot(double x, double y) {
    double a = std::abs(x), b = std::abs(y);
    if (!std::isfinite(a) || !std::isfinite(b)) return std::isinf(a) || std::isinf(b) ? std::numeric_limits<double>::infinity() : a + b;
    if (b > a) std::swap(a, b);
    int32_t ha = high(a), hb = high(b);
    if (ha - hb > 0x3c00000) return a + b;
    int32_t k = 0;
    if (a > 0x1.00000ffffffffp500) {
        ha -= 0x25800000;
        hb -= 0x25800000;
        a *= 0x1.0p-600;
        b *= 0x1.0p-600;
        k += 600;
    }
    if (b < 0x1.0p-500) {
        if (b < std::numeric_limits<double>::min()) {
            if (b == 0) return a;
            b *= 0x1.0p1022;  // ha and hb stay as they were, as in the JDK
            a *= 0x1.0p1022;
            k -= 1022;
        } else {
            ha += 0x25800000;
            hb += 0x25800000;
            a *= 0x1.0p+600;
            b *= 0x1.0p+600;
            k -= 600;
        }
    }
    double w = a - b;
    if (w > b) {
        const double t1 = from(ha, 0);
        const double t2 = a - t1;
        w = std::sqrt(t1 * t1 - (b * (-b) - t2 * (a + t1)));
    } else {
        a = a + a;
        const double y1 = from(hb, 0);
        const double y2 = b - y1;
        const double t1 = from(ha + 0x00100000, 0);
        const double t2 = a - t1;
        w = std::sqrt(t1 * y1 - (w * (-w) - (t1 * y2 + t2 * b)));
    }
    return k != 0 ? std::ldexp(1.0, k) * w : w;
}

std::optional<double> parse_double(std::string_view s) {
    s = trim(s);
    bool negative = false;
    if (!s.empty() && (s.front() == '+' || s.front() == '-')) {
        negative = s.front() == '-';
        s.remove_prefix(1);
    }
    double v = 0;
    if (s == "NaN") return std::numeric_limits<double>::quiet_NaN();
    if (s == "Infinity") {
        v = std::numeric_limits<double>::infinity();
    } else {
        if (!s.empty() && std::string_view("fFdD").find(s.back()) != std::string_view::npos) s.remove_suffix(1);
        if (s.empty() || s.find_first_not_of("0123456789.eE+-") != std::string_view::npos || s.front() == '-') return std::nullopt;
        const auto [end, error] = std::from_chars(s.data(), s.data() + s.size(), v);
        if (error == std::errc::invalid_argument || end != s.data() + s.size()) return std::nullopt;
        if (error == std::errc::result_out_of_range) {  // too large or too small: by where its first digit stands
            const std::string_view digits = s.substr(0, s.find_first_of("eE"));
            const size_t first = digits.find_first_of("123456789"), point = std::min(digits.find('.'), digits.size());
            const bool small = digits.size() < s.size() ? s.find('-') != std::string_view::npos : first > point;
            v = small ? 0 : std::numeric_limits<double>::infinity();
        }
    }
    return negative ? -v : v;
}

}  // namespace stonebreak::java
