/* The pattern map's cells, for the GPU copy. A field is a million cells, some 0.1 s of work: far too long for a frame, so
 * the field that comes after next is worked out ahead of time on a thread, and `fill` copies what is ready and computes
 * the rest (the few cells a moving camera uncovers). */
#pragma once

#include "cloud_field.hpp"

#include <future>
#include <vector>

namespace stonebreak::weather {

class PatternStore {
public:
    explicit PatternStore(const CloudField& field) : field_(field) {}

    /* Starts working out `size`^2 cells of `epoch` from (x, z) on; nothing if that epoch is ready or under way. */
    void prepare(int64_t epoch, int64_t x, int64_t z, int size);

    /* Writes width * height cells from (x, z) on, x fastest. */
    void fill(int64_t epoch, int64_t x, int64_t z, int width, int height, uint32_t* out);

private:
    struct Block {
        int64_t epoch, x, z;
        int size;
        std::vector<uint32_t> cells;
    };

    const CloudField& field_;
    int64_t preparing_ = INT64_MIN;
    std::future<Block> ready_; /* waits for the thread when it goes */
    Block block_{INT64_MIN, 0, 0, 0, {}};
};

} // namespace stonebreak::weather
