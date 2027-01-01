// stonebreak/game.h
#include "game/abi.hpp"
#include "game/engine.hpp"

#include <atomic>
#include <cstdio>

namespace {

std::atomic<sbg_log_fn> sink{nullptr};
thread_local std::string last_error;

}  // namespace

namespace stonebreak {

namespace abi {

void set_error(const char* text) noexcept {
    try {
        last_error = text;
    } catch (...) {
        last_error.clear();
    }
}

}  // namespace abi

namespace log {

void write(int level, const std::string& text) {
    if (const sbg_log_fn to = sink.load()) {
        to(level, text.c_str());
    } else if (level >= SBG_LOG_WARN) {
        std::fprintf(stderr, "%s\n", text.c_str());
    }
}
void debug(const std::string& text) { write(SBG_LOG_DEBUG, text); }
void info(const std::string& text) { write(SBG_LOG_INFO, text); }
void warn(const std::string& text) { write(SBG_LOG_WARN, text); }
void error(const std::string& text) { write(SBG_LOG_ERROR, text); }

}  // namespace log

}  // namespace stonebreak

using namespace stonebreak;

int32_t sbg_abi_version(void) { return SBG_ABI_VERSION; }
const char* sbg_last_error(void) { return last_error.c_str(); }

int32_t sbg_engine(const void* function) {
    return abi::guard(SBG_ERROR, [&] {
        engine::bind(function);
        return SBG_OK;
    });
}

void sbg_log_to(sbg_log_fn log) { sink = log; }

void sbg_bytes_put(sbg_bytes* to, const void* data, int64_t size) {
    if (to == nullptr || size < 0 || (data == nullptr && size > 0)) return;
    abi::guard(SBG_ERROR, [&] {
        to->bytes.assign(static_cast<const char*>(data), static_cast<size_t>(size));
        return SBG_OK;
    });
}
