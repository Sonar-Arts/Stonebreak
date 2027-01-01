// Java's arithmetic where C++'s is not the same to the last bit.
//
// Math.hypot is fdlibm's in every JVM. Math.sin, cos and exp are a processor's own (HotSpot has Intel's for x86), so there is no one answer to be
// equal to: they differ from fdlibm in the last bit of the double in 3 of 100 (sin, cos) and 10 of 100 (exp) cases, and libm differs again with every
// platform. As floats they were the same in every case tried: every float a WeatherMap can give exp, and 60 million angles of the clouds' clock. So
// these are fdlibm's, the same everywhere, for what is rounded to a float afterwards.
#pragma once

#include <cmath>
#include <cstdint>
#include <limits>
#include <optional>
#include <string_view>

namespace stonebreak::java {

double sin(double x);  // up to 800,000; beyond that it is libm's
double cos(double x);
double exp(double x);
double acos(double x);  // equal to Java's
double hypot(double x, double y);
double atan2(double y, double x);  // equal to Java's: no JVM has one of its own

inline double to_radians(double degrees) { return degrees * 0.017453292519943295; }
inline double to_degrees(double radians) { return radians * 57.29577951308232; }

// Math.min and max: a NaN wins, and -0 is less than 0.
inline float min(float a, float b) {
    if (a != a) return a;
    if (a == 0 && b == 0) return std::signbit(b) ? b : a;
    return a <= b ? a : b;
}
inline float max(float a, float b) {
    if (a != a) return a;
    if (a == 0 && b == 0) return std::signbit(a) ? b : a;
    return a >= b ? a : b;
}
inline float clamp(float v, float low, float high) { return min(high, max(v, low)); }

inline int64_t to_long(double v) {  // the cast (long)
    if (v != v) return 0;
    if (v >= 0x1p63) return std::numeric_limits<int64_t>::max();
    if (v < -0x1p63) return std::numeric_limits<int64_t>::min();
    return static_cast<int64_t>(v);
}
inline int64_t floor_long(double v) { return to_long(std::floor(v)); }
// Math.floorMod and floorDiv of longs.
inline int64_t long_mod(int64_t a, int64_t b) {
    const int64_t r = a % b;
    return r != 0 && (r < 0) != (b < 0) ? r + b : r;
}
inline int64_t long_div(int64_t a, int64_t b) { return a / b - (a % b != 0 && (a < 0) != (b < 0) ? 1 : 0); }


// Double.parseDouble: blanks around it, a sign, and an f or d behind it are fine; nothing where it throws. Hexadecimal numbers are not read.
std::optional<double> parse_double(std::string_view s);

}  // namespace stonebreak::java
