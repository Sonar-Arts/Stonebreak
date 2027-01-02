#include "server/log_file.hpp"

#include "stonebreak/game.h"

#include <chrono>
#include <cstdio>
#include <ctime>
#include <fstream>
#include <mutex>
#include <string>
#include <string_view>
#include <system_error>

namespace stonebreak::program {

namespace {

std::mutex mutex;
std::ofstream file;
std::filesystem::path where;
size_t written = 0;
constexpr size_t kMost = size_t{32} << 20;  // what a guest does can write lines, and must not fill the disk

// With the mutex. What was there becomes the log of the time before.
void begin() {
    std::error_code error;
    file.close();
    file.clear();
    std::filesystem::rename(where / "latest.log", where / "before.log", error);
    file.open(where / "latest.log", std::ios::binary | std::ios::trunc);
    written = 0;
}

std::string time_now() {
    const std::time_t now = std::chrono::system_clock::to_time_t(std::chrono::system_clock::now());
    std::tm local{};
#if defined(_WIN32)
    localtime_s(&local, &now);
#else
    localtime_r(&now, &local);
#endif
    char out[32];
    std::strftime(out, sizeof out, "%Y-%m-%d %H:%M:%S", &local);
    return out;
}

}  // namespace

LogFile::LogFile(const std::filesystem::path& folder) {
    std::error_code error;
    std::filesystem::create_directories(folder, error);
    const std::lock_guard lock(mutex);
    where = folder;
    begin();
    if (!file) std::fputs("The log cannot be written\n", stderr);
}

LogFile::~LogFile() {
    const std::lock_guard lock(mutex);
    file.close();
}

void LogFile::line(int32_t level, const char* text) {
    static constexpr const char* kLevels[] = {"DEBUG", "INFO ", "WARN ", "ERROR"};
    if (level == SBG_LOG_DEBUG) return;
    const std::string head = time_now() + " " + kLevels[level < 0 || level > 3 ? 3 : level] + " ";
    std::string all;
    for (std::string_view rest = text == nullptr ? "" : text;;) {
        const size_t end = rest.find('\n');
        all += head;
        // A player's text goes in here: nothing that moves the cursor or colours the screen.
        for (const char c : rest.substr(0, end)) all += static_cast<unsigned char>(c) < 0x20 || c == 0x7f ? '?' : c;
        all += '\n';
        if (end == std::string_view::npos) break;
        rest.remove_prefix(end + 1);
    }
    const std::lock_guard lock(mutex);
    std::fputs(all.c_str(), stdout);
    std::fflush(stdout);
    if (!file.is_open()) return;
    if (written + all.size() > kMost) begin();
    file << all << std::flush;
    written += all.size();
}

}  // namespace stonebreak::program
