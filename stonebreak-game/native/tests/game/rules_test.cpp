// What the game's rules say where no file and no engine is needed.
#include "check.hpp"

#include "game/block_state.hpp"
#include "game/dice.hpp"
#include "game/error.hpp"
#include "game/items.hpp"
#include "game/java.hpp"
#include "game/json.hpp"
#include "game/options.hpp"
#include "game/sbo.hpp"
#include "game/shapes.hpp"

#include <cmath>
#include <cstring>
#include <set>

using namespace stonebreak;

namespace {

void texts_and_numbers_as_java_has_them() {
    CHECK(java::trim(" \t a b\n") == "a b");
    CHECK(java::split("a:b::", ':').size() == 2 && java::split_all("a:b::", ':').size() == 4 && java::split("", ':').size() == 1);
    CHECK(java::parse_int("+12") == 12 && java::parse_int("-2147483648") == INT32_MIN);
    CHECK(!java::parse_int("2147483648") && !java::parse_int("") && !java::parse_int("-") && !java::parse_int(" 1") && !java::parse_int("1.0"));
    CHECK(java::to_string(1.0f) == "1.0" && java::to_string(0.1f) == "0.1" && java::to_string(1e10f) == "1.0E10" && java::to_string(1.5e-5f) == "1.5E-5");
    CHECK(java::to_int(1e20) == INT32_MAX && java::to_int(std::nan("")) == 0 && java::to_int(-3.9) == -3);
    CHECK(java::add(INT32_MAX, 1) == INT32_MIN && java::floor_mod(-1, 4) == 3 && java::round(-2.5f) == -2);
}

void json() {
    const Json j = Json::parse(R"({"n":"12","f":3.7,"t":true,"z":null,"a":[1,"b"],"u":"\u00e9\ud83d\ude00"})");
    CHECK(j["n"].as_int() == 12 && j["f"].as_int() == 3 && j["t"].as_int() == 1 && j["z"].as_int(5) == 5 && j["none"].missing());
    CHECK(j.has("z") && !j.has_value("z") && j["a"].items().size() == 2 && j["u"].as_text() == "\xC3\xA9\xF0\x9F\x98\x80");
    for (const char* bad : {"{", "{\"a\":}", "[1,]", "nul", "{\"a\" 1}"}) CHECK(throws<Error>([&] { Json::parse(bad); }));
}

void game_data() {
    const auto g = gameplay::read(Json::parse(R"({"gameProperties":{"numericId":7,"hardness":1.5,"material":" Stone ","requiredTier":"iron"},
        "tool":{"class":"pickaxe","materials":["stone"],"tier":"stone","speedMultiplier":0.5},
        "weapon":{"group":"one_handed","damageType":"slashing","damage":"1d6+1","swingSeconds":0.4}})"));
    CHECK(g->properties != nullptr && g->properties->number == 7 && g->properties->hardness == 1.5f);
    CHECK(g->properties != nullptr && std::strcmp(g->properties->material, "stone") == 0 && g->properties->required_tier == 2);
    CHECK(g->recipe_count == 0 && g->drops == nullptr && g->held == nullptr && g->burn_ticks == 0);
    CHECK(throws<Error>([] { gameplay::read(Json::parse("[]")); }));
    CHECK(gameplay::parse_tier("Wooden") == 0 && gameplay::parse_tier("3") == 3 && gameplay::parse_tier("cheese") == -1);
    CHECK(gameplay::dictionary_name("#stonebreak:wooden_planks") == "Wooden Planks");
}

void how_a_block_is_drawn() {
    CHECK(parse_render_layer(" cutout ") == SBG_LAYER_CUTOUT && parse_render_layer("not-a-layer") == SBG_LAYER_OPAQUE && parse_render_layer("") == SBG_LAYER_OPAQUE);
    const auto drawn = [](int32_t layer, bool transparent, int32_t materials, bool animated) { return drawn_as({layer, transparent}, materials, animated); };
    CHECK(!drawn(SBG_LAYER_OPAQUE, false, SBG_LAYER_OPAQUE, false).transparent);
    // Blended or cut out, one sees what is behind it, whatever the file says.
    CHECK(drawn(SBG_LAYER_TRANSLUCENT, false, SBG_LAYER_OPAQUE, false).transparent && drawn(SBG_LAYER_CUTOUT, false, SBG_LAYER_OPAQUE, false).transparent);
    // An open lattice of opaque bars stays in the opaque pass.
    const Rendering lattice = drawn(SBG_LAYER_OPAQUE, true, SBG_LAYER_OPAQUE, false);
    CHECK(lattice.layer == SBG_LAYER_OPAQUE && lattice.transparent);
    // One material can raise the layer, none lowers it.
    const Rendering pane = drawn(SBG_LAYER_OPAQUE, false, SBG_LAYER_TRANSLUCENT, false);
    CHECK(pane.layer == SBG_LAYER_TRANSLUCENT && pane.transparent && drawn(SBG_LAYER_CUTOUT, true, SBG_LAYER_OPAQUE, false).layer == SBG_LAYER_CUTOUT);
    const Rendering door = drawn(SBG_LAYER_OPAQUE, false, SBG_LAYER_OPAQUE, true);
    CHECK(door.layer == SBG_LAYER_OPAQUE && door.transparent);
}

// A fence: a post, arms to tagged and equal neighbours, a cap where nothing full is above.
void shapes_of_the_neighbours() {
    constexpr int32_t FENCE = 5, WOOD = 2, STONE = 3, AIR = 0;
    const float post[] = {0.375f, 0, 0.375f, 0.625f, 1.5f, 0.625f}, arm[] = {0.4375f, 0, 0, 0.5625f, 1.5f, 0.375f};
    const sbg_condition north[] = {{SBG_NORTH, SBG_TEST_TAG, "fence", 0, 0}}, east[] = {{SBG_EAST, SBG_TEST_SAME, nullptr, 0, 0}},
                        up[] = {{SBG_UP, SBG_TEST_FULL_CUBE, nullptr, 1, 0}};
    const sbg_part parts[] = {{"Post", nullptr, post, 0, 1}, {"ArmNorth", north, arm, 1, 1}, {"ArmEast", east, nullptr, 1, 0}, {"Cap", up, nullptr, 1, 0}};
    const NeighbourShape fence(FENCE, parts, {AIR, WOOD, STONE, FENCE}, [](int32_t b, std::string_view tag) { return b == WOOD && tag == "fence"; });
    const sbg_shape& s = fence.plain();
    CHECK(s.atom_count == 3 && s.part_count == 4 && s.has_boxes == 1);
    CHECK(s.atoms[0].side == SBG_NORTH && s.atoms[0].test == SBG_TEST_TAG && s.atoms[0].block_count == 1 && s.atoms[0].blocks[0] == WOOD);
    CHECK(s.atoms[1].test == SBG_TEST_SAME && s.atoms[1].block_count == 0 && s.atoms[2].side == SBG_UP);
    CHECK(s.care[0] == 0 && s.care[3] == 0b100 && s.want[3] == 0);

    const auto mask = [&](int32_t n, int32_t e, int32_t u) {
        const int32_t around[] = {n, e, u};
        return fence.mask(around, [](int32_t b) { return b == STONE; });
    };
    CHECK(mask(WOOD, FENCE, AIR) == 0b011 && mask(STONE, WOOD, STONE) == 0b100 && mask(-1, -1, -1) == 0);

    CHECK(fence.boxes(mask(AIR, AIR, AIR), 0).size() == 1);
    const int32_t joined = mask(WOOD, AIR, AIR);
    CHECK(fence.boxes(joined, 0).size() == 2 && fence.boxes(joined, 4) == fence.boxes(joined, 0));
    // One turn takes south to east, so north goes to west.
    CHECK((fence.boxes(joined, 1)[1] == Box{0, 0, 0.4375f, 0.375f, 1.5f, 0.5625f}));
    CHECK((fence.boxes(joined, 2)[1] == Box{0.4375f, 0, 0.625f, 0.5625f, 1.5f, 1}));
    CHECK((fence.boxes(joined, 3)[1] == Box{0.625f, 0, 0.4375f, 1, 1.5f, 0.5625f}));
    CHECK((fence.place(0, 1) == std::array<int32_t, 3>{-1, 0, 0}) && (fence.place(2, 3) == std::array<int32_t, 3>{0, 1, 0}));

    std::vector<std::string> tags;
    for (int i = 0; i <= NeighbourShape::MOST_ATOMS; i++) tags.push_back("t" + std::to_string(i));
    std::vector<sbg_condition> asks;
    for (const std::string& t : tags) asks.push_back({SBG_UP, SBG_TEST_TAG, t.c_str(), 0, 0});
    std::vector<sbg_part> many;
    for (const sbg_condition& c : asks) many.push_back({"P", &c, nullptr, 1, 0});
    CHECK(throws<Error>([&] { NeighbourShape(FENCE, many, {}, [](int32_t, std::string_view) { return false; }); }));
}

void heights() {
    const Box boxes[] = {{0.375f, 0, 0.375f, 0.625f, 1.5f, 0.625f}, {0.4375f, 0, 0, 0.5625f, 1, 0.375f}};
    CHECK(top_of(boxes, 0, 0, 1, 1) == 1.5f && top_of(boxes, 0.4f, 0, 0.6f, 0.2f) == 1.0f);
    CHECK(top_of(boxes, 0, 0.7f, 0.3f, 1) == 0 && top_of({}, 0, 0, 1, 1) == 0);
    CHECK(top_of(boxes, 0.625f, 0.375f, 1, 0.625f) == 0);  // touching is not overlapping
    CHECK(snow_height(0) == 0.125f && snow_height(4) == 0.5f && snow_height(20) == 1.0f);
    // Two stacked boxes, as triangles' bounds, stay two; what is alike is joined.
    const std::vector<Box> cone = slices({{-0.5f, 0, -0.5f, 0.5f, 0.5f, 0.5f}, {-0.25f, 0.5f, -0.25f, 0.25f, 1, 0.25f}});
    CHECK(cone.size() == 2 && cone.front()[1] == 0 && cone.back()[4] == 1);
}

void states() {
    CHECK(state::payload("door:state=Open^facing=EAST") == "door:state=Open" && !state::payload("^facing=EAST") && !state::payload(std::nullopt));
    CHECK(state::facing("a^facing=EAST") == 3 && state::facing("a") == SBG_NONE);
    CHECK(state::with_facing("a^facing=EAST,anim=open", 0) == "a^anim=open" && state::whole("a") == "a^" && state::whole(std::nullopt) == "^");
    const sbg_door door = door::parse("door:state=Open;facing=EAST");
    CHECK(door.open == 1 && door.facing == 3 && door::parse("what").open == 0);
    CHECK(door::parse(door::to_state(door)).facing == 3);
    for (int32_t f = 0; f < 4; f++) {
        const sbg_torch t = torch::make(true, f);
        CHECK(torch::parse(torch::to_state(t)).facing == f && std::abs(t.support[0]) + std::abs(t.support[2]) == 1);
        CHECK(palisade::facing_of(palisade::to_state(f)) == f);
        const sbg_stalagmite s = stalagmite::make(2, true, f);
        const sbg_stalagmite back = stalagmite::parse(stalagmite::to_state(s));
        CHECK(back.size == 2 && back.hanging == 1 && back.facing == f);
    }
    CHECK(!torch::on(0, -1, 0) && torch::on(0, 1, 0));
    for (int32_t i = 0; i <= plants::kRipeWheat; i++) CHECK(plants::wheat_stage(plants::wheat_state(i)) == i);
}

struct Scripted {
    std::vector<int32_t> ints;
    std::vector<float> floats;
    size_t i = 0, f = 0;
    sbg_random random{this, [](void* u, int32_t) { auto& s = *static_cast<Scripted*>(u); return s.ints.at(s.i++); },
                      [](void* u) { auto& s = *static_cast<Scripted*>(u); return s.floats.at(s.f++); }};
};

void dice_and_blows() {
    const sbg_dice d = dice::parse(" 2D6 + 1 ");
    CHECK(d.count == 2 && d.sides == 6 && d.bonus == 1 && dice::to_string(d) == "2d6+1" && dice::average(d) == 8 && dice::most(d, true) == 25);
    for (const char* bad : {"", "d6", "2d", "2d6*2", "x", "0d-1"}) CHECK(throws<Error>([&] { dice::parse(bad); }));
    CHECK(throws<Error>([] { dice::make(1, 0, 0); }) && throws<Error>([] { dice::make(0, 1, -1); }));
    CHECK(dice::closest(3.5f).count == 1 && dice::closest(3.5f).sides == 6);
    Scripted plain{{2, 5}, {0.5f}};
    const sbg_hit hit = combat::attack(d, 0, plain.random);
    CHECK(hit.amount == 3 + 6 + 1 && hit.crit == 0);
    Scripted lucky{{0, 0, 0, 0}, {0.0f}};
    const sbg_hit crit = combat::attack(d, 0, lucky.random);
    CHECK(crit.crit == 1 && crit.amount == 5 && lucky.i == 4);  // twice the dice, the bonus once
    CHECK(combat::halved(7) == 3 && combat::halved(1) == 1);
}

void digging() {
    const char* stone[] = {"stone"};
    const sbg_tool pick{"pickaxe", stone, 1, 1, 0.5f, 0, -1, 0};
    CHECK(mining::factor(&pick, "stone", 1) == 0.5f && mining::factor(&pick, "stone", 2) == 1 && mining::factor(&pick, "wood", 0) == 1);
    CHECK(mining::factor(nullptr, "stone", 0) == 1 && mining::hardness(&pick, "stone", 0, 4) == 2 && mining::hardness(&pick, "stone", 0, 0.001f) > 0);
    CHECK(std::isinf(mining::hardness(&pick, "stone", 0, INFINITY)));
}

void settings() {
    std::set<std::string> names;
    for (const sbg_setting& s : options::settings()) {
        CHECK(names.insert(s.name).second);
        CHECK(s.min <= s.max && (s.type == 3 || s.type == 4 || (s.number >= s.min && s.number <= s.max)));
        bool found = s.choice_count == 0;
        for (int32_t i = 0; i < s.choice_count; i++) found = found || std::strcmp(s.choices[i], s.text) == 0;
        CHECK(found);
    }
    CHECK(names.size() > 40 && sbg_resolution_index(1920, 1080) == 4 && sbg_resolution_index(1, 1) == -1);
    CHECK(options::parse_scale(" 1:2 ") == 1 && options::parse_scale("one_to_one") == 2 && !options::parse_scale("3"));
    for (int32_t e = 0; e < SBG_EASINGS; e++) CHECK(std::fabs(options::ease(e, 0)) < 1e-3f && std::fabs(options::ease(e, 1) - 1) < 1e-3f);
}

void the_c_api() {
    CHECK(sbg_abi_version() == SBG_ABI_VERSION);
    sbg_dice d{};
    CHECK(sbg_dice_parse("nonsense", &d) == SBG_ERROR && std::strstr(sbg_last_error(), "nonsense") != nullptr);
    char little[4];
    CHECK(sbg_dictionary_name("stonebreak:planks", little, 4) == 6 && std::strcmp(little, "Pla") == 0);  // cut, and how long it would be
    CHECK(text([](char* out, int32_t cap) { return sbg_state_payload(nullptr, out, cap); }) == "<none>");
    CHECK(sbg_content_create(nullptr, nullptr) == nullptr);
    const int here = 0;
    CHECK(sbg_engine(&here) == SBG_ERROR && sbg_engine(nullptr) == SBG_ERROR);
}

}  // namespace

int main() {
    texts_and_numbers_as_java_has_them();
    json();
    game_data();
    how_a_block_is_drawn();
    shapes_of_the_neighbours();
    heights();
    states();
    dice_and_blows();
    digging();
    settings();
    the_c_api();
    return report();
}
