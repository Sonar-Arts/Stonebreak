// The clock on the wall, as saves have it: 2026-12-31T19:30:05.25, without a zone.
#pragma once

#include <cstdint>
#include <string>
#include <string_view>

namespace stonebreak::saves {

struct LocalTime {
    int64_t second = 0;  // since 1970-01-01T00:00, as if the clock showed UTC
    int32_t nano = 0;

    // DateTimeFormatter.ISO_LOCAL_DATE_TIME, both ways. Throws Error for what is no such time.
    static LocalTime read(std::string_view text);
    std::string text() const;
    static LocalTime now();

    bool operator==(const LocalTime&) const = default;
};

}  // namespace stonebreak::saves
