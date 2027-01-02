// What happens, on the screen and in logs/latest.log; the one of the time before is kept as logs/before.log, and so is a full one (32 MB).
#pragma once

#include <cstdint>
#include <filesystem>

namespace stonebreak::program {

class LogFile {
public:
    explicit LogFile(const std::filesystem::path& folder);  // the screen alone when it cannot be written
    ~LogFile();
    LogFile(const LogFile&) = delete;
    LogFile& operator=(const LogFile&) = delete;

    static void line(int32_t level, const char* text);  // any thread; the sbg_log_fn
};

}  // namespace stonebreak::program
