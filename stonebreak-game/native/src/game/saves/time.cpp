#include "game/saves/time.hpp"

#include "game/error.hpp"

#include <chrono>
#include <cstdio>
#include <ctime>

namespace stonebreak::saves {

namespace {

constexpr int64_t kDay = 86400;
constexpr int64_t kLastYear = 999999999;

// Days since 1970-01-01 in the Gregorian calendar, and back (Howard Hinnant's).
int64_t days_of(int64_t year, int64_t month, int64_t day) {
    const int64_t y = month <= 2 ? year - 1 : year;
    const int64_t era = (y >= 0 ? y : y - 399) / 400;
    const int64_t of_era = y - era * 400;
    const int64_t of_year = (153 * (month + (month > 2 ? -3 : 9)) + 2) / 5 + day - 1;
    return era * 146097 + of_era * 365 + of_era / 4 - of_era / 100 + of_year - 719468;
}

struct Date {
    int64_t year, month, day;
};

Date date_of(int64_t days) {
    days += 719468;
    const int64_t era = (days >= 0 ? days : days - 146096) / 146097;
    const int64_t of_era = days - era * 146097;
    const int64_t year = (of_era - of_era / 1460 + of_era / 36524 - of_era / 146096) / 365;
    const int64_t of_year = of_era - (365 * year + year / 4 - year / 100);
    const int64_t m = (5 * of_year + 2) / 153;
    const int64_t month = m < 10 ? m + 3 : m - 9;
    return {year + era * 400 + (month <= 2 ? 1 : 0), month, of_year - (153 * m + 2) / 5 + 1};
}

int64_t days_in(int64_t year, int64_t month) {
    if (month == 2) return year % 4 == 0 && (year % 100 != 0 || year % 400 == 0) ? 29 : 28;
    return month == 4 || month == 6 || month == 9 || month == 11 ? 30 : 31;
}

class Reader {
public:
    explicit Reader(std::string_view text) : all_(text), left_(text) {}

    LocalTime read() {
        const int64_t year = this->year();
        expect('-');
        const int64_t month = two(1, 12);
        expect('-');
        const int64_t day = two(1, 31);
        if (day > days_in(year, month)) fail();
        if (!take('T') && !take('t')) fail();
        const int64_t hour = two(0, 23);
        expect(':');
        const int64_t minute = two(0, 59);
        int64_t second = 0, nano = 0;
        if (take(':')) {
            second = two(0, 59);
            if (take('.')) {
                int64_t unit = 100000000;
                for (; unit > 0 && digit(); unit /= 10) nano += next() * unit;
            }
        }
        if (!left_.empty()) fail();
        return {days_of(year, month, day) * kDay + hour * 3600 + minute * 60 + second, static_cast<int32_t>(nano)};
    }

private:
    [[noreturn]] void fail() const { throw Error("Text '" + std::string(all_) + "' could not be parsed"); }

    bool digit() const { return !left_.empty() && left_.front() >= '0' && left_.front() <= '9'; }
    int64_t next() {
        const int64_t v = left_.front() - '0';
        left_.remove_prefix(1);
        return v;
    }
    bool take(char c) {
        if (!left_.starts_with(c)) return false;
        left_.remove_prefix(1);
        return true;
    }
    void expect(char c) {
        if (!take(c)) fail();
    }

    int64_t two(int64_t least, int64_t most) {
        int64_t v = 0;
        for (int i = 0; i < 2; i++) {
            if (!digit()) fail();
            v = v * 10 + next();
        }
        if (v < least || v > most) fail();
        return v;
    }

    // Four digits; more only with a sign, and a plus only with more.
    int64_t year() {
        const bool minus = take('-');
        const bool plus = !minus && take('+');
        int64_t v = 0;
        int digits = 0;
        for (; digits < 10 && digit(); digits++) v = v * 10 + next();
        if (digits < 4 || (minus && v == 0) || (plus && digits == 4) || (!minus && !plus && digits > 4) || v > kLastYear) fail();
        return minus ? -v : v;
    }

    std::string_view all_;
    std::string_view left_;
};

}  // namespace

LocalTime LocalTime::read(std::string_view text) { return Reader(text).read(); }

LocalTime LocalTime::now() {
    const int64_t micros = std::chrono::duration_cast<std::chrono::microseconds>(std::chrono::system_clock::now().time_since_epoch()).count();
    const auto seconds = static_cast<std::time_t>(micros / 1'000'000);
    std::tm local{};
#if defined(_WIN32)
    localtime_s(&local, &seconds);
#else
    localtime_r(&seconds, &local);
#endif
    const int64_t days = days_of(local.tm_year + 1900, local.tm_mon + 1, local.tm_mday);
    return {days * kDay + local.tm_hour * 3600 + local.tm_min * 60 + local.tm_sec, static_cast<int32_t>(micros % 1'000'000 * 1000)};
}

std::string LocalTime::text() const {
    const int64_t days = (second >= 0 ? second : second - (kDay - 1)) / kDay;
    const int64_t of_day = second - days * kDay;
    const Date d = date_of(days);
    char out[64];
    std::snprintf(out, sizeof out, "%s%04lld-%02d-%02dT%02d:%02d:%02d", d.year > 9999 ? "+" : d.year < 0 ? "-" : "", static_cast<long long>(d.year < 0 ? -d.year : d.year),
                  static_cast<int>(d.month), static_cast<int>(d.day), static_cast<int>(of_day / 3600), static_cast<int>(of_day / 60 % 60), static_cast<int>(of_day % 60));
    std::string s = out;
    if (nano > 0) {
        std::snprintf(out, sizeof out, ".%09d", nano);
        s += out;
        s.erase(s.find_last_not_of('0') + 1);
    }
    return s;
}

}  // namespace stonebreak::saves
