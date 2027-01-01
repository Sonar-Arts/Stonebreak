// The engine the host brings: found through one address, of the versions this was built for, and good enough to read a file.
//   game_engine_test <the engine's library> <the game's resources>
#include "check.hpp"

#include "stonebreak/content.h"

#include <fstream>
#include <iterator>

int main(int, char** argv) {
    CHECK(sbg_sbo_read("x", 1, "x") == nullptr);  // without the engine: an error, no crash
    CHECK(std::string(sbg_last_error()).find("engine") != std::string::npos);
    const void* engine = engine_at(argv[1]);
    CHECK(sbg_engine(engine) == SBG_OK);
    if (failures != 0) std::fprintf(stderr, "%s\n", sbg_last_error());
    CHECK(sbg_engine(engine) == SBG_OK);  // the same again
    CHECK(sbg_engine(reinterpret_cast<const void*>(&sbg_abi_version)) == SBG_ERROR);

    std::ifstream in(std::string(argv[2]) + "/sbo/blocks/SB_Stone.sbo", std::ios::binary);
    const std::string bytes{std::istreambuf_iterator<char>(in), {}};
    const sbg_sbo* stone = sbg_sbo_read(bytes.data(), static_cast<int64_t>(bytes.size()), "SB_Stone.sbo");
    CHECK(stone != nullptr);
    if (stone != nullptr) {
        CHECK(std::string(stone->id) == "stonebreak:stone" && stone->is_model == 1 && stone->render_layer == SBG_LAYER_OPAQUE && stone->transparent == 0);
        CHECK(stone->gameplay != nullptr && stone->gameplay->properties != nullptr && stone->gameplay->properties->hardness > 0);
        sbg_sbo_drop(stone);
    }
    CHECK(sbg_sbo_read(bytes.data(), 100, "cut.sbo") == nullptr && std::string(sbg_last_error()).find("cut.sbo") != std::string::npos);
    return report();
}
