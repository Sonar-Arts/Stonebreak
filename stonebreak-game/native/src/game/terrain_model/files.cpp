#include "game/terrain_model/files.hpp"

#include "game/error.hpp"

#include <algorithm>
#include <cerrno>
#include <chrono>
#include <cstring>
#include <fstream>
#include <system_error>

#if !defined(_WIN32)
#include <fcntl.h>
#include <sys/stat.h>
#endif

namespace fs = std::filesystem;

namespace stonebreak::terrain::files {

namespace {

[[noreturn]] void fail(const Path& p, const std::string& why) { throw Error(text(p) + ": " + why); }

void check(const Path& p, const std::error_code& e) {
    if (e) fail(p, e.message());
}

}  // namespace

Path path(std::string_view utf8) {
    std::string out;
    for (const char c : utf8) {
#if defined(_WIN32)
        const bool separator = c == '/' || c == '\\';
        if (separator && !out.empty() && (out.back() == '/' || out.back() == '\\') && out.size() > 1) continue;
#else
        if (c == '/' && !out.empty() && out.back() == '/') continue;
#endif
        out += c;
    }
#if defined(_WIN32)
    while (out.size() > 1 && (out.back() == '/' || out.back() == '\\') && out[out.size() - 2] != ':') out.pop_back();
#else
    if (out.size() > 1 && out.back() == '/') out.pop_back();
#endif
    Path p(std::u8string(out.begin(), out.end()));
    return p.make_preferred();
}

std::string text(const Path& p) {
    const std::u8string s = p.u8string();
    return {s.begin(), s.end()};
}

Path normal(const Path& p) {
    std::error_code e;
    Path out = fs::absolute(p, e);
    check(p, e);
    return path(text(out.lexically_normal()));
}

bool inside(const Path& p, const Path& folder) { return std::mismatch(folder.begin(), folder.end(), p.begin(), p.end()).first == folder.end(); }

bool is_file(const Path& p) {
    std::error_code e;
    return fs::is_regular_file(p, e);
}

bool is_folder(const Path& p) {
    std::error_code e;
    return fs::is_directory(p, e);
}

bool exists(const Path& p) {
    std::error_code e;
    return fs::exists(p, e);
}

int64_t size(const Path& p) {
    std::error_code e;
    const auto n = fs::file_size(p, e);
    check(p, e);
    return static_cast<int64_t>(n);
}

#if defined(_WIN32)

int64_t modified_ms(const Path& p) {
    std::error_code e;
    const auto at = fs::last_write_time(p, e);
    check(p, e);
    return std::chrono::floor<std::chrono::milliseconds>(std::chrono::clock_cast<std::chrono::system_clock>(at)).time_since_epoch().count();
}

void set_modified_ms(const Path& p, int64_t ms) {
    const std::chrono::sys_time<std::chrono::milliseconds> at{std::chrono::milliseconds(ms)};
    std::error_code e;
    fs::last_write_time(p, std::chrono::clock_cast<fs::file_time_type::clock>(at), e);
    check(p, e);
}

#else

int64_t modified_ms(const Path& p) {
    struct stat s {};
    if (stat(p.c_str(), &s) != 0) fail(p, std::strerror(errno));
#if defined(__APPLE__)
    const timespec at = s.st_mtimespec;
#else
    const timespec at = s.st_mtim;
#endif
    return static_cast<int64_t>(at.tv_sec) * 1000 + at.tv_nsec / 1'000'000;
}

void set_modified_ms(const Path& p, int64_t ms) {
    const int64_t seconds = ms >= 0 ? ms / 1000 : -((999 - ms) / 1000);
    timespec times[2];
    times[0].tv_sec = 0;
    times[0].tv_nsec = UTIME_OMIT;
    times[1].tv_sec = static_cast<time_t>(seconds);
    times[1].tv_nsec = static_cast<long>((ms - seconds * 1000) * 1'000'000);
    if (utimensat(AT_FDCWD, p.c_str(), times, 0) != 0) fail(p, std::strerror(errno));
}

#endif

std::optional<std::string> read(const Path& p) {
    std::ifstream in(p, std::ios::binary);
    if (!in || is_folder(p)) return std::nullopt;
    std::string out;
    in.seekg(0, std::ios::end);
    const auto n = in.tellg();
    if (n > 0) {
        out.resize(static_cast<size_t>(n));
        in.seekg(0);
        in.read(out.data(), n);
        if (in.gcount() != n) return std::nullopt;
    }
    return out;
}

void write(const Path& p, std::string_view bytes) {
    std::ofstream out(p, std::ios::binary | std::ios::trunc);
    out.write(bytes.data(), static_cast<std::streamsize>(bytes.size()));
    out.close();
    if (!out) fail(p, "cannot be written");
}

void make_folders(const Path& p) {
    std::error_code e;
    fs::create_directories(p, e);
    if (!is_folder(p)) fail(p, e ? e.message() : "is no folder");
}

void move_over(const Path& from, const Path& to) {
    std::error_code e;
    fs::rename(from, to, e);
    check(to, e);
}

void remove_tree(const Path& p) {
    std::error_code e;
    fs::remove_all(p, e);
    check(p, e);
}

std::vector<Path> list(const Path& folder) {
    std::vector<Path> out;
    std::error_code e;
    for (fs::directory_iterator it(folder, e), end; !e && it != end; it.increment(e)) out.push_back(it->path());
    check(folder, e);
    std::sort(out.begin(), out.end(), [](const Path& a, const Path& b) { return a.native() < b.native(); });
    return out;
}

}  // namespace stonebreak::terrain::files
