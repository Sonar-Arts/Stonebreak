// A recording of the Java server (network/server/recording/Recording.java says what its lines are), read to be played again, and the same text written of
// this one.
#pragma once

#include "game/living/entities.hpp"
#include "game/server/level.hpp"
#include "game/world/world.hpp"

#include <cstdint>
#include <map>
#include <ostream>
#include <string>
#include <string_view>
#include <unordered_map>
#include <vector>

namespace stonebreak::replay {

std::vector<std::string_view> words(std::string_view line);
std::string from_hex(std::string_view hex);
std::string to_hex(std::string_view bytes);
float float_of(std::string_view hex);
double double_of(std::string_view hex);
std::string bits(float v);
std::string bits(double v);

struct Script {
    std::string scene;
    int64_t world_seed = 0;
    int64_t chance_seed = 0;
    int32_t players = 1;
    bool quiet = false;
    double spawn[3] = {};
    std::vector<std::string> join;   // before the land is as it will be
    std::vector<std::string> begin;  // after that and before the first tick
    std::vector<std::vector<std::string>> ticks;

    static Script read(const std::string& path);
};

// Writes what Recording.java writes.
class Writer {
public:
    explicit Writer(std::ostream& out) : out_(out) {}

    void line(const std::string& text) { out_ << text << '\n'; }
    void cubes(const std::string& title, const World& world);
    void changes(const World& world);
    void entities(const living::Entities& all, const Content& content);
    int32_t number(const living::Entity& e);
    void other_world();  // the entities of before are gone; their numbers are not given again
    void packet(const std::string& way, const std::string& name, const std::string& bytes, size_t whole);

    living::Ref numbered(int32_t n) const;

private:
    struct Cells {
        int64_t revision = -1;
        std::vector<uint16_t> ids;
        std::vector<uint16_t> layers[3];
    };
    static Cells read(const World& world, const CubePos& c);
    static std::vector<CubePos> there(const World& world);

    std::ostream& out_;
    std::map<std::tuple<int64_t, int64_t, int64_t>, Cells> before_;  // bottom up, then along z, then along x
    std::unordered_map<const living::Entity*, int32_t> numbers_;
    int32_t first_ = 0;  // the lowest number of this world's
    std::vector<living::Ref> by_number_;  // held on to, so that no two have one address
};

}  // namespace stonebreak::replay
