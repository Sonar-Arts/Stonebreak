#include "pattern_store.hpp"

#include <atomic>
#include <thread>

namespace stonebreak::weather {

namespace {
/* Rows from which a fill is spread over the cores: a new world, not a moving camera. */
constexpr int PARALLEL_ROWS = 64;

template <typename Row>
void eachRow(int rows, const Row& row) {
    if (rows < PARALLEL_ROWS) {
        for (int j = 0; j < rows; j++) row(j);
        return;
    }
    std::atomic<int> next{0};
    const auto work = [&] {
        for (int j; (j = next.fetch_add(1)) < rows;) row(j);
    };
    std::vector<std::jthread> threads;
    const unsigned count = std::clamp(std::thread::hardware_concurrency(), 1u, 8u);
    for (unsigned i = 1; i < count; i++) threads.emplace_back(work);
    work();
}
} // namespace

void PatternStore::prepare(int64_t epoch, int64_t x, int64_t z, int size) {
    if (preparing_ == epoch) return;
    preparing_ = epoch;
    ready_ = std::async(std::launch::async, [&field = field_, epoch, x, z, size] {
        Block b{epoch, x, z, size, std::vector<uint32_t>(static_cast<size_t>(size) * static_cast<size_t>(size))};
        size_t at = 0;
        for (int j = 0; j < size; j++)
            for (int i = 0; i < size; i++) b.cells[at++] = field.cell(epoch, x + i, z + j);
        return b;
    });
}

void PatternStore::fill(int64_t epoch, int64_t x, int64_t z, int width, int height, uint32_t* out) {
    if (ready_.valid() && preparing_ == epoch) block_ = ready_.get();
    const bool have = block_.epoch == epoch;
    eachRow(height, [&](int j) {
        uint32_t* row = out + static_cast<size_t>(j) * static_cast<size_t>(width);
        const int64_t bj = z + j - block_.z;
        const bool rowReady = have && bj >= 0 && bj < block_.size;
        for (int i = 0; i < width; i++) {
            const int64_t bi = x + i - block_.x;
            row[i] = rowReady && bi >= 0 && bi < block_.size ? block_.cells[static_cast<size_t>(bj * block_.size + bi)]
                                                             : field_.cell(epoch, x + i, z + j);
        }
    });
}

} // namespace stonebreak::weather
