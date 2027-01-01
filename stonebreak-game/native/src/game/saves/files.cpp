#include "game/saves/files.hpp"

#include <algorithm>
#include <atomic>
#include <cerrno>
#include <chrono>
#include <cstdio>
#include <system_error>
#include <thread>

#if defined(_WIN32)
#ifndef NOMINMAX
#define NOMINMAX
#endif
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#include <windows.h>
#else
#include <fcntl.h>
#include <unistd.h>
#endif

namespace fs = std::filesystem;

namespace stonebreak::saves {

namespace {

constexpr int kAttempts = 20;  // about a second in all

[[noreturn]] void fail(const fs::path& file, const std::error_code& why) { throw Error(utf8_of(file) + ": " + why.message()); }

#if defined(_WIN32)

std::error_code last() { return {static_cast<int>(GetLastError()), std::system_category()}; }

// A file's handle, which closes with it.
class File {
public:
    File(const fs::path& path, DWORD access, DWORD share, DWORD how) : path_(path), handle_(CreateFileW(path.c_str(), access, share, nullptr, how, FILE_ATTRIBUTE_NORMAL, nullptr)) {
        if (handle_ == INVALID_HANDLE_VALUE) fail(path_, last());
    }
    File(const File&) = delete;
    File& operator=(const File&) = delete;
    ~File() { CloseHandle(handle_); }

    void write(std::string_view bytes) {
        while (!bytes.empty()) {
            DWORD n = 0;
            if (!WriteFile(handle_, bytes.data(), static_cast<DWORD>(std::min<size_t>(bytes.size(), 1 << 30)), &n, nullptr)) fail(path_, last());
            bytes.remove_prefix(n);
        }
    }
    void sync() {
        if (!FlushFileBuffers(handle_)) fail(path_, last());
    }
    std::string read() {
        std::string out;
        char part[1 << 16];
        for (DWORD n = 0;;) {
            if (!ReadFile(handle_, part, sizeof part, &n, nullptr)) fail(path_, last());
            if (n == 0) return out;
            out.append(part, n);
        }
    }

private:
    fs::path path_;
    HANDLE handle_;
};

File to_write(const fs::path& path) { return {path, GENERIC_WRITE, FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE, CREATE_ALWAYS}; }
File to_read(const fs::path& path) { return {path, GENERIC_READ, FILE_SHARE_READ | FILE_SHARE_WRITE | FILE_SHARE_DELETE, OPEN_EXISTING}; }

void sync_folder(const fs::path&) {}  // the file system keeps a journal of the new name

std::error_code move_over(const fs::path& from, const fs::path& to) {
    return MoveFileExW(from.c_str(), to.c_str(), MOVEFILE_REPLACE_EXISTING) ? std::error_code() : last();
}
bool in_the_way(const std::error_code& e) { return e.value() == ERROR_ACCESS_DENIED || e.value() == ERROR_SHARING_VIOLATION; }

#else

std::error_code last() { return {errno, std::generic_category()}; }

class File {
public:
    File(const fs::path& path, int how) : path_(path), fd_(::open(path.c_str(), how | O_CLOEXEC, 0666)) {
        if (fd_ < 0) fail(path_, last());
    }
    File(const File&) = delete;
    File& operator=(const File&) = delete;
    ~File() { ::close(fd_); }

    void write(std::string_view bytes) {
        while (!bytes.empty()) {
            const ssize_t n = ::write(fd_, bytes.data(), bytes.size());
            if (n < 0 && errno != EINTR) fail(path_, last());
            if (n > 0) bytes.remove_prefix(static_cast<size_t>(n));
        }
    }
    void sync() {
        if (::fsync(fd_) != 0) fail(path_, last());
    }
    std::string read() {
        std::string out;
        char part[1 << 16];
        while (true) {
            const ssize_t n = ::read(fd_, part, sizeof part);
            if (n < 0 && errno != EINTR) fail(path_, last());
            if (n == 0) return out;
            if (n > 0) out.append(part, static_cast<size_t>(n));
        }
    }

private:
    fs::path path_;
    int fd_;
};

File to_write(const fs::path& path) { return {path, O_WRONLY | O_CREAT | O_TRUNC}; }
File to_read(const fs::path& path) { return {path, O_RDONLY}; }

void sync_folder(const fs::path& folder) {
    const int fd = ::open(folder.c_str(), O_RDONLY | O_CLOEXEC);
    if (fd < 0) return;
    ::fsync(fd);
    ::close(fd);
}

std::error_code move_over(const fs::path& from, const fs::path& to) { return ::rename(from.c_str(), to.c_str()) == 0 ? std::error_code() : last(); }
bool in_the_way(const std::error_code&) { return false; }

#endif

// A name nobody else uses, also when two threads write the same file.
fs::path beside(const fs::path& file) {
    static std::atomic<uint64_t> next{0};
    const auto now = static_cast<uint64_t>(std::chrono::steady_clock::now().time_since_epoch().count());
    fs::path out = file;
    out += "." + std::to_string(now) + "-" + std::to_string(next++) + ".tmp";
    return out;
}

}  // namespace

fs::path path_of(std::string_view utf8) { return {std::u8string(utf8.begin(), utf8.end())}; }
std::string utf8_of(const fs::path& path) {
    const std::u8string s = path.u8string();
    return {s.begin(), s.end()};
}

std::string read_file(const fs::path& file) { return to_read(file).read(); }

void replace_file(const fs::path& file, std::string_view bytes, bool durable) {
    const fs::path folder = file.parent_path();
    std::error_code error;
    if (!folder.empty() && !fs::exists(folder, error)) {
        fs::create_directories(folder, error);
        if (error) fail(folder, error);
    }
    const fs::path temporary = beside(file);
    try {
        {
            File out = to_write(temporary);
            out.write(bytes);
            if (durable) out.sync();
        }
        for (int attempt = 1;; attempt++) {
            const std::error_code why = move_over(temporary, file);
            if (!why) break;
            // Windows does not put a file in the place of one that somebody reads. That is soon over.
            if (!in_the_way(why) || attempt >= kAttempts) fail(file, why);
            std::this_thread::sleep_for(std::chrono::milliseconds(std::min(attempt * 5, 100)));
        }
    } catch (const Error&) {
        fs::remove(temporary, error);
        throw;
    }
    if (durable && !folder.empty()) sync_folder(folder);
}

fs::path set_aside(const fs::path& file) {
    fs::path aside = file;
    aside += ".corrupt";
    std::error_code error;
    for (int n = 1; fs::exists(aside, error); n++) {
        aside = file;
        aside += ".corrupt." + std::to_string(n);
    }
    fs::rename(file, aside, error);
    if (error) fail(file, error);
    return aside;
}

}  // namespace stonebreak::saves
