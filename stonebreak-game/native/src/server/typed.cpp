#include "server/typed.hpp"

#include <deque>
#include <mutex>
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
#include <unistd.h>

#include <cerrno>
#endif

namespace stonebreak::program {

namespace {

struct Lines {
    std::mutex mutex;
    std::deque<std::string> waiting;
};

// Never freed: the thread may still be in a read when the program ends.
Lines& lines() {
    static Lines* const all = new Lines();
    return *all;
}

// What was typed, as the system has it; 0: nothing will come any more. Not through a stream of C or C++: the end of the program waits for its lock, which
// a read holds until somebody types.
size_t read_some(char* to, size_t most) {
#if defined(_WIN32)
    DWORD got = 0;
    return ReadFile(GetStdHandle(STD_INPUT_HANDLE), to, static_cast<DWORD>(most), &got, nullptr) != 0 ? got : 0;
#else
    for (;;) {
        const ssize_t got = ::read(STDIN_FILENO, to, most);
        if (got >= 0) return static_cast<size_t>(got);
        if (errno != EINTR) return 0;
    }
#endif
}

}  // namespace

Typed::Typed() {
    Lines& to = lines();
    std::thread([&to] {
        constexpr size_t LONGEST = 4096;  // of a line; the rest of it is dropped
        std::string line;
        char some[512];
        for (size_t got = 0; (got = read_some(some, sizeof some)) > 0;) {
            for (size_t i = 0; i < got; i++) {
                if (some[i] != '\n') {
                    if (line.size() < LONGEST) line += some[i];
                    continue;
                }
                while (!line.empty() && (line.back() == '\r' || line.back() == ' ')) line.pop_back();
                if (!line.empty()) {
                    const std::lock_guard lock(to.mutex);
                    to.waiting.push_back(line);
                }
                line.clear();
            }
        }
    }).detach();
}

bool Typed::next(std::string& line) {
    Lines& from = lines();
    const std::lock_guard lock(from.mutex);
    if (from.waiting.empty()) return false;
    line = std::move(from.waiting.front());
    from.waiting.pop_front();
    return true;
}

}  // namespace stonebreak::program
