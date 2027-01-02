#include "server/signals.hpp"

#include <atomic>

#if defined(_WIN32)
#ifndef NOMINMAX
#define NOMINMAX
#endif
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#include <windows.h>

#include <shellapi.h>
#else
#include <csignal>
#endif

namespace stonebreak::program {

namespace {
std::atomic<bool> asked{false};
static_assert(std::atomic<bool>::is_always_lock_free);  // a signal writes it
}  // namespace

bool asked_to_end() { return asked.load(std::memory_order_relaxed); }

#if defined(_WIN32)

namespace {

HANDLE over() {
    static const HANDLE event = CreateEventW(nullptr, TRUE, FALSE, nullptr);
    return event;
}

// On a thread of the system's. When it returns from a closed window the program is ended, so it waits for the save; the system gives it some seconds.
BOOL WINAPI told(DWORD what) {
    asked = true;
    if (what == CTRL_CLOSE_EVENT || what == CTRL_LOGOFF_EVENT || what == CTRL_SHUTDOWN_EVENT) WaitForSingleObject(over(), 30000);
    return TRUE;
}

std::string narrow(const wchar_t* text) {
    const int n = WideCharToMultiByte(CP_UTF8, 0, text, -1, nullptr, 0, nullptr, nullptr);
    std::string out(static_cast<size_t>(n > 0 ? n - 1 : 0), '\0');
    if (n > 1) WideCharToMultiByte(CP_UTF8, 0, text, -1, out.data(), n, nullptr, nullptr);
    return out;
}

}  // namespace

std::vector<std::string> arguments_of(int, char**) {
    int count = 0;
    wchar_t** const all = CommandLineToArgvW(GetCommandLineW(), &count);
    std::vector<std::string> out;
    for (int i = 1; all != nullptr && i < count; i++) out.push_back(narrow(all[i]));
    LocalFree(all);
    return out;
}

std::filesystem::path home_of(const char*) {
    std::wstring name(32768, L'\0');
    name.resize(GetModuleFileNameW(nullptr, name.data(), static_cast<DWORD>(name.size())));
    return std::filesystem::path(name).parent_path();
}

void watch_signals() {
    over();
    SetConsoleOutputCP(CP_UTF8);
    SetConsoleCtrlHandler(&told, FALSE);
    SetConsoleCtrlHandler(&told, TRUE);
}

void ended() { SetEvent(over()); }

#else

std::vector<std::string> arguments_of(int argc, char** argv) { return {argv + 1, argv + argc}; }

std::filesystem::path home_of(const char* name) {
    std::error_code error;
#if defined(__linux__)
    const std::filesystem::path self = std::filesystem::read_symlink("/proc/self/exe", error);
    if (!error) return self.parent_path();
#endif
    return std::filesystem::absolute(name, error).parent_path();
}

void watch_signals() {
    struct sigaction to = {};
    to.sa_handler = [](int) { asked.store(true, std::memory_order_relaxed); };
    sigemptyset(&to.sa_mask);
    to.sa_flags = SA_RESTART;
    for (const int signal : {SIGINT, SIGTERM, SIGHUP}) sigaction(signal, &to, nullptr);
    std::signal(SIGPIPE, SIG_IGN);  // whoever read the log is gone
}

void ended() {}

#endif

}  // namespace stonebreak::program
