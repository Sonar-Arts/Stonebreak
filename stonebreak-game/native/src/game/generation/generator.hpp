// One generator of libstonebreak_worldgen, and the gate before it. Those who ask it run on threads of their own, and some go on after the world has
// been closed: closing turns away who comes, waits for who is inside, and only then lets go of the generator.
#pragma once

#include "game/error.hpp"
#include "game/generation/worldgen_library.hpp"
#include "stonebreak/generation.h"

#include <atomic>
#include <chrono>
#include <condition_variable>
#include <cstdint>
#include <memory>
#include <mutex>
#include <string>

namespace stonebreak::generation {

// Closes it, and leaves it alone when somebody never came out.
struct LetGo {
    void operator()(sbg_generator* generator) const;
};
using GeneratorPtr = std::unique_ptr<sbg_generator, LetGo>;

// What is asked of a generator that is closing. No fault of anybody's: who asked lets it be.
class Closed : public Error {
public:
    using Error::Error;
};

class Generator {
public:
    // `columns` for a config of SBW_KIND_PROFILE; its column_fn is set here. Throws Error.
    Generator(const sbw_gen_config& config, const sbg_profiles* columns);
    Generator(const Generator&) = delete;
    Generator& operator=(const Generator&) = delete;
    ~Generator() = default;

    void begin_close() { inside_.fetch_or(CLOSING); }  // without waiting; the columns answer no more, so that those inside come out
    void close_columns();
    bool close();  // false: somebody never came out, and the generator stays where it is
    bool closing() const { return (inside_.load() & CLOSING) != 0; }
    int32_t inside() const { return static_cast<int32_t>(inside_.load() & ~CLOSING); }

    const cv_generator* table() const;  // for the engine's stream, which must end before this closes
    sbw_column_info column(int64_t x, int64_t z);
    // [ix * count + iz]; all but the heights may be NULL.
    void sample(int64_t x0, int64_t z0, int32_t count, int32_t stride, bool carved, int32_t* heights, int32_t* water, uint16_t* surface, int32_t* trees);
    bool surface(int64_t cx, int64_t cz, int64_t* sky, int64_t* top);  // false: not known
    void preview(int64_t x, int64_t z, bool hydro, int32_t* ints, float* fields);
    int32_t biome(int64_t x, int64_t z);  // without carving the caves of its column first, as column() does
    void lod_coarse(int32_t min_cell, const Generator& coarse);
    void resize_columns(int32_t tiles, int32_t most) const {
        if (columns_.resize != nullptr) columns_.resize(columns_.user, tiles, most);
    }

private:
    static constexpr uint32_t CLOSING = 1U << 31;
    static constexpr std::chrono::seconds PATIENCE{30};

    class Visit {
    public:
        explicit Visit(Generator& of);
        Visit(const Visit&) = delete;
        Visit& operator=(const Visit&) = delete;
        ~Visit();

    private:
        Generator& of_;
    };

    static int32_t fill(void* self, int64_t cx, int64_t cz, sbw_column_profile* out);
    void check(int32_t result, const char* what) const;

    const Worldgen& worldgen_;
    sbg_profiles columns_{};
    const cv_generator* generator_ = nullptr;
    std::atomic<uint32_t> inside_{0};
    std::mutex mutex_;
    std::condition_variable out_;
    std::mutex closing_;  // one closes at a time, and the others wait for it
    std::once_flag columns_closed_;
    bool closed_ = false;
    bool left_behind_ = false;
};

}  // namespace stonebreak::generation

struct sbg_generator : stonebreak::generation::Generator {
    using Generator::Generator;
};

inline void stonebreak::generation::LetGo::operator()(sbg_generator* generator) const {
    if (generator->close()) delete generator;
}
