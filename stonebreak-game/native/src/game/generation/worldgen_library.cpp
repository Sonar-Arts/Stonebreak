#include "game/generation/worldgen_library.hpp"

#include "game/error.hpp"
#include "game/image.hpp"

#include <atomic>
#include <mutex>
#include <string>

namespace stonebreak::generation {

namespace {
Worldgen table;
const void* library = nullptr;
std::atomic<bool> bound{false};
std::mutex mutex;
}  // namespace

void bind_worldgen(const void* function) {
    const std::lock_guard lock(mutex);
    void* found_in = image::holding(function);
    if (found_in == nullptr) throw Error("the generator: that address is in no library");
    if (library == found_in) return;
    if (library != nullptr) throw Error("the generator: another copy of it is in use already");
    const auto find = [&](const char* name) {
        void* p = image::symbol(found_in, name);
        if (p == nullptr) throw Error(std::string("the generator: the library of that address has no ") + name);
        return p;
    };
    if (const int32_t have = reinterpret_cast<decltype(&::sbw_abi_version)>(find("sbw_abi_version"))(); have != SBW_ABI_VERSION) {
        throw Error("the generator: sbw_abi_version is " + std::to_string(have) + ", this library was built for " + std::to_string(SBW_ABI_VERSION));
    }
    Worldgen found;
#define F(name) found.name = reinterpret_cast<decltype(found.name)>(find("sbw_" #name));
    STONEBREAK_WORLDGEN_FUNCTIONS(F)
#undef F
    if (const int32_t size = found.config_size(); size != static_cast<int32_t>(sizeof(sbw_gen_config))) {
        throw Error("the generator: sbw_gen_config is " + std::to_string(size) + " bytes, not " + std::to_string(sizeof(sbw_gen_config)));
    }
    table = found;
    library = found_in;
    bound.store(true, std::memory_order_release);
}

const Worldgen& worldgen() {
    if (!bound.load(std::memory_order_acquire)) throw Error("there is no generator of land: libstonebreak_worldgen is missing");
    return table;
}

}  // namespace stonebreak::generation
